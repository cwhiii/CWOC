package com.cwoc.app.notification

import android.content.Context
import android.util.Log
import com.cwoc.app.sound.SoundCategory
import com.cwoc.app.sound.SoundEntryPoint
import com.cwoc.app.sound.SoundPlaybackService
import dagger.hilt.android.EntryPointAccessors

private const val TAG = "CWOC_ALARM_SOUND"

/**
 * Entry point for ringing and silencing alert sounds from receivers, view models and
 * the sync code. The single implementation is [com.cwoc.app.sound.SoundPlayer]; this
 * object only decides where it runs:
 *  - looping sounds (alarm, timer) run inside [SoundPlaybackService], a foreground
 *    service, so they keep playing after a BroadcastReceiver returns;
 *  - one-shot sounds (reminders, email) play directly.
 *
 * Usage:
 *   AlarmSoundPlayer.start(context, SoundCategory.ALARM, soundId, key = "chit:0", title = "Wake up")
 *   AlarmSoundPlayer.stop(context)            // silence whatever is ringing
 *   AlarmSoundPlayer.stop(context, "chit:0")  // only if that alert is the one ringing
 */
object AlarmSoundPlayer {

    /**
     * Ring a sound for [category]. Alarm/timer loop until [stop] (or the 5-minute auto-stop).
     *
     * @param itemSoundId the alert's own `sound` (null/blank = category default)
     * @param key identifies the alert so [stop] can target it (notification id string)
     * @param onFinished only used for one-shot sounds: called when playback ends
     */
    fun start(
        context: Context,
        category: String,
        itemSoundId: String?,
        key: String?,
        title: String? = null,
        onFinished: (() -> Unit)? = null
    ) {
        val app = context.applicationContext
        val entry = EntryPointAccessors.fromApplication(app, SoundEntryPoint::class.java)
        if (!SoundCategory.isLooping(category)) {
            entry.soundPlayer().play(category, itemSoundId, loop = false, key = key, onFinished = onFinished)
            return
        }
        try {
            SoundPlaybackService.start(app, category, itemSoundId, key, title)
        } catch (e: Exception) {
            // The system refused a background foreground-service start; play directly so the
            // alert is still audible while the process is alive.
            entry.soundLogger().e(TAG, "Could not start SoundPlaybackService for $category (key=$key); playing directly", e)
            entry.soundPlayer().play(category, itemSoundId, loop = true, key = key, onFinished = onFinished)
        }
    }

    /** Silence the ringing sound. With a [key], only if that alert is the one ringing. */
    fun stop(context: Context, key: String? = null) {
        try {
            val app = context.applicationContext
            val entry = EntryPointAccessors.fromApplication(app, SoundEntryPoint::class.java)
            entry.soundPlayer().stop(key)
            // The service stops itself when the player finishes; this covers a service that
            // is still starting up (player not created yet).
            if (key == null) SoundPlaybackService.stop(app)
        } catch (e: Exception) {
            Log.e(TAG, "stop(key=$key) failed: ${e.javaClass.simpleName}: ${e.message}", e)
        }
    }

    fun isPlaying(context: Context): Boolean = try {
        EntryPointAccessors.fromApplication(context.applicationContext, SoundEntryPoint::class.java)
            .soundPlayer().isPlaying()
    } catch (e: Exception) {
        Log.e(TAG, "isPlaying failed: ${e.message}", e)
        false
    }
}
