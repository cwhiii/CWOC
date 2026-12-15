package com.cwoc.app.sound

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.cwoc.app.R
import com.cwoc.app.data.remote.CwocApiService
import com.cwoc.app.notification.AlertStateSync
import com.cwoc.app.notification.NotificationChannelManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

private const val TAG = "CWOC_SOUND_SERVICE"

/**
 * Foreground service (type mediaPlayback) that hosts looping alarm/timer sounds so they
 * keep ringing after the BroadcastReceiver that started them returns.
 *
 * Start it with [start]; stop it with [stop] or its notification's Stop action. It stops
 * itself when the player finishes (stopped, replaced, or the 5-minute auto-stop).
 */
@AndroidEntryPoint
class SoundPlaybackService : Service() {

    @Inject lateinit var soundPlayer: SoundPlayer
    @Inject lateinit var logger: SoundLogger
    @Inject lateinit var apiService: CwocApiService

    // ── Fast alert-state poll (only while a sound is ringing) ──
    private val pollScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pollJob: Job? = null

    /** Incremented on every play request so a replaced sound's callback can't stop the new one. */
    private var generation = 0

    companion object {
        const val NOTIFICATION_ID = 9002
        const val ACTION_PLAY = "com.cwoc.app.SOUND_PLAY"
        const val ACTION_STOP = "com.cwoc.app.SOUND_STOP"
        const val EXTRA_CATEGORY = "category"
        const val EXTRA_SOUND_ID = "sound_id"
        const val EXTRA_KEY = "key"
        const val EXTRA_TITLE = "title"

        /** Start looping playback. Throws if the system refuses a background foreground-service start. */
        fun start(context: Context, category: String, soundId: String?, key: String?, title: String?) {
            val intent = Intent(context, SoundPlaybackService::class.java).apply {
                action = ACTION_PLAY
                putExtra(EXTRA_CATEGORY, category)
                putExtra(EXTRA_SOUND_ID, soundId)
                putExtra(EXTRA_KEY, key)
                putExtra(EXTRA_TITLE, title)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, SoundPlaybackService::class.java))
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            logger.i(TAG, "Stop action received")
            soundPlayer.stop()
            stopSelf()
            return START_NOT_STICKY
        }

        // Must call startForeground quickly after startForegroundService()
        val title = intent?.getStringExtra(EXTRA_TITLE)
        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, buildNotification(title),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } catch (e: Exception) {
            logger.e(TAG, "startForeground failed; playing without foreground status", e)
        }

        val category = intent?.getStringExtra(EXTRA_CATEGORY) ?: SoundCategory.ALARM
        val soundId = intent?.getStringExtra(EXTRA_SOUND_ID)
        val key = intent?.getStringExtra(EXTRA_KEY)
        val myGeneration = ++generation
        val started = soundPlayer.play(
            category = category,
            itemSoundId = soundId,
            loop = true,
            key = key,
            onFinished = {
                if (myGeneration == generation) {
                    stopForegroundAndSelf()
                }
            }
        )
        if (!started) {
            logger.e(TAG, "Looping $category sound did not start (soundId=$soundId key=$key); stopping service")
            stopForegroundAndSelf()
        } else {
            startAlertStatePoll()
        }
        return START_NOT_STICKY
    }

    /**
     * Once a second while a looping sound is ringing, ask the server whether the alarm was
     * dismissed/snoozed on another device (the WebSocket can lag or be down). Reconcile
     * silences the matching notification and sound, which ends the service. Costs nothing
     * when nothing is ringing because the loop ends with the sound.
     */
    private fun startAlertStatePoll() {
        pollJob?.cancel()
        pollJob = pollScope.launch {
            var tick = 0
            logger.i(TAG, "[AlertPoll] started (1s interval)")
            while (isActive && soundPlayer.isPlaying()) {
                tick++
                try {
                    AlertStateSync.reconcile(applicationContext, apiService)
                } catch (e: Exception) {
                    logger.e(TAG, "[AlertPoll] tick=$tick failed: ${e.javaClass.simpleName}: ${e.message}", e)
                }
                if (tick % 10 == 1) logger.i(TAG, "[AlertPoll] tick=$tick still ringing")
                delay(1000)
            }
            logger.i(TAG, "[AlertPoll] ended after $tick tick(s)")
        }
    }

    private fun stopForegroundAndSelf() {
        try {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        } catch (e: Exception) {
            android.util.Log.w(TAG, "stopForeground failed: ${e.message}")
        }
        stopSelf()
    }

    override fun onDestroy() {
        // Safety: never leave a sound playing without its service
        pollJob?.cancel()
        pollScope.cancel()
        soundPlayer.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(title: String?): Notification {
        val stopIntent = Intent(this, SoundPlaybackService::class.java).apply { action = ACTION_STOP }
        val stopPending = PendingIntent.getService(
            this, 0, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, NotificationChannelManager.CHANNEL_ID_SOUND_PLAYBACK)
            .setSmallIcon(R.drawable.ic_stat_cwoc)
            .setContentTitle("CWOC is ringing")
            .setContentText(title?.takeIf { it.isNotBlank() } ?: "Tap Stop to silence")
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .addAction(0, "Stop", stopPending)
            .build()
    }
}
