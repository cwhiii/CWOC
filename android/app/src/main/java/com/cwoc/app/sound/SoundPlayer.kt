package com.cwoc.app.sound

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "CWOC_SOUND_PLAYER"

/**
 * The one sound player for alarms, timers, reminders, email and previews.
 *
 * - Volume comes from the category settings (or an override, for previews); alarm and
 *   timer sounds can ramp linearly from silent to that volume over `ramp_seconds`.
 * - Audio usage: ALARM for alarm/timer, NOTIFICATION for reminders and email.
 * - Plays cached files and ringtone content:// uris. If the chosen source fails it walks
 *   the chain from [SoundLibraryRepository.resolve]: category built-in, then the phone's
 *   default tone.
 * - Looping sounds (alarm, timer) keep playing until [stop] or [AUTO_STOP_MS] (5 min, like web).
 *   They must be hosted by [SoundPlaybackService] so they survive after a receiver returns;
 *   use [AlarmSoundPlayer] as the entry point from receivers.
 * - Only one sound plays at a time; a new play() replaces the current one.
 */
@Singleton
class SoundPlayer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val library: SoundLibraryRepository,
    private val logger: SoundLogger
) {
    companion object {
        /** Web auto-stops a ringing alarm after 5 minutes; the app matches that. */
        const val AUTO_STOP_MS = 5 * 60 * 1000L
        private const val RAMP_STEP_MS = 200L
    }

    private val handler = Handler(Looper.getMainLooper())
    private val lock = Any()

    private var player: MediaPlayer? = null
    private var currentKey: String? = null
    private var currentLoops = false
    private var onFinished: (() -> Unit)? = null
    private var rampRunnable: Runnable? = null
    private var autoStopRunnable: Runnable? = null

    private val _playingKey = MutableStateFlow<String?>(null)
    /** Key of the sound that is playing now (null when silent). Previews use "preview:<id>". */
    val playingKey: StateFlow<String?> = _playingKey.asStateFlow()

    fun isPlaying(): Boolean = synchronized(lock) { player != null }

    /**
     * Play a sound for [category].
     *
     * @param itemSoundId the alert's own choice (null/blank/"default" = category default)
     * @param loop repeat until [stop] (alarm/timer); false plays once
     * @param key identifies this playback for [stop] (e.g. the alarm's notification id)
     * @param volumePercent overrides the category volume (previews)
     * @param rampSeconds overrides the category ramp-up (previews)
     * @param onFinished called once when playback ends for any reason (completed, stopped,
     *   replaced, failed to start, or auto-stopped)
     * @return true if something started playing
     */
    fun play(
        category: String,
        itemSoundId: String?,
        loop: Boolean,
        key: String? = null,
        volumePercent: Int? = null,
        rampSeconds: Int? = null,
        onFinished: (() -> Unit)? = null
    ): Boolean {
        val resolved = library.resolve(category, itemSoundId)
        val volume = (volumePercent ?: resolved.volume).coerceIn(0, 100)
        val ramp = (rampSeconds ?: resolved.rampSeconds).coerceIn(0, SoundSettings.MAX_RAMP_SECONDS)
        synchronized(lock) {
            // A one-shot chime (reminder, email) must not cut off a ringing alarm or timer.
            // Previews are the user's explicit action, so they always play.
            if (!loop && player != null && currentLoops && key?.startsWith("preview:") != true) {
                logger.i(TAG, "Skipping $category sound: a looping alarm/timer sound is ringing (key=$currentKey)")
                onFinished?.invoke()
                return false
            }
            finishLocked("replaced by $category/$itemSoundId")
            for (source in resolved.sources) {
                var candidate: MediaPlayer? = null
                try {
                    candidate = MediaPlayer()
                    candidate.setAudioAttributes(audioAttributes(category))
                    if (source.file != null) {
                        candidate.setDataSource(source.file.absolutePath)
                    } else {
                        candidate.setDataSource(context, source.uri!!)
                    }
                    candidate.isLooping = loop
                    val thisPlayer = candidate
                    candidate.setOnCompletionListener { onPlayerCompleted(thisPlayer) }
                    candidate.setOnErrorListener { _, what, extra ->
                        logger.e(TAG, "MediaPlayer error during playback: what=$what extra=$extra source=${source.label}")
                        onPlayerCompleted(thisPlayer)
                        true
                    }
                    candidate.prepare()
                    val startVolume = if (ramp > 0) 0f else volume / 100f
                    candidate.setVolume(startVolume, startVolume)
                    candidate.start()

                    player = candidate
                    currentKey = key
                    currentLoops = loop
                    this.onFinished = onFinished
                    _playingKey.value = key
                    if (ramp > 0) startRamp(candidate, volume / 100f, ramp * 1000L)
                    if (loop) scheduleAutoStop(candidate)
                    logger.i(
                        TAG,
                        "Playing $category sound '${resolved.name}' (${resolved.soundId}) from ${source.label}: " +
                            "loop=$loop volume=$volume ramp=${ramp}s key=$key"
                    )
                    return true
                } catch (e: Exception) {
                    logger.e(TAG, "Could not play $category sound from ${source.label} (sound ${resolved.soundId}); trying the next fallback", e)
                    try { candidate?.release() } catch (_: Exception) {}
                }
            }
            logger.e(TAG, "No playable source for $category sound (item=$itemSoundId, resolved=${resolved.soundId}); staying silent")
        }
        onFinished?.invoke()
        return false
    }

    /**
     * Preview a library sound with the given volume/ramp. Toggling the same preview stops it.
     * Looping categories with a ramp loop (so the ramp is audible) until [stop].
     */
    fun preview(category: String, soundId: String?, volumePercent: Int? = null, rampSeconds: Int? = null) {
        val key = previewKey(soundId, category)
        if (_playingKey.value == key) {
            stop(key)
            return
        }
        val loop = SoundCategory.isLooping(category) && (rampSeconds ?: library.settings.value.forCategory(category).rampSeconds) > 0
        play(category, soundId, loop = loop, key = key, volumePercent = volumePercent, rampSeconds = rampSeconds)
    }

    /** Stop playback. With a [key], only stops if that key is the one playing. */
    fun stop(key: String? = null) {
        synchronized(lock) {
            if (player == null) return
            if (key != null && currentKey != null && currentKey != key) {
                logger.i(TAG, "stop(key=$key) ignored: playing key=$currentKey")
                return
            }
            finishLocked("stopped (key=$key)")
        }
    }

    // ─── Internals ──────────────────────────────────────────────────────────

    private fun onPlayerCompleted(finished: MediaPlayer) {
        synchronized(lock) {
            if (player !== finished) return
            finishLocked("completed")
        }
    }

    /** Release the current player and run its onFinished callback. Caller holds [lock]. */
    private fun finishLocked(reason: String) {
        val current = player
        val callback = onFinished
        rampRunnable?.let { handler.removeCallbacks(it) }
        autoStopRunnable?.let { handler.removeCallbacks(it) }
        rampRunnable = null
        autoStopRunnable = null
        player = null
        onFinished = null
        val hadKey = currentKey
        currentKey = null
        currentLoops = false
        _playingKey.value = null
        if (current != null) {
            try {
                if (current.isPlaying) current.stop()
            } catch (e: Exception) {
                logger.w(TAG, "stop() on MediaPlayer failed ($reason)", e)
            }
            try {
                current.release()
            } catch (e: Exception) {
                logger.w(TAG, "release() on MediaPlayer failed ($reason)", e)
            }
            android.util.Log.d(TAG, "Playback ended ($reason), key=$hadKey")
        }
        if (callback != null) {
            // Run callbacks on the main thread, outside the lock's critical path
            handler.post { try { callback() } catch (e: Exception) { logger.e(TAG, "onFinished callback failed", e) } }
        }
    }

    private fun startRamp(target: MediaPlayer, targetVolume: Float, durationMs: Long) {
        val startedAt = SystemClock.elapsedRealtime()
        val step = object : Runnable {
            override fun run() {
                synchronized(lock) {
                    if (player !== target) return
                    val fraction = ((SystemClock.elapsedRealtime() - startedAt).toFloat() / durationMs).coerceIn(0f, 1f)
                    val v = targetVolume * fraction
                    try {
                        target.setVolume(v, v)
                    } catch (e: Exception) {
                        logger.w(TAG, "setVolume during ramp failed", e)
                        return
                    }
                    if (fraction < 1f) handler.postDelayed(this, RAMP_STEP_MS)
                }
            }
        }
        rampRunnable = step
        handler.postDelayed(step, RAMP_STEP_MS)
    }

    private fun scheduleAutoStop(target: MediaPlayer) {
        val task = Runnable {
            synchronized(lock) {
                if (player === target) {
                    logger.i(TAG, "Auto-stopping looping sound after ${AUTO_STOP_MS / 60000} minutes")
                    finishLocked("auto-stop")
                }
            }
        }
        autoStopRunnable = task
        handler.postDelayed(task, AUTO_STOP_MS)
    }

    private fun audioAttributes(category: String): AudioAttributes =
        AudioAttributes.Builder()
            .setUsage(
                if (SoundCategory.isLooping(category)) AudioAttributes.USAGE_ALARM
                else AudioAttributes.USAGE_NOTIFICATION
            )
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
}

/** Key used for previews of [soundId] in [category]. */
fun previewKey(soundId: String?, category: String): String = "preview:$category:${soundId ?: "default"}"
