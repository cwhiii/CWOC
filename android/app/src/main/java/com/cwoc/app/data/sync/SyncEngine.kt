package com.cwoc.app.data.sync

import android.content.SharedPreferences
import android.util.Log
import com.cwoc.app.data.local.dao.ChitDao
import com.cwoc.app.data.local.dao.ContactDao
import com.cwoc.app.data.local.dao.SettingsDao
import com.cwoc.app.data.local.dao.SyncMetadataDao
import com.cwoc.app.data.local.entity.SyncMetadataEntity
import com.cwoc.app.data.remote.CwocApiService
import com.cwoc.app.data.repository.SyncResult
import com.cwoc.app.data.remote.dto.ClientLogRequest
import com.cwoc.app.domain.tags.TagResolver
import com.cwoc.app.notification.EmailNotificationHelper
import com.cwoc.app.notification.NotificationScheduler
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "CWOC_SYNC"

/**
 * Which chits a sync pull covers. Email chits carry large bodies and dominate a
 * full sync, so a full sync can be split into a non-email pull and an email pull.
 *
 * @property query value for the server's `email` query parameter (null = all chits)
 * @property label human-readable name used in logs
 */
/** Chits per sync page for email pulls — email bodies are large. */
private const val EMAIL_PAGE_LIMIT = 50
/** Chits per sync page otherwise (the server also caps each page by body size). */
private const val DEFAULT_PAGE_LIMIT = 500

enum class SyncEmailScope(val query: String?, val label: String) {
    ALL(null, "all"),
    EXCLUDE_EMAIL("exclude", "no-email"),
    EMAIL_ONLY("only", "email-only")
}

@Singleton
class SyncEngine @Inject constructor(
    private val chitDao: ChitDao,
    private val contactDao: ContactDao,
    private val settingsDao: SettingsDao,
    private val syncMetadataDao: SyncMetadataDao,
    private val edgeCaseHandler: EdgeCaseHandler,
    private val notificationScheduler: NotificationScheduler,
    private val emailNotificationHelper: EmailNotificationHelper,
    private val tagResolver: TagResolver,
    private val gson: Gson,
    private val prefs: SharedPreferences,
    private val apiService: CwocApiService,
    private val networkFallbackState: NetworkFallbackState,
    private val weatherRepository: com.cwoc.app.data.repository.WeatherRepository
) {

    /**
     * Pull changes from the server and apply them locally.
     *
     * @param since high-water mark to pull from (0 = full sync)
     * @param emailScope which chits to pull. Partial scopes (EXCLUDE_EMAIL, EMAIL_ONLY)
     *   never move the high-water mark: doing so would skip the excluded chits that
     *   changed in the meantime. The next normal sync re-pulls from the existing
     *   mark, and duplicate upserts are harmless.
     */
    suspend fun performSync(since: Int = 0, emailScope: SyncEmailScope = SyncEmailScope.ALL): SyncResult {
        val syncStart = System.nanoTime()
        Log.d(TAG, "[PERF] Starting sync with since=$since, scope=${emailScope.label}")

        // Ensure sync metadata row exists
        if (syncMetadataDao.getMetadata() == null) {
            syncMetadataDao.upsert(SyncMetadataEntity())
        }

        // Verify credentials are present before attempting sync
        val serverUrl = prefs.getString("server_url", null)
        val token = prefs.getString("device_token", null)
        if (serverUrl.isNullOrBlank() || token.isNullOrBlank()) {
            Log.e(TAG, "Cannot sync: serverUrl=$serverUrl, token=${if (token != null) "present" else "null"}")
            // Say exactly which credential is missing (never log the values themselves).
            val urlState = when { serverUrl == null -> "NULL"; serverUrl.isBlank() -> "BLANK"; else -> "present" }
            val tokenState = when { token == null -> "NULL"; token.isBlank() -> "BLANK"; else -> "present(len=${token.length})" }
            reportLog("Sync aborted: no server URL or token configured — server_url=$urlState, device_token=$tokenState", "error")
            return SyncResult.Error(0, "Not authenticated")
        }

        syncMetadataDao.updateSyncStatus("syncing")

        try {
          // ── Paged pull ────────────────────────────────────────────────────
          // The server returns at most `pageLimit` chits (and a byte budget) per
          // page, oldest change first. Each page is stored and released before
          // the next is requested, so neither side holds the whole corpus.
          val pageLimit = if (emailScope == SyncEmailScope.EMAIL_ONLY) EMAIL_PAGE_LIMIT else DEFAULT_PAGE_LIMIT
          var after: Int? = null
          var page = 0
          var snapshotVersion = 0
          var totalChits = 0
          var totalContacts = 0
          var totalTagRenames = 0
          // New email chits across all pages of this sync (the new-mail sound rings once per sync)
          val syncNewEmailChits = mutableListOf<com.cwoc.app.data.local.entity.ChitEntity>()
          while (true) {
            page++
            val httpStart = System.nanoTime()
            // Email-only pulls skip contacts and settings — the non-email pull covers them.
            val include = if (emailScope == SyncEmailScope.EMAIL_ONLY) "chits" else "chits,contacts,settings"
            Log.d(TAG, "[PERF] Page $page: GET /api/sync/changes?since=$since&include=$include&email=${emailScope.query ?: "all"}&limit=$pageLimit&after=${after ?: "-"}")
            val response = apiService.getSyncChanges(
                since = since,
                include = include,
                email = emailScope.query,
                limit = pageLimit,
                after = after
            )
            val httpElapsed = (System.nanoTime() - httpStart) / 1_000_000
            Log.d(TAG, "[PERF] HTTP response received in ${httpElapsed}ms, code=${response.code()}")

            if (!response.isSuccessful) {
                Log.e(TAG, "Sync failed: HTTP ${response.code()} ${response.message()}")
                syncMetadataDao.updateSyncStatus("error")
                reportLog("Sync HTTP error: ${response.code()} ${response.message()}", "error")
                return SyncResult.Error(response.code(), response.message())
            }

            val body = response.body()
            if (body == null) {
                Log.e(TAG, "Sync failed: empty response body")
                syncMetadataDao.updateSyncStatus("error")
                reportLog("Sync failed: empty response body", "error")
                return SyncResult.Error(0, "Empty response body")
            }

            Log.d(TAG, "Sync page $page: server_version=${body.server_version}, chits=${body.chits?.size ?: 0}, contacts=${body.contacts?.size ?: 0}, settings=${if (body.settings != null) "present" else "null"}, has_more=${body.has_more}, next_after=${body.next_after}")
            if (page == 1) snapshotVersion = body.server_version
            totalChits += body.chits?.size ?: 0
            totalContacts += body.contacts?.size ?: 0
            totalTagRenames += body.tag_renames?.size ?: 0

            val now = Instant.now().toString()

            // Process chits — handle deletions via EdgeCaseHandler, upsert others, schedule alarms
            body.chits?.let { chits ->
                if (chits.isNotEmpty()) {
                    Log.d(TAG, "Processing ${chits.size} chits")

                    val deletedChits = chits.filter { it.deleted == true }
                    val activeChits = chits.filter { it.deleted != true }

                    // Handle server deletions via EdgeCaseHandler (delete wins over local edits)
                    if (deletedChits.isNotEmpty()) {
                        Log.d(TAG, "Handling ${deletedChits.size} server deletions")
                        deletedChits.forEach { chitDto ->
                            edgeCaseHandler.handleServerDeletion(chitDto.id)
                        }
                    }

                    // Diagnostic: which chits this page delivered, with their versions and attachment payloads
                    reportLog("[SYNC] pull page $page (since=$since): ${chits.size} chit(s): " +
                        chits.take(20).joinToString("; ") { c ->
                            "${c.id} v=${c.sync_version} deleted=${c.deleted} attachments=${c.attachments?.toString()?.take(200)}"
                        })
                    // Upsert non-deleted chits
                    if (activeChits.isNotEmpty()) {
                        Log.d(TAG, "Upserting ${activeChits.size} active chits")
                        val entities = activeChits.map { it.toEntity(now, gson) }
                        // Log first chit for debugging
                        entities.firstOrNull()?.let { first ->
                            Log.d(TAG, "First chit: id=${first.id}, title=${first.title}, status=${first.status}, deleted=${first.deleted}, archived=${first.archived}")
                        }

                        // Detect new email chits BEFORE upserting (so we can tell which are new)
                        // Only show notifications on incremental syncs (since > 0), not initial full sync
                        val newEmailChits = mutableListOf<com.cwoc.app.data.local.entity.ChitEntity>()
                        if (since > 0) {
                            entities.filter { !it.emailMessageId.isNullOrBlank() }.forEach { emailEntity ->
                                val existing = chitDao.getById(emailEntity.id)
                                if (existing == null) {
                                    newEmailChits.add(emailEntity)
                                }
                            }
                        }

                        val upsertStart = System.currentTimeMillis()
                        chitDao.upsertAll(entities)
                        val upsertElapsed = System.currentTimeMillis() - upsertStart
                        Log.d(TAG, "[PERF] upsertAll ${entities.size} chits took ${upsertElapsed}ms")

                        // Fire notifications for new email chits
                        if (newEmailChits.isNotEmpty()) {
                            Log.d(TAG, "Detected ${newEmailChits.size} new email chits — showing notifications")
                            newEmailChits.forEach { emailEntity ->
                                emailNotificationHelper.showEmailNotification(emailEntity)
                            }
                            if (newEmailChits.size > 1) {
                                emailNotificationHelper.showEmailSummaryNotification(newEmailChits.size)
                            }
                            syncNewEmailChits.addAll(newEmailChits)
                        }

                        // Schedule/reschedule alarms for chits with alerts
                        entities.forEach { entity ->
                            if (!entity.alerts.isNullOrBlank() && entity.alerts != "[]" && entity.alerts != "null") {
                                Log.d(TAG, "Scheduling alarms for chit ${entity.id}")
                                notificationScheduler.scheduleAlarms(entity)
                            }
                        }
                    }

                    val dbCount = chitDao.getCount()
                    Log.d(TAG, "Chits processed successfully. DB now has $dbCount total chits")
                } else {
                    Log.d(TAG, "Server returned empty chits list")
                }
            } ?: Log.d(TAG, "Server returned null chits field")

            // Upsert contacts
            body.contacts?.let { contacts ->
                if (contacts.isNotEmpty()) {
                    Log.d(TAG, "Upserting ${contacts.size} contacts")
                    val entities = contacts.map { it.toEntity(now, gson) }
                    contactDao.upsertAll(entities)
                    Log.d(TAG, "Contacts upserted successfully")
                }
            }

            // Replace settings with server version
            body.settings?.let { settings ->
                Log.d(TAG, "Replacing settings with server version")
                val entity = settings.toEntity(now, gson)
                settingsDao.replace(entity)
                // Invalidate tag resolver cache since tag registry may have changed
                tagResolver.invalidateCache()
                Log.d(TAG, "Settings replaced successfully")
            }

            // If settings weren't included in sync response but local settings have
            // missing critical fields (tags, saved_locations), force-fetch from API.
            // This handles the case where settings were updated on the server after
            // the app's initial sync, and the settings sync_version wasn't bumped.
            // Settings only arrive on page 1, so only check for missing fields then.
            if (page == 1 && body.settings == null) {
                val localSettings = settingsDao.get()
                if (localSettings != null && (localSettings.tags.isNullOrBlank() || localSettings.tags == "[]" || localSettings.tags == "null" ||
                    localSettings.savedLocations.isNullOrBlank() || localSettings.savedLocations == "[]" || localSettings.savedLocations == "null")) {
                    Log.d(TAG, "Local settings missing tags or savedLocations — force-fetching from API")
                    try {
                        val settingsResp = apiService.getSettings(localSettings.userId)
                        if (settingsResp.isSuccessful) {
                            val serverMap = settingsResp.body()
                            if (serverMap != null) {
                                val serverTags = serverMap["tags"]
                                val serverLocations = serverMap["saved_locations"]
                                val tagsJson = serverTags?.let { gson.toJson(it) }
                                val locationsJson = serverLocations?.let { gson.toJson(it) }
                                if ((tagsJson != null && tagsJson != "null" && tagsJson != "[]") ||
                                    (locationsJson != null && locationsJson != "null" && locationsJson != "[]")) {
                                    val updatedEntity = localSettings.copy(
                                        tags = if (tagsJson != null && tagsJson != "null" && tagsJson != "[]") tagsJson else localSettings.tags,
                                        savedLocations = if (locationsJson != null && locationsJson != "null" && locationsJson != "[]") locationsJson else localSettings.savedLocations
                                    )
                                    settingsDao.replace(updatedEntity)
                                    // Invalidate tag resolver cache since tags may have been fetched
                                    tagResolver.invalidateCache()
                                    Log.d(TAG, "Force-fetched settings: tags=${tagsJson?.take(50)}, savedLocations=${locationsJson?.take(50)}")
                                }
                            }
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to force-fetch settings (best-effort): ${e.message}")
                    }
                }
            }

            // Process tag renames — propagate to all local chits without dirtying
            body.tag_renames?.let { tagRenames ->
                if (tagRenames.isNotEmpty()) {
                    Log.d(TAG, "Processing ${tagRenames.size} tag renames")
                    tagRenames.forEach { rename ->
                        Log.d(TAG, "Applying tag rename: '${rename.old_tag}' -> '${rename.new_tag}'")
                        edgeCaseHandler.applyTagRename(rename.old_tag, rename.new_tag)
                    }
                    Log.d(TAG, "Tag renames applied successfully")
                }
            }

            // ── Page done: advance the high-water mark, then fetch the next page ──
            val hasMore = body.has_more == true
            val nextAfter = body.next_after
            if (emailScope == SyncEmailScope.ALL) {
                // Mid-sync: everything up to nextAfter is stored, so a sync that dies
                // here resumes from there. Never jump past the page-1 snapshot —
                // contacts/settings were only sent up to that version.
                val mark = if (hasMore && nextAfter != null) minOf(nextAfter, snapshotVersion) else snapshotVersion
                syncMetadataDao.updateHighWaterMark(mark, now)
            } else if (!hasMore) {
                Log.d(TAG, "Partial sync (${emailScope.label}) — leaving high-water mark unchanged")
            }
            if (!hasMore) break
            if (nextAfter == null || (after != null && nextAfter <= after)) {
                // Defensive: a cursor that doesn't advance would loop forever.
                Log.e(TAG, "Sync paging stopped: cursor did not advance (after=$after, next_after=$nextAfter)")
                reportLog("Sync paging stopped: cursor did not advance (after=$after, next_after=$nextAfter, page=$page)", "error")
                break
            }
            after = nextAfter
          }
            syncMetadataDao.updateSyncStatus("idle")

            // New-mail sound: once per sync, per inbox (sound library, category "email")
            if (syncNewEmailChits.isNotEmpty()) {
                try {
                    emailNotificationHelper.playNewMailSounds(syncNewEmailChits)
                } catch (e: Exception) {
                    Log.e(TAG, "New-mail sound failed for ${syncNewEmailChits.size} new email chits: ${e.javaClass.simpleName}: ${e.message}", e)
                    reportLog("[Sounds] New-mail sound failed: ${e.javaClass.simpleName}: ${e.message}", "error")
                }
            }

            val finalDbCount = chitDao.getCount()
            val syncElapsed = (System.nanoTime() - syncStart) / 1_000_000
            val connectionType = if (networkFallbackState.isFallback.value) "fallback (${networkFallbackState.activeLabel.value})" else "primary"
            Log.d(TAG, "[PERF] Sync complete via $connectionType in ${syncElapsed}ms. pages=$page, snapshot=$snapshotVersion, DB chit count: $finalDbCount")
            reportLog("[PERF] Sync complete via $connectionType (scope=${emailScope.label}, since=$since): ${syncElapsed}ms total, pages=$page, version=$snapshotVersion, chits_received=$totalChits, contacts_received=$totalContacts, tag_renames=$totalTagRenames, db_chit_count=$finalDbCount", "info")

            // ── Fetch user profile via the SAME working apiService that just synced ──
            // This ensures profile_image_url is always populated using the proven sync pipeline.
            try {
                val meResponse = apiService.getMe()
                if (meResponse.isSuccessful) {
                    val profile = meResponse.body()
                    if (profile != null) {
                        prefs.edit()
                            .putString("user_display_name", profile.displayName)
                            .putString("user_username", profile.username)
                            .putString("user_id", profile.userId)
                            .putString("user_profile_image_url", profile.profileImageUrl)
                            .apply()
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to fetch user profile during sync: ${e.message}")
            }

            // Best-effort: refresh weather forecasts cache during sync
            try {
                weatherRepository.refreshFromServer()
                Log.d(TAG, "Weather forecasts refreshed during sync")
            } catch (e: Exception) {
                Log.w(TAG, "Failed to refresh weather during sync: ${e.message}")
            }

            // Best-effort: cache Tailscale URL after successful sync (Req 1.1, 1.5)
            try {
                val tsResponse = apiService.getTailscaleStatus()
                if (tsResponse.isSuccessful) {
                    val tsData = tsResponse.body()
                    if (tsData?.status == "active" && !tsData.ip.isNullOrBlank()) {
                        prefs.edit()
                            .putString("tailscale_server_url", "http://${tsData.ip}:3333")
                            .apply()
                        Log.d(TAG, "Cached Tailscale URL: http://${tsData.ip}:3333")
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to cache Tailscale URL during sync: ${e.message}")
            }

            return SyncResult.Success(snapshotVersion)

        } catch (e: IOException) {
            Log.e(TAG, "Sync IOException: ${e.message}", e)
            syncMetadataDao.updateSyncStatus("error")
            reportLog("Sync IOException: ${e.message}", "error")
            return SyncResult.NetworkError(e.message ?: "Network error")
        } catch (e: Exception) {
            Log.e(TAG, "Sync Exception: ${e.javaClass.simpleName}: ${e.message}", e)
            syncMetadataDao.updateSyncStatus("error")
            reportLog("Sync Exception: ${e.javaClass.simpleName}: ${e.message}", "error")
            return SyncResult.NetworkError("${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /**
     * Report a log entry to the server's client-log endpoint for remote diagnostics.
     * Fire-and-forget — failures are silently logged locally.
     */
    suspend fun reportLog(message: String, level: String = "info") {
        try {
            withContext(Dispatchers.IO) {
                val request = ClientLogRequest(
                    message = message,
                    level = level,
                    source = "android-sync",
                    timestamp = Instant.now().toString()
                )
                val response = apiService.postClientLog(request)
                if (!response.isSuccessful) {
                    Log.w(TAG, "Client log POST failed: HTTP ${response.code()}")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to report to server: ${e.message}")
        }
    }
}
