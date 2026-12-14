package com.cwoc.app.notification

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Creates and registers CWOC notification channels at app startup.
 * Safe to call multiple times — Android ignores duplicate channel creation.
 */
@Singleton
class NotificationChannelManager @Inject constructor(
    @ApplicationContext private val context: Context
) {

    companion object {
        // Sound library: the app plays the chosen sound itself (SoundPlayer), so these channels
        // are silent (vibration only). A channel's sound can't be changed after creation, hence
        // the "_v2" ids; the old channels (which played the phone's tone) are deleted.
        const val CHANNEL_ID_ALARMS = "cwoc_alarms_v2"
        const val CHANNEL_ID_REMINDERS = "cwoc_reminders_v2"
        const val CHANNEL_ID_TIMERS = "cwoc_timers_v2"
        const val CHANNEL_ID_SYNC_SERVICE = "cwoc_sync_service"
        const val CHANNEL_ID_EMAIL = "cwoc_email_v2"
        /** Low-importance channel for the "ringing — Stop" foreground-service notification. */
        const val CHANNEL_ID_SOUND_PLAYBACK = "cwoc_sound_playback"
        private val LEGACY_CHANNEL_IDS = listOf("cwoc_alarms", "cwoc_reminders", "cwoc_timers", "cwoc_email")
    }

    /**
     * Creates the three CWOC notification channels.
     * Idempotent — calling this multiple times has no effect after the first creation.
     * Android's NotificationManager.createNotificationChannel() is a no-op if the channel
     * already exists (it will not modify user-changed settings).
     */
    fun createChannels() {
        val notificationManager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        // Remove the old channels that played the phone's tone
        LEGACY_CHANNEL_IDS.forEach { legacyId ->
            try {
                if (notificationManager.getNotificationChannel(legacyId) != null) {
                    notificationManager.deleteNotificationChannel(legacyId)
                }
            } catch (e: Exception) {
                android.util.Log.e("CWOC_CHANNELS", "Failed to delete legacy channel $legacyId: ${e.message}", e)
            }
        }

        // Alarms channel — high importance, sound + vibration
        val alarmsChannel = NotificationChannel(
            CHANNEL_ID_ALARMS,
            "Alarms",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "High-priority alarm notifications (the sound is played by CWOC, see Settings → Sounds)"
            enableVibration(true)
            setSound(null, null)
        }

        // Reminders channel — default importance, default notification sound
        val remindersChannel = NotificationChannel(
            CHANNEL_ID_REMINDERS,
            "Reminders",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Reminder notifications (the sound is played by CWOC, see Settings → Sounds)"
            enableVibration(true)
            setSound(null, null)
        }

        // Timers channel — high importance, sound + vibration
        val timersChannel = NotificationChannel(
            CHANNEL_ID_TIMERS,
            "Timers",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Timer notifications (the sound is played by CWOC, see Settings → Sounds)"
            enableVibration(true)
            setSound(null, null)
        }

        // Sync Service channel — silent, minimal visual presence
        val syncServiceChannel = NotificationChannel(
            CHANNEL_ID_SYNC_SERVICE,
            "Sync Service",
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            description = "Persistent notification for the background sync connection"
            setShowBadge(false)
        }

        // Email channel — default importance, vibration, shows badge
        val emailChannel = NotificationChannel(
            CHANNEL_ID_EMAIL,
            "Email",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Notifications for new email arrivals (the sound is played by CWOC, see Settings → Sounds)"
            enableVibration(true)
            setSound(null, null)
        }
        // Sound playback channel — shown while a looping alarm/timer sound is ringing
        val soundPlaybackChannel = NotificationChannel(
            CHANNEL_ID_SOUND_PLAYBACK,
            "Ringing",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Shown while an alarm or timer sound is ringing, with a Stop button"
            setShowBadge(false)
            setSound(null, null)
        }

        notificationManager.createNotificationChannels(
            listOf(alarmsChannel, remindersChannel, timersChannel, syncServiceChannel, emailChannel, soundPlaybackChannel)
        )
    }
}
