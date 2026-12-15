package com.cwoc.app.data.remote

import com.cwoc.app.data.remote.dto.ArchiveOriginalRequest
import com.cwoc.app.data.remote.dto.BackupConfigSaveRequestDto
import com.cwoc.app.data.remote.dto.BackupOperationResponseDto
import com.cwoc.app.data.remote.dto.BackupRestoreRequestDto
import com.cwoc.app.data.remote.dto.BackupSnapshotsResponseDto
import com.cwoc.app.data.remote.dto.BackupStatusResponseDto
import com.cwoc.app.data.remote.dto.BackupTargetDto
import com.cwoc.app.data.remote.dto.BackupTargetsResponseDto
import com.cwoc.app.data.remote.dto.CreateBundleRequest
import com.cwoc.app.data.remote.dto.RuleHabitDto
import com.cwoc.app.data.remote.dto.DeviceTokenRequest
import com.cwoc.app.data.remote.dto.DeviceTokenResponse
import com.cwoc.app.data.remote.dto.MarkReadRequest
import com.cwoc.app.data.remote.dto.PgpKeyRequest
import com.cwoc.app.data.remote.dto.PgpKeyResponse
import com.cwoc.app.data.remote.dto.ReorderBundlesRequest
import com.cwoc.app.data.remote.dto.ScheduleEmailRequest
import com.cwoc.app.data.remote.dto.StandaloneAlertDto
import com.cwoc.app.data.remote.dto.RenameSoundRequestDto
import com.cwoc.app.data.remote.dto.RingtoneRequestDto
import com.cwoc.app.data.remote.dto.SoundDto
import com.cwoc.app.data.remote.dto.SoundsResponseDto
import com.cwoc.app.data.remote.dto.SyncResponseDto
import com.cwoc.app.data.remote.dto.SyncPushRequestDto
import com.cwoc.app.data.remote.dto.SyncPushResponseDto
import com.cwoc.app.data.remote.dto.ClientLogRequest
import com.cwoc.app.data.remote.dto.ClientLogResponse
import com.cwoc.app.data.remote.dto.AttachmentUploadResponse
import com.cwoc.app.data.remote.dto.UpdateBundleRequest
import com.cwoc.app.data.remote.dto.DropEmailRequest
import com.cwoc.app.data.remote.dto.DropEmailResponse
import okhttp3.MultipartBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Part
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Streaming
import retrofit2.http.Url

/**
 * Retrofit service interface for the CWOC server API.
 * All methods are suspend functions returning Response<T> for explicit error handling.
 */
interface CwocApiService {

    /**
     * Authenticate with the server using device credentials.
     * Returns a device token for subsequent API calls.
     */
    @POST("/api/auth/device-token")
    suspend fun authenticate(
        @Body request: DeviceTokenRequest
    ): Response<DeviceTokenResponse>

    /**
     * Get the authenticated user's profile info.
     * Returns display_name, username, user_id, email, is_admin, profile_image_url, etc.
     */
    @GET("/api/auth/me")
    suspend fun getMe(): Response<UserProfileResponse>

    /**
     * Get list of notifications for the authenticated user.
     * Optionally filter by device type (mobile/desktop).
     */
    @GET("/api/notifications")
    suspend fun getNotifications(
        @Query("device") device: String? = "mobile"
    ): Response<List<NotificationDto>>

    /**
     * Accept or decline a notification (RSVP).
     */
    @retrofit2.http.PATCH("/api/notifications/{id}")
    suspend fun updateNotification(
        @Path("id") notificationId: String,
        @Body body: Map<String, @JvmSuppressWildcards Any?>
    ): Response<Map<String, Any?>>

    /**
     * Dismiss a notification.
     */
    @retrofit2.http.DELETE("/api/notifications/{id}")
    suspend fun dismissNotification(
        @Path("id") notificationId: String
    ): Response<Unit>

    /**
     * Snooze a notification for a given number of minutes.
     */
    @POST("/api/notifications/{id}/snooze")
    suspend fun snoozeNotification(
        @Path("id") notificationId: String,
        @Body body: Map<String, @JvmSuppressWildcards Any?>
    ): Response<Map<String, Any?>>

    // ─── Sound library endpoints ────────────────────────────────────────────

    /** The whole sound library (built-ins first) plus the normalized sound settings. */
    @GET("/api/sounds")
    suspend fun getSounds(): Response<SoundsResponseDto>

    /** Upload a sound file ("file" part) with an optional display "name" part. */
    @Multipart
    @POST("/api/sounds")
    suspend fun uploadSound(
        @Part file: MultipartBody.Part,
        @Part name: MultipartBody.Part
    ): Response<SoundDto>

    /** Register a phone ringtone (content:// uri) as a library sound. */
    @POST("/api/sounds/ringtone")
    suspend fun addRingtone(
        @Body body: RingtoneRequestDto
    ): Response<SoundDto>

    /** Rename a library sound (not allowed for built-ins). */
    @PUT("/api/sounds/{id}")
    suspend fun renameSound(
        @Path("id") soundId: String,
        @Body body: RenameSoundRequestDto
    ): Response<Map<String, Any?>>

    /** Delete a library sound (not allowed for built-ins). */
    @DELETE("/api/sounds/{id}")
    suspend fun deleteSound(
        @Path("id") soundId: String
    ): Response<Map<String, Any?>>

    /**
     * Download a sound file from a relative url such as /api/sounds/{id}/file
     * or /static/sounds/alarm.mp3. @Url resolves it against the same base URL,
     * so auth and the LAN/Tailscale fallback interceptors apply.
     */
    @Streaming
    @GET
    suspend fun downloadSound(@Url url: String): Response<ResponseBody>

    // ─── Standalone alerts endpoints ────────────────────────────────────────

    /**
     * Get all standalone alerts (alarms, timers, stopwatches).
     */
    @GET("/api/standalone-alerts")
    suspend fun getStandaloneAlerts(): Response<List<StandaloneAlertDto>>

    /**
     * Create a new standalone alert.
     */
    @POST("/api/standalone-alerts")
    suspend fun createStandaloneAlert(
        @Body body: Map<String, @JvmSuppressWildcards Any?>
    ): Response<StandaloneAlertDto>

    /**
     * Update an existing standalone alert.
     */
    @retrofit2.http.PUT("/api/standalone-alerts/{id}")
    suspend fun updateStandaloneAlert(
        @Path("id") alertId: String,
        @Body body: Map<String, @JvmSuppressWildcards Any?>
    ): Response<Unit>

    /**
     * Delete a standalone alert.
     */
    @retrofit2.http.DELETE("/api/standalone-alerts/{id}")
    suspend fun deleteStandaloneAlert(
        @Path("id") alertId: String
    ): Response<Unit>

    /**
     * Fetch the login message (instance name + welcome message) for the login screen.
     * No auth required — called before authentication.
     */
    @GET("/api/auth/login-message")
    suspend fun getLoginMessage(): Response<LoginMessageResponse>

    /**
     * Fetch sync changes from the server since a given version.
     * Returns chits, contacts, and settings that have changed.
     */
    /** Save an alert dismiss/snooze; the server broadcasts it to every device. */
    @POST("/api/alert-state")
    suspend fun setAlertState(
        @Body body: Map<String, @JvmSuppressWildcards Any?>
    ): Response<Unit>

    /** Current dismissed/snoozed alert states (rows: alert_key, state, until_ts, updated_at). */
    @GET("/api/alert-state")
    suspend fun getAlertStates(): Response<List<Map<String, @JvmSuppressWildcards Any?>>>

    @GET("/api/sync/changes")
    suspend fun getSyncChanges(
        @Query("since") since: Int,
        @Query("include") include: String = "chits,contacts,settings",
        /** Email chit filter: null/"all" = every chit, "exclude" = no email, "only" = email only. */
        @Query("email") email: String? = null,
        /** Paging: max chits per page (null = no paging, everything in one reply). */
        @Query("limit") limit: Int? = null,
        /** Paging cursor from the previous page's `next_after` (null on the first page). */
        @Query("after") after: Int? = null
    ): Response<SyncResponseDto>

    /**
     * Push locally-modified (dirty) chits to the server.
     * Returns per-chit results (accepted, created, merged, error) and updated server version.
     */
    @POST("/api/sync/push")
    suspend fun pushChanges(
        @Body request: SyncPushRequestDto
    ): Response<SyncPushResponseDto>

    /**
     * Post a client log entry to the server for remote diagnostics.
     * No auth required — works even before device authentication.
     */
    @POST("/api/client-log")
    suspend fun postClientLog(
        @Body entry: ClientLogRequest
    ): Response<ClientLogResponse>

    /**
     * Dismiss the conflict banner for a chit on the server.
     * Clears the has_unviewed_conflict flag server-side.
     * If this call fails due to network issues, the server will clear
     * the flag on the next successful sync cycle.
     */
    @POST("/api/chit/{id}/dismiss-conflict")
    suspend fun dismissConflict(
        @Path("id") chitId: String
    ): Response<Unit>

    /**
     * PATCH only the checklist field of a chit (auto-save).
     * Used by ChecklistZoneV2 for debounced auto-save without saving the entire chit.
     */
    @retrofit2.http.PATCH("/api/chits/{id}/checklist")
    suspend fun patchChecklist(
        @Path("id") chitId: String,
        @Body body: Map<String, @JvmSuppressWildcards Any?>
    ): Response<Unit>

    /**
     * PATCH specific fields on a chit without sending the entire entity.
     * Used by RolloverPersister and other targeted field updates.
     */
    @retrofit2.http.PATCH("/api/chits/{id}/fields")
    suspend fun patchChitFields(
        @Path("id") chitId: String,
        @Body fields: Map<String, @JvmSuppressWildcards Any?>
    ): Response<Unit>

    /**
     * Update RSVP status for a shared chit.
     * Used by card-level accept/decline buttons (matching web's PATCH /api/chits/{id}/rsvp).
     */
    @retrofit2.http.PATCH("/api/chits/{id}/rsvp")
    suspend fun patchRsvp(
        @Path("id") chitId: String,
        @Body body: Map<String, String>
    ): Response<Unit>

    /**
     * Download an attachment file by ID.
     * Uses @Streaming to avoid loading the entire file into memory.
     */
    @Streaming
    @GET("/api/chits/{chitId}/attachments/{attachmentId}")
    suspend fun downloadAttachment(
        @Path("chitId") chitId: String,
        @Path("attachmentId") attachmentId: String
    ): Response<ResponseBody>

    /**
     * Upload an attachment file via multipart POST.
     * Returns the server-assigned metadata for the uploaded file.
     */
    @Multipart
    @POST("/api/chits/{chitId}/attachments")
    suspend fun uploadAttachment(
        @Path("chitId") chitId: String,
        @Part file: MultipartBody.Part
    ): Response<AttachmentUploadResponse>

    /**
     * Delete an attachment from a chit.
     */
    @DELETE("/api/chits/{chitId}/attachments/{attachmentId}")
    suspend fun deleteAttachment(
        @Path("chitId") chitId: String,
        @Path("attachmentId") attachmentId: String
    ): Response<Unit>

    /**
     * Fetch weather forecasts for all saved locations.
     * Returns forecast data (16-day daily) for each configured location.
     */
    @GET("/api/weather/forecasts")
    suspend fun getWeatherForecasts(): Response<com.cwoc.app.ui.screens.weather.WeatherForecastsResponse>

    /**
     * Fetch the help documentation index.
     * Returns the index content and list of available doc filenames.
     */
    @GET("/api/docs")
    suspend fun getDocsIndex(): Response<DocsIndexResponse>

    /**
     * Fetch the content of a specific help documentation topic by slug.
     * The slug is the filename without the .md extension.
     */
    @GET("/api/docs/{slug}")
    suspend fun getDocContent(
        @Path("slug") slug: String
    ): Response<DocContentResponse>

    /**
     * Send an email draft via the server.
     * The server handles SMTP delivery and moves the chit to Sent folder.
     */
    @POST("/api/email/send/{chitId}")
    suspend fun sendEmail(
        @Path("chitId") chitId: String
    ): Response<EmailSendResponse>

    // ─── Contact-specific endpoints ─────────────────────────────────────────

    /**
     * Toggle a contact's favorite status.
     */
    @retrofit2.http.PATCH("/api/contacts/{id}/favorite")
    suspend fun toggleContactFavorite(
        @Path("id") contactId: String
    ): Response<Map<String, Any>>

    /**
     * Upload a profile image for a contact.
     */
    @Multipart
    @POST("/api/contacts/{id}/image")
    suspend fun uploadContactImage(
        @Path("id") contactId: String,
        @Part file: MultipartBody.Part
    ): Response<Map<String, String>>

    /**
     * Remove a contact's profile image.
     */
    @retrofit2.http.DELETE("/api/contacts/{id}/image")
    suspend fun deleteContactImage(
        @Path("id") contactId: String
    ): Response<Unit>

    /**
     * Import contacts from a .vcf or .csv file.
     */
    @Multipart
    @POST("/api/contacts/import")
    suspend fun importContacts(
        @Part file: MultipartBody.Part
    ): Response<ImportResultDto>

    /**
     * Export all contacts as .vcf or .csv file.
     */
    @Streaming
    @GET("/api/contacts/export")
    suspend fun exportContacts(
        @Query("format") format: String
    ): Response<ResponseBody>

    /**
     * Export a single contact as .vcf file.
     */
    @Streaming
    @GET("/api/contacts/{id}/export")
    suspend fun exportSingleContact(
        @Path("id") contactId: String,
        @Query("format") format: String
    ): Response<ResponseBody>

    /**
     * Get list of soft-deleted contacts (trash).
     */
    @GET("/api/trash/contacts")
    suspend fun getTrashContacts(): Response<List<Map<String, Any?>>>

    /**
     * Restore a soft-deleted contact from trash.
     */
    @POST("/api/trash/contacts/{id}/restore")
    suspend fun restoreContact(
        @Path("id") contactId: String
    ): Response<Unit>

    /**
     * Permanently delete a contact from trash.
     */
    @retrofit2.http.DELETE("/api/trash/contacts/{id}/purge")
    suspend fun purgeContact(
        @Path("id") contactId: String
    ): Response<Unit>

    /**
     * Get list of switchable users (for People page Users section).
     */
    @GET("/api/auth/switchable-users")
    suspend fun getSwitchableUsers(): Response<List<SwitchableUserDto>>

    /**
     * Get virtual calendar entries for contact birthdays/anniversaries.
     */
    @GET("/api/contacts/birthdays")
    suspend fun getContactBirthdays(): Response<List<Map<String, Any?>>>

    // ─── Settings endpoints ─────────────────────────────────────────────────

    /**
     * Load all settings for a user.
     */
    @GET("/api/settings/{user_id}")
    suspend fun getSettings(
        @Path("user_id") userId: String
    ): Response<Map<String, Any?>>

    /**
     * Save settings (partial update). Only fields present in the body are updated.
     */
    @POST("/api/settings")
    suspend fun saveSettings(
        @Body settings: Map<String, @JvmSuppressWildcards Any?>
    ): Response<Map<String, Any?>>

    // ─── Email test connection ──────────────────────────────────────────────

    /**
     * Test email IMAP/SMTP connectivity with current credentials.
     */
    @POST("/api/email/test-connection")
    suspend fun testEmailConnection(
        @Body config: Map<String, @JvmSuppressWildcards Any?>
    ): Response<EmailTestConnectionResponse>

    // ─── Email backfill ─────────────────────────────────────────────────────

    /**
     * Estimate mailbox size for backfill (message count and storage).
     */
    @POST("/api/email/backfill-estimate")
    suspend fun emailBackfillEstimate(): Response<EmailBackfillEstimateResponse>

    /**
     * Trigger email sync (with optional backfill flag to pull all messages).
     */
    @POST("/api/email/sync")
    suspend fun emailSync(
        @Body body: Map<String, @JvmSuppressWildcards Any?>
    ): Response<EmailSyncResponse>

    // ─── Ntfy endpoints ─────────────────────────────────────────────────────

    /**
     * Get ntfy service status (reachability check).
     */
    @GET("/api/network-access/ntfy/status")
    suspend fun getNtfyStatus(): Response<NtfyStatusResponse>

    /**
     * Send a test notification to the user's ntfy topic.
     */
    @POST("/api/network-access/ntfy/test")
    suspend fun testNtfy(): Response<NtfyTestResponse>

    /**
     * Enable the ntfy provider.
     */
    @POST("/api/network-access/ntfy/enable")
    suspend fun enableNtfy(): Response<NtfyToggleResponse>

    /**
     * Disable the ntfy provider.
     */
    @POST("/api/network-access/ntfy/disable")
    suspend fun disableNtfy(): Response<NtfyToggleResponse>

    // ─── Tailscale endpoints ────────────────────────────────────────────────

    /**
     * Get Tailscale service status (installation and connection state).
     */
    @GET("/api/network-access/tailscale/status")
    suspend fun getTailscaleStatus(): Response<TailscaleStatusResponse>

    /**
     * Connect (bring up) Tailscale with the saved auth key.
     */
    @POST("/api/network-access/tailscale/up")
    suspend fun connectTailscale(): Response<TailscaleConnectResponse>

    /**
     * Disconnect (bring down) Tailscale.
     */
    @POST("/api/network-access/tailscale/down")
    suspend fun disconnectTailscale(): Response<TailscaleDisconnectResponse>

    /**
     * Save Tailscale config (auth key, enabled state).
     */
    @POST("/api/network-access/tailscale")
    suspend fun saveTailscaleConfig(
        @Body config: Map<String, @JvmSuppressWildcards Any?>
    ): Response<Map<String, Any?>>

    // ─── Home Assistant endpoints ───────────────────────────────────────────

    /**
     * Save Home Assistant config (URL, token, poll interval).
     */
    @POST("/api/ha/config")
    suspend fun saveHaConfig(
        @Body config: HaConfigRequest
    ): Response<HaConfigSaveResponse>

    /**
     * Get Home Assistant config (with masked token).
     */
    @GET("/api/ha/config")
    suspend fun getHaConfig(): Response<HaConfigResponse>

    /**
     * Test Home Assistant connection.
     */
    @POST("/api/ha/config/test")
    suspend fun testHaConnection(): Response<HaTestResponse>

    /**
     * Regenerate the HA webhook secret.
     */
    @POST("/api/ha/config/regenerate-webhook")
    suspend fun regenerateHaWebhook(): Response<HaWebhookRegenerateResponse>

    // ─── Disk usage & version ───────────────────────────────────────────────

    /**
     * Get disk usage stats (total, used, free, percent, cwoc data size).
     */
    @GET("/api/disk-usage")
    suspend fun getDiskUsage(): Response<DiskUsageResponse>

    /**
     * Get server version info.
     */
    @GET("/api/version")
    suspend fun getVersion(): Response<VersionResponse>

    // ─── Update / upgrade ───────────────────────────────────────────────────

    /**
     * Stream upgrade logs via SSE. Use @Streaming to avoid buffering the
     * entire response in memory. The caller should read the ResponseBody
     * as a stream and parse SSE events (or use OkHttp EventSource).
     */
    @Streaming
    @GET("/api/update/run")
    suspend fun streamUpgrade(): Response<ResponseBody>

    /**
     * Get the last upgrade log text.
     */
    @GET("/api/update/log")
    suspend fun getUpdateLog(): Response<UpdateLogResponse>

    // ─── Restart ────────────────────────────────────────────────────────────

    /**
     * Restart the CWOC service. Admin only.
     */
    @POST("/api/restart")
    suspend fun restartService(): Response<RestartResponse>

    // ─── Release notes ──────────────────────────────────────────────────────

    /**
     * Get all daily release notes, newest first.
     */
    @GET("/api/release-notes")
    suspend fun getReleaseNotes(): Response<ReleaseNotesResponse>

    // ─── Export endpoints ───────────────────────────────────────────────────

    /**
     * Export chit data as JSON.
     */
    @Streaming
    @GET("/api/export/chits")
    suspend fun exportChits(): Response<ResponseBody>

    /**
     * Export user data (settings + contacts) as JSON.
     */
    @Streaming
    @GET("/api/export/userdata")
    suspend fun exportUsers(): Response<ResponseBody>

    /**
     * Export all data (chits + settings + contacts) as JSON.
     */
    @Streaming
    @GET("/api/export/all")
    suspend fun exportAll(): Response<ResponseBody>

    // ─── Import endpoint ────────────────────────────────────────────────────

    /**
     * Import data from a JSON export envelope.
     * The body contains the export JSON with a "type" field indicating chits/userdata/all.
     */
    @POST("/api/import/all")
    suspend fun importAll(
        @Body data: Map<String, @JvmSuppressWildcards Any?>
    ): Response<ImportDataResponse>

    /**
     * Import chit data from a JSON export envelope.
     */
    @POST("/api/import/chits")
    suspend fun importChits(
        @Body data: Map<String, @JvmSuppressWildcards Any?>
    ): Response<ImportDataResponse>

    /**
     * Import user data (settings + contacts) from a JSON export envelope.
     */
    @POST("/api/import/userdata")
    suspend fun importUserdata(
        @Body data: Map<String, @JvmSuppressWildcards Any?>
    ): Response<ImportDataResponse>

    /**
     * Import an ICS calendar file as chits.
     * Body: { "ics_content": "<raw .ics file text>" }
     */
    @POST("/api/import/ics")
    suspend fun importIcs(
        @Body body: Map<String, @JvmSuppressWildcards Any?>
    ): Response<IcsImportResponse>

    // ─── Bundles endpoints ──────────────────────────────────────────────────

    /**
     * List all email bundles for the authenticated user.
     * Server returns { "bundles_multi_placement": bool, "bundles": [...] }
     */
    @GET("/api/bundles")
    suspend fun getBundles(): Response<BundlesResponse>

    /**
     * Disable an auto-bundle (set display_order to -1, strip tags from emails).
     */
    @POST("/api/bundles/{bundle_id}/disable")
    suspend fun disableBundle(
        @Path("bundle_id") bundleId: String
    ): Response<BundleToggleResponse>

    /**
     * Enable a previously disabled bundle (restore display_order).
     */
    @POST("/api/bundles/{bundle_id}/enable")
    suspend fun enableBundle(
        @Path("bundle_id") bundleId: String
    ): Response<BundleToggleResponse>

    /**
     * Create a new email bundle.
     */
    @POST("/api/bundles")
    suspend fun createBundle(
        @Body request: CreateBundleRequest
    ): Response<BundleDto>

    /**
     * Update an existing email bundle.
     */
    @retrofit2.http.PUT("/api/bundles/{id}")
    suspend fun updateBundle(
        @Path("id") id: String,
        @Body request: UpdateBundleRequest
    ): Response<BundleDto>

    /**
     * Delete an email bundle.
     */
    @retrofit2.http.DELETE("/api/bundles/{id}")
    suspend fun deleteBundle(
        @Path("id") id: String
    ): Response<Unit>

    /**
     * Reorder email bundles by providing an ordered list of IDs.
     */
    @retrofit2.http.PUT("/api/bundles/reorder")
    suspend fun reorderBundles(
        @Body request: ReorderBundlesRequest
    ): Response<Unit>

    /**
     * Add a classification rule to a bundle for auto-classifying future emails.
     * POST /api/bundles/{bundleId}/add-rule
     * Body: { "match_type": "sender"|"subject", "match_value": "..." }
     */
    @POST("/api/bundles/{bundleId}/add-rule")
    suspend fun addRuleToBundle(
        @Path("bundleId") bundleId: String,
        @Body body: Map<String, String>
    ): Response<Map<String, Any>>

    /**
     * Unified drop-email endpoint: move an email to a bundle with optional rule creation.
     * POST /api/bundles/{bundleId}/drop-email
     * Supports modes: move_once, always_sender, always_subject, always_recipient.
     */
    @POST("/api/bundles/{bundleId}/drop-email")
    suspend fun dropEmailToBundle(
        @Path("bundleId") bundleId: String,
        @Body request: DropEmailRequest
    ): Response<DropEmailResponse>

    // ─── Email operation endpoints ──────────────────────────────────────────

    /**
     * Schedule an email for later delivery, or cancel a scheduled send.
     */
    @POST("/api/email/schedule/{chitId}")
    suspend fun scheduleEmail(
        @Path("chitId") chitId: String,
        @Body request: ScheduleEmailRequest
    ): Response<Unit>

    /**
     * Archive the original email after sending a reply.
     */
    @POST("/api/email/archive-original")
    suspend fun archiveOriginal(
        @Body request: ArchiveOriginalRequest
    ): Response<Unit>

    /**
     * Mark an email as read or unread.
     */
    @retrofit2.http.PATCH("/api/email/{id}/read")
    suspend fun markEmailRead(
        @Path("id") id: String,
        @Body request: MarkReadRequest
    ): Response<Unit>

    /**
     * Download the raw .eml file for an email.
     * Uses @Streaming to avoid loading the entire file into memory.
     */
    @Streaming
    @GET("/api/email/{chitId}/raw")
    suspend fun downloadRawEmail(
        @Path("chitId") chitId: String
    ): Response<ResponseBody>

    // ─── PGP endpoint ───────────────────────────────────────────────────────

    /**
     * Retrieve the user's private PGP key (requires password confirmation).
     */
    @POST("/api/auth/private-pgp-key")
    suspend fun getPrivatePgpKey(
        @Body request: PgpKeyRequest
    ): Response<PgpKeyResponse>

    /**
     * Reset all sort orders and manual item ordering for every view.
     * Clears all saved sort preferences.
     */
    @POST("/api/settings/reset-sort-orders")
    suspend fun resetSortOrders(): Response<ResetSortOrdersResponse>

    /**
     * Get all manual sort orders for all views.
     */
    @GET("/api/sort-orders")
    suspend fun getSortOrders(): Response<Map<String, List<String>>>

    /**
     * Save manual sort order for a specific view tab.
     */
    @PUT("/api/sort-orders/{tab}")
    suspend fun saveSortOrder(
        @Path("tab") tab: String,
        @Body body: Map<String, @JvmSuppressWildcards Any>
    ): Response<Unit>

    /**
     * Persist reordered chit IDs for a specific view tab (typed version).
     * Used by drag-to-reorder in Notes, Checklists, Projects, and Email Bundles.
     */
    @PUT("/api/sort-orders/{tab}")
    suspend fun reorderChits(
        @Path("tab") tab: String,
        @Body request: com.cwoc.app.data.remote.dto.ReorderRequest
    ): Response<Unit>

    /**
     * Get all sort preferences (field + direction per tab).
     */
    @GET("/api/sort-preferences")
    suspend fun getSortPreferences(): Response<Map<String, Map<String, String>>>

    /**
     * Save sort preference for a specific view tab.
     */
    @PUT("/api/sort-preferences/{tab}")
    suspend fun saveSortPreference(
        @Path("tab") tab: String,
        @Body body: Map<String, String>
    ): Response<Unit>

    /**
     * Fetch custom objects assigned to a specific zone.
     * Used by the Health Indicators zone to get indicator names, units, and value types.
     */
    @GET("/api/custom-objects/zone/{zoneId}")
    suspend fun getCustomObjectsForZone(
        @Path("zoneId") zoneId: String
    ): Response<List<IndicatorObject>>

    // ─── Rules endpoints ────────────────────────────────────────────────────

    /**
     * Fetch habit rules from the rules engine.
     * When habit=true, returns only rules with habit_mode enabled,
     * each including a computed habit_summary with streak/status info.
     */
    @GET("/api/rules")
    suspend fun getHabitRules(
        @Query("habit") habit: Boolean = true
    ): Response<List<RuleHabitDto>>

    // ─── Search endpoints ───────────────────────────────────────────────────

    /**
     * Search chits by query string. Returns matching chits with matched field info.
     */
    @GET("/api/chits/search")
    suspend fun searchChits(
        @Query("q") query: String
    ): Response<List<com.cwoc.app.data.remote.dto.ChitSearchResult>>

    // ─── Backup endpoints ───────────────────────────────────────────────────

    /**
     * Get all backup targets and any orphaned repos.
     */
    @GET("/api/backup/targets")
    suspend fun getBackupTargets(): Response<BackupTargetsResponseDto>

    /**
     * Get backup config for a specific target (or the default if target_id is null).
     */
    @GET("/api/backup/config")
    suspend fun getBackupConfig(@Query("target_id") targetId: String?): Response<BackupTargetDto>

    /**
     * Save (create or update) a backup target configuration.
     */
    @POST("/api/backup/config")
    suspend fun saveBackupConfig(@Body config: BackupConfigSaveRequestDto): Response<BackupOperationResponseDto>

    /**
     * Remove a backup target configuration (preserves repo data on disk).
     */
    @DELETE("/api/backup/config/{targetId}")
    suspend fun deleteBackupConfig(@Path("targetId") targetId: String): Response<BackupOperationResponseDto>

    /**
     * Remove a backup target configuration AND permanently delete all repo data.
     */
    @DELETE("/api/backup/config/{targetId}/destroy")
    suspend fun deleteBackupConfigAndData(@Path("targetId") targetId: String): Response<BackupOperationResponseDto>

    /**
     * Delete an orphaned backup repository by path.
     */
    @DELETE("/api/backup/orphan")
    suspend fun deleteOrphanRepo(@Query("path") path: String): Response<BackupOperationResponseDto>

    /**
     * Run a backup now. If target_id is null, backs up all targets.
     */
    @POST("/api/backup/run")
    suspend fun runBackup(@Query("target_id") targetId: String? = null): Response<BackupOperationResponseDto>

    /**
     * Get snapshots for a backup target.
     */
    @GET("/api/backup/snapshots")
    suspend fun getBackupSnapshots(@Query("target_id") targetId: String?): Response<BackupSnapshotsResponseDto>

    /**
     * Delete a specific snapshot from a backup target.
     */
    @DELETE("/api/backup/snapshots/{snapshotId}")
    suspend fun deleteBackupSnapshot(
        @Path("snapshotId") snapshotId: String,
        @Query("target_id") targetId: String?
    ): Response<BackupOperationResponseDto>

    /**
     * Restore a backup snapshot to the server.
     */
    @POST("/api/backup/restore")
    suspend fun restoreBackupSnapshot(@Body request: BackupRestoreRequestDto): Response<BackupOperationResponseDto>

    /**
     * Prune old snapshots based on retention policy.
     */
    @POST("/api/backup/prune")
    suspend fun pruneBackupSnapshots(@Query("target_id") targetId: String?): Response<BackupOperationResponseDto>

    /**
     * Get backup status (reachability check) for a target.
     */
    @GET("/api/backup/status")
    suspend fun getBackupStatus(@Query("target_id") targetId: String?): Response<BackupStatusResponseDto>

    /**
     * Get backup info (repo stats) for a target.
     */
    @GET("/api/backup/info")
    suspend fun getBackupInfo(@Query("target_id") targetId: String?): Response<BackupOperationResponseDto>

    /**
     * Download a backup snapshot archive. Returns the response body for DownloadManager.
     */
    @GET("/api/backup/snapshots/{snapshotId}/download")
    suspend fun downloadBackupSnapshot(
        @Path("snapshotId") snapshotId: String,
        @Query("target_id") targetId: String?
    ): Response<ResponseBody>
}

/**
 * A custom object assigned to the indicators_zone.
 * Used by the Health Indicators zone to display human-readable names and units.
 */
data class IndicatorObject(
    val id: String,
    val name: String,
    val value_type: String? = null, // "integer", "decimal", "boolean", "string"
    val units: String? = null,
    val metric_units: String? = null,
    val range_min: Double? = null,
    val range_max: Double? = null,
    val zone_config: Map<String, Any?>? = null,
    val conditional_display: Map<String, String>? = null,
    val type: String? = null,
    val sub_type: String? = null,
    val zone_sort_order: Int? = null
)

/**
 * Response from GET /api/docs — the documentation index.
 */
data class DocsIndexResponse(
    val index: String,
    val files: List<String>,
    val error: String? = null
)

/**
 * Response from GET /api/docs/{slug} — a single documentation topic.
 */
data class DocContentResponse(
    val filename: String,
    val content: String
)

/**
 * Response from GET /api/auth/login-message — instance name and welcome message.
 */
data class LoginMessageResponse(
    val instance_name: String?,
    val message: String?
)

/**
 * Response from POST /api/email/send/{chitId} — email send result.
 */
data class EmailSendResponse(
    val status: String? = null,
    val message: String? = null
)

/**
 * Response from POST /api/contacts/import — import result summary.
 */
data class ImportResultDto(
    val imported: Int = 0,
    val skipped: Int = 0,
    val errors: List<ImportErrorDto> = emptyList()
)

/**
 * Individual error entry from a contact import operation.
 */
data class ImportErrorDto(
    val entry: Int? = null,
    val reason: String? = null
)

/**
 * A switchable user from GET /api/auth/switchable-users.
 */
data class SwitchableUserDto(
    val id: String,
    val username: String,
    @com.google.gson.annotations.SerializedName("display_name") val displayName: String?,
    val email: String?,
    @com.google.gson.annotations.SerializedName("profile_image_url") val profileImageUrl: String?
)

// ─── Settings-parity response DTOs ──────────────────────────────────────────

/**
 * Response from POST /api/email/test-connection.
 */
data class EmailTestConnectionResponse(
    val imap: EmailTestResult? = null,
    val smtp: EmailTestResult? = null,
    val success: Boolean? = null,
    val message: String? = null
)

data class EmailTestResult(
    val success: Boolean = false,
    val message: String? = null
)

/**
 * Response from POST /api/email/backfill-estimate.
 */
data class EmailBackfillEstimateResponse(
    @com.google.gson.annotations.SerializedName("message_count") val messageCount: Int? = null,
    @com.google.gson.annotations.SerializedName("estimated_mb") val estimatedMb: Double? = null,
    val error: String? = null,
    val detail: String? = null
)

/**
 * Response from POST /api/email/sync.
 */
data class EmailSyncResponse(
    @com.google.gson.annotations.SerializedName("new_count") val newCount: Int? = null,
    @com.google.gson.annotations.SerializedName("deleted_count") val deletedCount: Int? = null,
    val error: String? = null,
    val detail: String? = null
)

/**
 * Response from GET /api/network-access/ntfy/status.
 */
data class NtfyStatusResponse(
    val status: String? = null,
    val message: String? = null,
    @com.google.gson.annotations.SerializedName("server_url") val serverUrl: String? = null,
    val topic: String? = null
)

/**
 * Response from POST /api/network-access/ntfy/test.
 */
data class NtfyTestResponse(
    val success: Boolean = false,
    val message: String? = null,
    val topic: String? = null
)

/**
 * Response from POST /api/network-access/ntfy/enable or /disable.
 */
data class NtfyToggleResponse(
    val success: Boolean = false,
    val message: String? = null,
    val status: String? = null
)

/**
 * Response from GET /api/network-access/tailscale/status.
 */
data class TailscaleStatusResponse(
    val status: String? = null,
    val message: String? = null,
    val ip: String? = null,
    val hostname: String? = null
)

/**
 * Response from POST /api/network-access/tailscale/up.
 */
data class TailscaleConnectResponse(
    val success: Boolean = false,
    val message: String? = null,
    val ip: String? = null,
    val hostname: String? = null
)

/**
 * Response from POST /api/network-access/tailscale/down.
 */
data class TailscaleDisconnectResponse(
    val success: Boolean = false,
    val message: String? = null
)

/**
 * Request body for POST /api/ha/config.
 */
data class HaConfigRequest(
    @com.google.gson.annotations.SerializedName("ha_base_url") val haBaseUrl: String? = null,
    @com.google.gson.annotations.SerializedName("ha_access_token") val haAccessToken: String? = null,
    @com.google.gson.annotations.SerializedName("ha_poll_interval") val haPollInterval: Int? = null
)

/**
 * Response from POST /api/ha/config.
 */
data class HaConfigSaveResponse(
    val success: Boolean = false,
    val message: String? = null
)

/**
 * Response from GET /api/ha/config.
 */
data class HaConfigResponse(
    @com.google.gson.annotations.SerializedName("ha_base_url") val haBaseUrl: String? = null,
    @com.google.gson.annotations.SerializedName("ha_access_token_masked") val haAccessTokenMasked: String? = null,
    @com.google.gson.annotations.SerializedName("ha_webhook_secret") val haWebhookSecret: String? = null,
    @com.google.gson.annotations.SerializedName("ha_poll_interval") val haPollInterval: Int? = null,
    @com.google.gson.annotations.SerializedName("configured_by") val configuredBy: String? = null,
    @com.google.gson.annotations.SerializedName("modified_datetime") val modifiedDatetime: String? = null
)

/**
 * Response from POST /api/ha/config/test.
 */
data class HaTestResponse(
    val success: Boolean = false,
    val message: String? = null
)

/**
 * Response from POST /api/ha/config/regenerate-webhook.
 */
data class HaWebhookRegenerateResponse(
    val success: Boolean = false,
    @com.google.gson.annotations.SerializedName("webhook_secret") val webhookSecret: String? = null,
    val message: String? = null
)

/**
 * Response from GET /api/disk-usage.
 */
data class DiskUsageResponse(
    val total: Long? = null,
    val used: Long? = null,
    val free: Long? = null,
    val percent: Double? = null,
    @com.google.gson.annotations.SerializedName("cwoc_data_bytes") val cwocDataBytes: Long? = null,
    @com.google.gson.annotations.SerializedName("cwoc_data_percent") val cwocDataPercent: Double? = null
)

/**
 * Response from GET /api/version.
 */
data class VersionResponse(
    val version: String? = null,
    @com.google.gson.annotations.SerializedName("installed_datetime") val installedDatetime: String? = null
)

/**
 * Response from GET /api/update/log.
 */
data class UpdateLogResponse(
    val log: String? = null,
    val error: String? = null
)

/**
 * Response from POST /api/restart.
 */
data class RestartResponse(
    val success: Boolean = false,
    val message: String? = null
)

/**
 * Response from GET /api/release-notes.
 */
data class ReleaseNotesResponse(
    val notes: List<ReleaseNoteDay> = emptyList()
)

data class ReleaseNoteDay(
    val date: String,
    val content: String
)

/**
 * Response from POST /api/import/chits, /api/import/userdata, or /api/import/all.
 */
data class ImportDataResponse(
    val success: Boolean = false,
    val message: String? = null,
    val imported: Int? = null,
    val skipped: Int? = null,
    val errors: List<String>? = null
)

/**
 * Response from POST /api/import/ics.
 */
data class IcsImportResponse(
    val imported: Int = 0,
    val skipped: Int = 0,
    val errors: List<String> = emptyList()
)

/**
 * Response wrapper from GET /api/bundles.
 * Server returns { "bundles_multi_placement": bool, "bundles": [...] }
 */
data class BundlesResponse(
    @com.google.gson.annotations.SerializedName("bundles_multi_placement") val bundlesMultiPlacement: Boolean = false,
    val bundles: List<BundleDto> = emptyList()
)

/**
 * A bundle from GET /api/bundles.
 */
data class BundleDto(
    val id: String,
    val name: String? = null,
    @com.google.gson.annotations.SerializedName("owner_id") val ownerId: String? = null,
    @com.google.gson.annotations.SerializedName("display_order") val displayOrder: Int? = null,
    val removable: Boolean? = null,
    @com.google.gson.annotations.SerializedName("is_catch_all") val isCatchAll: Boolean? = null,
    @com.google.gson.annotations.SerializedName("omni_view") val omniView: Int? = null,
    val tag: String? = null,
    val icon: String? = null,
    val color: String? = null,
    @com.google.gson.annotations.SerializedName("unread_count") val unreadCount: Int? = null,
    @com.google.gson.annotations.SerializedName("total_count") val totalCount: Int? = null
)

/**
 * Response from POST /api/bundles/{id}/disable or /enable.
 */
data class BundleToggleResponse(
    val success: Boolean = false,
    val message: String? = null
)

/**
 * Response from POST /api/settings/reset-sort-orders.
 */
data class ResetSortOrdersResponse(
    val success: Boolean = false,
    val message: String? = null
)

/**
 * Response from GET /api/auth/me — the authenticated user's profile.
 */
data class UserProfileResponse(
    @com.google.gson.annotations.SerializedName("user_id") val userId: String,
    val username: String,
    @com.google.gson.annotations.SerializedName("display_name") val displayName: String?,
    val email: String?,
    @com.google.gson.annotations.SerializedName("is_admin") val isAdmin: Boolean = false,
    @com.google.gson.annotations.SerializedName("profile_image_url") val profileImageUrl: String?
)

/**
 * A notification from GET /api/notifications.
 */
data class NotificationDto(
    val id: String,
    @com.google.gson.annotations.SerializedName("user_id") val userId: String? = null,
    @com.google.gson.annotations.SerializedName("chit_id") val chitId: String? = null,
    @com.google.gson.annotations.SerializedName("chit_title") val chitTitle: String? = null,
    @com.google.gson.annotations.SerializedName("owner_display_name") val ownerDisplayName: String? = null,
    @com.google.gson.annotations.SerializedName("notification_type") val notificationType: String? = null,
    val status: String? = null,
    @com.google.gson.annotations.SerializedName("created_datetime") val createdDatetime: String? = null,
    @com.google.gson.annotations.SerializedName("delivery_target") val deliveryTarget: String? = null,
    @com.google.gson.annotations.SerializedName("snoozed_until") val snoozedUntil: String? = null,
    @com.google.gson.annotations.SerializedName("due_datetime") val dueDatetime: String? = null,
    @com.google.gson.annotations.SerializedName("start_datetime") val startDatetime: String? = null
)
