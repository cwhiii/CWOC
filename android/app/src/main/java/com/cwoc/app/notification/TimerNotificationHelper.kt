package com.cwoc.app.notification

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.cwoc.app.MainActivity
import com.cwoc.app.R
import com.cwoc.app.sound.SoundCategory
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "CWOC_TIMER_NOTIF"

/**
 * Fires an immediate local notification when a standalone timer completes.
 *
 * Unlike NotificationScheduler (which schedules future alarms via AlarmManager),
 * this helper posts a notification directly and immediately — used by the
 * AlertsViewModel when a TimerRuntime's countdown reaches zero.
 *
 * Uses the existing CHANNEL_ID_TIMERS channel (high importance, sound + vibration).
 *
 * Requirements: 7.3
 */
@Singleton
class TimerNotificationHelper @Inject constructor(
    @ApplicationContext private val context: Context
) {

    /**
     * Posts an immediate notification indicating a timer has completed.
     *
     * @param alertId The standalone alert ID (used for unique notification ID)
     * @param timerName The timer's display name (shown in notification content)
     * @param soundId The timer's own `sound` from its data (null/blank = the timer default)
     */
    fun fireTimerCompleteNotification(alertId: String, timerName: String?, soundId: String? = null) {
        val displayName = if (timerName.isNullOrBlank()) "Timer" else timerName

        // Create PendingIntent to open the app on tap (navigates to alerts view)
        val tapIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("navigate_to", "alerts")
        }

        val notificationId = "timer_done:$alertId".hashCode() and Int.MAX_VALUE

        val tapPendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val soundKey = notificationId.toString()
        // Tapping the notification opens the Alerts tab and silences the timer sound
        tapIntent.putExtra("stop_sound_key", soundKey)
        val tapPendingIntentWithStop = PendingIntent.getActivity(
            context,
            notificationId,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        // Dismiss button and swipe-away both silence the (looping) timer sound
        val stopIntent = Intent(context, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_STOP_SOUND
            putExtra(AlarmReceiver.EXTRA_SOUND_KEY, soundKey)
            putExtra(AlarmReceiver.EXTRA_NOTIFICATION_ID, notificationId)
        }
        val dismissPendingIntent = PendingIntent.getBroadcast(
            context, notificationId + 2000, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val deletePendingIntent = PendingIntent.getBroadcast(
            context, notificationId + 3000,
            Intent(context, AlarmReceiver::class.java).apply {
                action = AlarmReceiver.ACTION_STOP_SOUND
                putExtra(AlarmReceiver.EXTRA_SOUND_KEY, soundKey)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, NotificationChannelManager.CHANNEL_ID_TIMERS)
            .setSmallIcon(R.drawable.ic_stat_cwoc)
            .setLargeIcon(BitmapFactory.decodeResource(context.resources, R.drawable.cwoc_logo))
            .setContentTitle("Timer Complete")
            .setContentText("$displayName has finished")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(tapPendingIntentWithStop)
            .setDeleteIntent(deletePendingIntent)
            .addAction(0, "Dismiss", dismissPendingIntent)
            // Vibration only: the sound is played by the sound library (timer category)
            .setDefaults(NotificationCompat.DEFAULT_VIBRATE)
            .build()

        // Check POST_NOTIFICATIONS permission (API 33+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                Log.w(TAG, "POST_NOTIFICATIONS permission not granted — timer notification skipped (sound still rings)")
                AlarmSoundPlayer.start(context, SoundCategory.TIMER, soundId, soundKey, displayName)
                return
            }
        }
        NotificationManagerCompat.from(context).notify(notificationId, notification)
        // Timer sounds loop until dismissed (Dismiss, swipe, tap) or the 5-minute auto-stop
        AlarmSoundPlayer.start(context, SoundCategory.TIMER, soundId, soundKey, displayName)
    }
}
