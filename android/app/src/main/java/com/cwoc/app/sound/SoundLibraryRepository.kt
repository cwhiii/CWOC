package com.cwoc.app.sound

import android.content.Context
import android.media.RingtoneManager
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.cwoc.app.data.remote.CwocApiService
import com.cwoc.app.data.remote.dto.RenameSoundRequestDto
import com.cwoc.app.data.remote.dto.RingtoneRequestDto
import com.cwoc.app.data.remote.dto.SoundDto
import com.cwoc.app.data.remote.dto.SoundsResponseDto
import com.google.gson.Gson
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "CWOC_SOUNDS"

/**
 * The app's copy of the CWOC sound library (documents/specs/sound-library.md).
 *
 * - The library JSON is cached in filesDir/sounds/library.json and every built-in
 *   and uploaded sound file is downloaded next to it, so alarms ring offline.
 *   Nothing here touches Room.
 * - [resolve] applies the contract's resolution order and returns the playable
 *   fallback chain; [SoundPlayer] plays it.
 * - [refresh] runs at app start, on WebSocket reconnect, and on the
 *   "sounds_changed" / "settings_changed" messages.
 *
 * Depends only on the API service and [SoundLogger] (no SyncEngine/SyncOrchestrator),
 * so SyncOrchestrator can depend on it without a cycle.
 */
@Singleton
class SoundLibraryRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val apiService: CwocApiService,
    private val gson: Gson,
    private val logger: SoundLogger
) {
    private val soundsDir = File(context.filesDir, "sounds")
    private val cacheFile = File(soundsDir, "library.json")
    private val refreshMutex = Mutex()
    private val loadLock = Any()

    @Volatile
    private var cacheLoaded = false

    private val _sounds = MutableStateFlow(BUILTIN_FALLBACK)
    /** Every library sound, built-ins first. */
    val sounds: StateFlow<List<SoundDto>> = _sounds.asStateFlow()

    private val _settings = MutableStateFlow(SoundSettings())
    /** Normalized category defaults, volume and ramp-up. */
    val settings: StateFlow<SoundSettings> = _settings.asStateFlow()

    private val _maxBytes = MutableStateFlow(DEFAULT_MAX_BYTES)
    /** Upload size limit reported by the server. */
    val maxBytes: StateFlow<Long> = _maxBytes.asStateFlow()

    private val _allowedExtensions = MutableStateFlow(DEFAULT_EXTENSIONS)
    val allowedExtensions: StateFlow<List<String>> = _allowedExtensions.asStateFlow()

    // ─── Loading / refreshing ───────────────────────────────────────────────

    /** Load the cached library (cheap, synchronous; safe from receivers). Idempotent. */
    fun ensureCacheLoaded() {
        if (cacheLoaded) return
        synchronized(loadLock) {
            if (cacheLoaded) return
            try {
                if (cacheFile.exists()) {
                    val parsed = gson.fromJson(cacheFile.readText(), SoundsResponseDto::class.java)
                    if (parsed != null) applyResponse(parsed)
                    Log.d(TAG, "Loaded cached library: ${_sounds.value.size} sounds")
                }
            } catch (e: Exception) {
                logger.e(TAG, "Failed to read cached library ${cacheFile.absolutePath}", e)
            }
            cacheLoaded = true
        }
    }

    /**
     * Fetch /api/sounds, cache it, and download any missing/changed sound files.
     * @return true if the server answered and the cache was updated.
     */
    suspend fun refresh(reason: String): Boolean = refreshMutex.withLock {
        ensureCacheLoaded()
        withContext(Dispatchers.IO) {
            try {
                val response = apiService.getSounds()
                if (!response.isSuccessful) {
                    val errBody = try { response.errorBody()?.string() } catch (_: Exception) { null }
                    logger.e(TAG, "refresh($reason): GET /api/sounds failed HTTP ${response.code()} body=$errBody")
                    return@withContext false
                }
                val body = response.body()
                if (body == null) {
                    logger.e(TAG, "refresh($reason): GET /api/sounds returned an empty body")
                    return@withContext false
                }
                applyResponse(body)
                writeCache(body)
                val stats = syncFiles(body.sounds)
                logger.i(
                    TAG,
                    "refresh($reason): ${body.sounds.size} sounds, downloaded=${stats.downloaded}, " +
                        "failed=${stats.failed}, removed=${stats.removed}"
                )
                true
            } catch (e: Exception) {
                logger.e(TAG, "refresh($reason) failed", e)
                false
            }
        }
    }

    private fun applyResponse(body: SoundsResponseDto) {
        // Built-ins are always first and always present, even if an older server omits them
        val fromServer = body.sounds
        val withBuiltins = if (fromServer.none { it.kind == "builtin" }) BUILTIN_FALLBACK + fromServer else fromServer
        _sounds.value = withBuiltins
        _settings.value = SoundSettings.fromDto(body.settings)
        body.maxBytes?.let { if (it > 0) _maxBytes.value = it }
        body.allowedExtensions?.let { if (it.isNotEmpty()) _allowedExtensions.value = it }
    }

    private fun writeCache(body: SoundsResponseDto) {
        try {
            soundsDir.mkdirs()
            val tmp = File(soundsDir, "library.json.part")
            tmp.writeText(gson.toJson(body))
            if (!tmp.renameTo(cacheFile)) {
                cacheFile.writeText(tmp.readText())
                tmp.delete()
            }
        } catch (e: Exception) {
            logger.e(TAG, "Failed to write library cache ${cacheFile.absolutePath}", e)
        }
    }

    private data class SyncStats(val downloaded: Int, val failed: Int, val removed: Int)

    /** Download missing/changed files and delete files for sounds that no longer exist. */
    private suspend fun syncFiles(list: List<SoundDto>): SyncStats {
        soundsDir.mkdirs()
        var downloaded = 0
        var failed = 0
        val keep = mutableSetOf(cacheFile.name)
        for (sound in list) {
            if (sound.kind == "ringtone") continue
            val url = sound.url ?: continue
            val target = fileForId(sound.id)
            keep.add(target.name)
            val missing = !target.exists() || target.length() == 0L
            val changed = sound.kind == "upload" && sound.sizeBytes != null && target.exists() &&
                target.length() != sound.sizeBytes
            if (!missing && !changed) continue
            if (downloadTo(sound.id, url, target)) downloaded++ else failed++
        }
        var removed = 0
        soundsDir.listFiles()?.forEach { f ->
            if (f.name !in keep) {
                if (f.delete()) removed++ else logger.w(TAG, "Could not delete stale sound file ${f.absolutePath}")
            }
        }
        return SyncStats(downloaded, failed, removed)
    }

    private suspend fun downloadTo(id: String, url: String, target: File): Boolean {
        val tmp = File(target.parentFile, target.name + ".part")
        return try {
            val response = apiService.downloadSound(url)
            if (!response.isSuccessful) {
                val errBody = try { response.errorBody()?.string() } catch (_: Exception) { null }
                logger.e(TAG, "Download failed for sound $id url=$url HTTP ${response.code()} body=$errBody")
                return false
            }
            val body = response.body()
            if (body == null) {
                logger.e(TAG, "Download for sound $id url=$url returned an empty body")
                return false
            }
            body.byteStream().use { input -> tmp.outputStream().use { out -> input.copyTo(out) } }
            if (tmp.length() == 0L) {
                logger.e(TAG, "Download for sound $id url=$url produced an empty file")
                tmp.delete()
                return false
            }
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                logger.e(TAG, "Could not move downloaded sound $id into place: ${target.absolutePath}")
                tmp.delete()
                return false
            }
            Log.d(TAG, "Downloaded sound $id (${target.length()} bytes) from $url")
            true
        } catch (e: Exception) {
            logger.e(TAG, "Download failed for sound $id url=$url", e)
            tmp.delete()
            false
        }
    }

    // ─── Lookup and resolution ──────────────────────────────────────────────

    private fun fileForId(id: String): File =
        File(soundsDir, id.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".audio")

    /** The downloaded file for a builtin/upload sound, or null if it isn't on the phone. */
    fun fileFor(id: String): File? =
        fileForId(id).takeIf { it.exists() && it.length() > 0L }

    fun findSound(id: String?): SoundDto? {
        if (id.isNullOrBlank()) return null
        ensureCacheLoaded()
        return _sounds.value.firstOrNull { it.id == id }
    }

    /** Display name of a library sound, or null if it isn't in the library. */
    fun nameFor(id: String?): String? = findSound(id)?.name

    /** Name of the sound currently set as the default for [category] (for "Default (<name>)"). */
    fun defaultNameFor(category: String): String {
        ensureCacheLoaded()
        val id = _settings.value.forCategory(category).sound
        return nameFor(id) ?: nameFor(SoundCategory.builtinFor(category)) ?: "Default"
    }

    private fun sourceFor(sound: SoundDto): PlaySource? = when (sound.kind) {
        "ringtone" -> sound.uri?.takeIf { it.isNotBlank() }?.let { PlaySource("ringtone '${sound.name}'", uri = Uri.parse(it)) }
        else -> fileFor(sound.id)?.let { PlaySource("${sound.kind} '${sound.name}'", file = it) }
    }

    /**
     * Resolve what to play for [category] following the contract:
     *  1. [itemSoundId] if set and in the library (ringtones are playable on the app),
     *  2. else the category default,
     *  3. else the category built-in.
     * Volume and ramp always come from the category. The returned chain continues with
     * the category built-in and finally the phone's default tone, so playback still
     * works if a file is missing.
     */
    fun resolve(category: String, itemSoundId: String?): ResolvedSound {
        ensureCacheLoaded()
        val categorySettings = _settings.value.forCategory(category)
        val builtinId = SoundCategory.builtinFor(category)
        val chosen = listOf(
            itemSoundId?.takeIf { it.isNotBlank() && it != "default" },
            categorySettings.sound,
            builtinId
        ).firstNotNullOfOrNull { id -> findSound(id) }
        val chain = mutableListOf<PlaySource>()
        chosen?.let { sourceFor(it) }?.let { chain.add(it) }
        if (chosen?.id != builtinId) findSound(builtinId)?.let { sourceFor(it) }?.let { chain.add(it) }
        chain.add(
            PlaySource(
                "phone default tone",
                uri = RingtoneManager.getDefaultUri(
                    if (SoundCategory.isLooping(category)) RingtoneManager.TYPE_ALARM else RingtoneManager.TYPE_NOTIFICATION
                )
            )
        )
        return ResolvedSound(
            soundId = chosen?.id ?: builtinId,
            name = chosen?.name ?: builtinId,
            volume = categorySettings.volume,
            rampSeconds = if (SoundCategory.isLooping(category)) categorySettings.rampSeconds else 0,
            sources = chain
        )
    }

    // ─── Changes made from the app ──────────────────────────────────────────

    /** Upload an audio file picked with the system file picker into the library. */
    suspend fun uploadSound(uri: Uri, name: String): Result<SoundDto> = withContext(Dispatchers.IO) {
        try {
            val info = describeUri(uri)
            val maxBytes = _maxBytes.value
            if (info.size != null && info.size > maxBytes) {
                return@withContext Result.failure(
                    Exception("That sound is too large (${formatBytes(info.size)}). The maximum is ${formatBytes(maxBytes)}.")
                )
            }
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return@withContext Result.failure(Exception("Could not read the selected file."))
            if (bytes.isEmpty()) return@withContext Result.failure(Exception("The selected file is empty."))
            if (bytes.size > maxBytes) {
                return@withContext Result.failure(
                    Exception("That sound is too large (${formatBytes(bytes.size.toLong())}). The maximum is ${formatBytes(maxBytes)}.")
                )
            }
            val fileName = uploadFileName(info.displayName, info.mime)
                ?: return@withContext Result.failure(
                    Exception("Unsupported sound type. Allowed: ${_allowedExtensions.value.joinToString(", ")}")
                )
            val mediaType = (info.mime?.takeIf { it.startsWith("audio/") } ?: "audio/mpeg").toMediaType()
            val filePart = MultipartBody.Part.createFormData("file", fileName, bytes.toRequestBody(mediaType))
            val namePart = MultipartBody.Part.createFormData("name", name.trim().ifBlank { fileName.substringBeforeLast('.') })
            val response = apiService.uploadSound(filePart, namePart)
            if (!response.isSuccessful) {
                val errBody = try { response.errorBody()?.string() } catch (_: Exception) { null }
                logger.e(TAG, "uploadSound '$name' ($fileName, ${bytes.size} bytes) failed HTTP ${response.code()} body=$errBody")
                return@withContext Result.failure(Exception(serverMessage(errBody) ?: "Upload failed (HTTP ${response.code()})"))
            }
            val created = response.body()
                ?: return@withContext Result.failure(Exception("Upload failed: empty server response"))
            logger.i(TAG, "Uploaded sound ${created.id} '${created.name}' (${bytes.size} bytes)")
            refresh("after upload")
            Result.success(created)
        } catch (e: Exception) {
            logger.e(TAG, "uploadSound '$name' uri=$uri failed", e)
            Result.failure(e)
        }
    }

    /** Register a phone ringtone (content:// uri from the system ringtone picker). */
    suspend fun addRingtone(name: String, uri: String): Result<SoundDto> = withContext(Dispatchers.IO) {
        try {
            val response = apiService.addRingtone(RingtoneRequestDto(name = name.trim().ifBlank { "Phone ringtone" }, uri = uri))
            if (!response.isSuccessful) {
                val errBody = try { response.errorBody()?.string() } catch (_: Exception) { null }
                logger.e(TAG, "addRingtone '$name' uri=$uri failed HTTP ${response.code()} body=$errBody")
                return@withContext Result.failure(Exception(serverMessage(errBody) ?: "Could not add ringtone (HTTP ${response.code()})"))
            }
            val created = response.body()
                ?: return@withContext Result.failure(Exception("Could not add ringtone: empty server response"))
            logger.i(TAG, "Added ringtone ${created.id} '${created.name}' uri=$uri")
            refresh("after ringtone add")
            Result.success(created)
        } catch (e: Exception) {
            logger.e(TAG, "addRingtone '$name' uri=$uri failed", e)
            Result.failure(e)
        }
    }

    suspend fun renameSound(id: String, name: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val response = apiService.renameSound(id, RenameSoundRequestDto(name.trim()))
            if (!response.isSuccessful) {
                val errBody = try { response.errorBody()?.string() } catch (_: Exception) { null }
                logger.e(TAG, "renameSound $id -> '$name' failed HTTP ${response.code()} body=$errBody")
                return@withContext Result.failure(Exception(serverMessage(errBody) ?: "Rename failed (HTTP ${response.code()})"))
            }
            refresh("after rename")
            Result.success(Unit)
        } catch (e: Exception) {
            logger.e(TAG, "renameSound $id -> '$name' failed", e)
            Result.failure(e)
        }
    }

    suspend fun deleteSound(id: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val response = apiService.deleteSound(id)
            if (!response.isSuccessful) {
                val errBody = try { response.errorBody()?.string() } catch (_: Exception) { null }
                logger.e(TAG, "deleteSound $id failed HTTP ${response.code()} body=$errBody")
                return@withContext Result.failure(Exception(serverMessage(errBody) ?: "Delete failed (HTTP ${response.code()})"))
            }
            refresh("after delete")
            Result.success(Unit)
        } catch (e: Exception) {
            logger.e(TAG, "deleteSound $id failed", e)
            Result.failure(e)
        }
    }

    /** Save the full sound_settings object (POST /api/settings partial update). */
    suspend fun saveSettings(newSettings: SoundSettings): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val response = apiService.saveSettings(mapOf("sound_settings" to newSettings.toPayload()))
            if (!response.isSuccessful) {
                val errBody = try { response.errorBody()?.string() } catch (_: Exception) { null }
                logger.e(TAG, "saveSettings(sound_settings) failed HTTP ${response.code()} body=$errBody")
                return@withContext Result.failure(Exception(serverMessage(errBody) ?: "Save failed (HTTP ${response.code()})"))
            }
            _settings.value = newSettings
            logger.i(TAG, "Saved sound_settings: ${gson.toJson(newSettings.toPayload())}")
            refresh("after settings save")
            Result.success(Unit)
        } catch (e: Exception) {
            logger.e(TAG, "saveSettings(sound_settings) failed", e)
            Result.failure(e)
        }
    }

    /** A suggested library name for a picked file: its file name without the extension. */
    fun suggestNameFor(uri: Uri): String {
        val name = describeUri(uri).displayName?.takeIf { it.isNotBlank() } ?: return "Sound"
        return name.substringBeforeLast('.', name).ifBlank { "Sound" }
    }

    // ─── Helpers ────────────────────────────────────────────────────────────

    private data class UriInfo(val displayName: String?, val size: Long?, val mime: String?)

    private fun describeUri(uri: Uri): UriInfo {
        var name: String? = null
        var size: Long? = null
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0 && !c.isNull(nameIdx)) name = c.getString(nameIdx)
                    if (sizeIdx >= 0 && !c.isNull(sizeIdx)) size = c.getLong(sizeIdx)
                }
            }
        } catch (e: Exception) {
            logger.w(TAG, "Could not query display name/size for $uri", e)
        }
        return UriInfo(name, size, context.contentResolver.getType(uri))
    }

    /** A file name with an extension the server accepts, or null if none can be derived. */
    private fun uploadFileName(displayName: String?, mime: String?): String? {
        val allowed = _allowedExtensions.value
        val base = displayName?.takeIf { it.isNotBlank() } ?: "sound"
        val ext = "." + base.substringAfterLast('.', "").lowercase()
        if (ext in allowed) return base
        val fromMime = when (mime?.lowercase()) {
            "audio/mpeg", "audio/mp3" -> ".mp3"
            "audio/ogg", "application/ogg" -> ".ogg"
            "audio/wav", "audio/x-wav", "audio/wave", "audio/vnd.wave" -> ".wav"
            "audio/mp4", "audio/m4a", "audio/x-m4a" -> ".m4a"
            "audio/aac", "audio/x-aac" -> ".aac"
            "audio/flac", "audio/x-flac" -> ".flac"
            "audio/opus" -> ".opus"
            else -> null
        } ?: return null
        if (fromMime !in allowed) return null
        return base.substringBeforeLast('.', base) + fromMime
    }

    /** The server's {"detail": "..."} error text, if the body has one. */
    private fun serverMessage(errBody: String?): String? {
        if (errBody.isNullOrBlank()) return null
        return try {
            val map = gson.fromJson(errBody, Map::class.java)
            (map["detail"] as? String)
        } catch (_: Exception) {
            null
        }
    }

    private fun formatBytes(bytes: Long): String =
        if (bytes >= 1_048_576) "%.1f MB".format(bytes / 1_048_576.0) else "${(bytes + 1023) / 1024} KB"

    companion object {
        private const val DEFAULT_MAX_BYTES = 3L * 1024 * 1024
        private val DEFAULT_EXTENSIONS = listOf(".aac", ".flac", ".m4a", ".mp3", ".oga", ".ogg", ".opus", ".wav")

        /** Shown before the first server answer so built-ins always exist. */
        private val BUILTIN_FALLBACK = listOf(
            SoundDto(id = SoundCategory.BUILTIN_ALARM, name = "Classic Alarm", kind = "builtin",
                mime = "audio/mpeg", url = "/static/sounds/alarm.mp3"),
            SoundDto(id = SoundCategory.BUILTIN_TIMER, name = "Classic Timer", kind = "builtin",
                mime = "audio/mpeg", url = "/static/sounds/timer.mp3"),
            SoundDto(id = SoundCategory.BUILTIN_NOTIFICATION, name = "Chime", kind = "builtin",
                mime = "audio/wav", url = "/static/sounds/notification.wav")
        )
    }
}
