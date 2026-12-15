package com.cwoc.app.notification

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.cwoc.app.MainActivity
import com.cwoc.app.R
import android.graphics.BitmapFactory
import com.cwoc.app.sound.SoundCategory
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

private const val TAG = "CWOC_ALARM_RECV"

/** Lets this plain BroadcastReceiver reach the Hilt-provided API client. */
@dagger.hilt.EntryPoint
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
interface AlarmReceiverEntryPoint {
    fun apiService(): com.cwoc.app.data.remote.CwocApiService
    fun independentAlarmScheduler(): IndependentAlarmScheduler
    /** Ring-time sound lookup: chit alerts and independent alerts are read from the local DB. */
    fun chitDao(): com.cwoc.app.data.local.dao.ChitDao
    fun standaloneAlertDao(): com.cwoc.app.data.local.dao.StandaloneAlertDao
    /** Re-queue a chit's alerts after a reminder rings (habit-cycle reminders repeat every cycle). */
    fun notificationScheduler(): NotificationScheduler
}

/**
 * BroadcastReceiver that fires when an AlarmManager alarm triggers.
 * Creates and displays the appropriate notification based on alert type.
 *
 * Also handles Snooze and Dismiss actions from notification buttons.
 *
 * Routes to the correct notification channel (alarms, reminders, timers),
 * builds the notification with chit title and appropriate priority/sound,
 * and creates a PendingIntent to open the ChitEditor on tap.
 *
 * Independent alarms (chitId "ia-{id}", see IndependentAlarmScheduler) use the
 * same path; their tap opens the Alarms tab, and the next occurrence is queued
 * right after the ring.
 */
class AlarmReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_SNOOZE = "com.cwoc.app.SNOOZE_ALERT"
        const val ACTION_DISMISS = "com.cwoc.app.DISMISS_ALERT"
        /** Silence the ringing sound (notification swiped away, timer dismissed). Extra: [EXTRA_SOUND_KEY]. */
        const val ACTION_STOP_SOUND = "com.cwoc.app.STOP_ALERT_SOUND"
        const val EXTRA_SOUND_KEY = "sound_key"
        const val EXTRA_NOTIFICATION_ID = "notification_id"
        private const val DEFAULT_SNOOZE_MINUTES = 5L
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action

        when (action) {
            ACTION_SNOOZE -> handleSnooze(context, intent)
            ACTION_DISMISS -> handleDismiss(context, intent)
            ACTION_STOP_SOUND -> handleStopSound(context, intent)
            else -> handleAlarmTrigger(context, intent)
        }
    }

    /**
     * Handles the main alarm trigger — builds and shows the notification.
     */
    private fun handleAlarmTrigger(context: Context, intent: Intent) {
        val chitId = intent.getStringExtra(NotificationSchedulerImpl.EXTRA_CHIT_ID) ?: return
        val chitTitle = intent.getStringExtra(NotificationSchedulerImpl.EXTRA_CHIT_TITLE) ?: "CWOC Alert"
        val alertTypeStr = intent.getStringExtra(NotificationSchedulerImpl.EXTRA_ALERT_TYPE) ?: "REMINDER"
        val alertIndex = intent.getIntExtra(NotificationSchedulerImpl.EXTRA_ALERT_INDEX, 0)

        Log.d(TAG, "Alarm triggered: chitId=$chitId, title=$chitTitle, type=$alertTypeStr, index=$alertIndex")

        // Parse alert type
        val alertType = try {
            AlertType.valueOf(alertTypeStr)
        } catch (e: IllegalArgumentException) {
            AlertType.REMINDER
        }

        // Route to correct notification channel based on AlertType
        val channelId = when (alertType) {
            AlertType.ALARM -> NotificationChannelManager.CHANNEL_ID_ALARMS
            AlertType.REMINDER -> NotificationChannelManager.CHANNEL_ID_REMINDERS
            AlertType.TIMER -> NotificationChannelManager.CHANNEL_ID_TIMERS
        }

        val isIndependent = IndependentAlarmScheduler.isIndependentKey(chitId)
        // Determine content text based on type
        val contentText = when (alertType) {
            AlertType.ALARM -> if (isIndependent) "Independent Alarm" else "CWOC Alarm"
            AlertType.REMINDER -> "CWOC Reminder"
            AlertType.TIMER -> "CWOC Timer"
        }

        // Determine priority based on type (HIGH for alarms/timers, DEFAULT for reminders)
        val priority = when (alertType) {
            AlertType.ALARM -> NotificationCompat.PRIORITY_HIGH
            AlertType.REMINDER -> NotificationCompat.PRIORITY_DEFAULT
            AlertType.TIMER -> NotificationCompat.PRIORITY_HIGH
        }

        // Tap opens the chit in the editor; independent alarms open the Alarms tab
        val tapIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("navigate_to", if (isIndependent) "alerts" else "editor/$chitId?sourceTab=Notification")
        }

        val notificationId = getRequestCode(chitId, alertIndex)
        val soundKey = notificationId.toString()
        // Opening the alarm/timer from its notification silences it
        if (alertType == AlertType.ALARM || alertType == AlertType.TIMER) {
            tapIntent.putExtra("stop_sound_key", soundKey)
        }

        val tapPendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Build notification
        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_cwoc)
            .setLargeIcon(BitmapFactory.decodeResource(context.resources, R.drawable.cwoc_logo))
            .setContentTitle(chitTitle)
            .setContentText(contentText)
            .setPriority(priority)
            .setAutoCancel(true)
            .setContentIntent(tapPendingIntent)
            .apply {
                // Vibration only: the sound is played by the sound library (SoundPlayer),
                // and the channels are silent
                if (alertType == AlertType.ALARM || alertType == AlertType.TIMER) {
                    setDefaults(NotificationCompat.DEFAULT_VIBRATE)
                    // Swiping the notification away silences the ringing sound
                    setDeleteIntent(
                        PendingIntent.getBroadcast(
                            context,
                            (notificationId + 3000),
                            Intent(context, AlarmReceiver::class.java).apply {
                                action = ACTION_STOP_SOUND
                                putExtra(EXTRA_SOUND_KEY, soundKey)
                            },
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                        )
                    )
                }

                // Snooze action
                val snoozeIntent = Intent(context, AlarmReceiver::class.java).apply {
                    action = ACTION_SNOOZE
                    putExtra(NotificationSchedulerImpl.EXTRA_CHIT_ID, chitId)
                    putExtra(NotificationSchedulerImpl.EXTRA_CHIT_TITLE, chitTitle)
                    putExtra(NotificationSchedulerImpl.EXTRA_ALERT_TYPE, alertTypeStr)
                    putExtra(NotificationSchedulerImpl.EXTRA_ALERT_INDEX, alertIndex)
                }
                val snoozePendingIntent = PendingIntent.getBroadcast(
                    context,
                    (notificationId + 1000),
                    snoozeIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                addAction(0, "Snooze", snoozePendingIntent)

                // Dismiss action
                val dismissIntent = Intent(context, AlarmReceiver::class.java).apply {
                    action = ACTION_DISMISS
                    putExtra(NotificationSchedulerImpl.EXTRA_CHIT_ID, chitId)
                    putExtra(NotificationSchedulerImpl.EXTRA_ALERT_INDEX, alertIndex)
                }
                val dismissPendingIntent = PendingIntent.getBroadcast(
                    context,
                    (notificationId + 2000),
                    dismissIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                addAction(0, "Dismiss", dismissPendingIntent)
            }
            .build()

        // Check POST_NOTIFICATIONS permission (API 33+) before calling notify()
        var canNotify = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                Log.w(TAG, "POST_NOTIFICATIONS permission not granted — cannot show notification (sound still rings)")
                canNotify = false
            }
        }

        if (canNotify) {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
            Log.d(TAG, "Notification posted: id=$notificationId")
        }
        ringAndFollowUp(context, chitId, alertIndex, alertType, chitTitle, soundKey, isIndependent)
    }

    /**
     * Rings the alert's sound and, for independent alarms, queues the next occurrence.
     * Both need the database, so they share one goAsync() window (goAsync() can only be
     * taken once per broadcast). The sound is looked up now, not when the alarm was
     * scheduled, so edits made since then apply.
     */
    private fun ringAndFollowUp(
        context: Context,
        chitId: String,
        alertIndex: Int,
        alertType: AlertType,
        chitTitle: String,
        soundKey: String,
        isIndependent: Boolean
    ) {
        val pending = goAsync()
        val appContext = context.applicationContext
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            try {
                val entry = dagger.hilt.android.EntryPointAccessors
                    .fromApplication(appContext, AlarmReceiverEntryPoint::class.java)
                val category = when (alertType) {
                    AlertType.ALARM -> SoundCategory.ALARM
                    AlertType.TIMER -> SoundCategory.TIMER
                    AlertType.REMINDER -> SoundCategory.NOTIFICATION
                }
                val itemSound = lookupItemSound(entry, chitId, alertIndex)
                Log.d(TAG, "Ringing: chit=$chitId index=$alertIndex category=$category itemSound=$itemSound key=$soundKey")
                if (SoundCategory.isLooping(category)) {
                    // Hosted by a foreground service; nothing to wait for here
                    AlarmSoundPlayer.start(appContext, category, itemSound, soundKey, chitTitle)
                } else {
                    // One-shot chime: keep the receiver alive until it has played (or 8 s)
                    withTimeoutOrNull(8_000L) {
                        suspendCancellableCoroutine<Unit> { cont ->
                            AlarmSoundPlayer.start(appContext, category, itemSound, soundKey, chitTitle) {
                                if (cont.isActive) cont.resume(Unit)
                            }
                        }
                    }
                }
                if (isIndependent) entry.independentAlarmScheduler().rescheduleOne(chitId)
                // Reminders: queue the chit's next occurrence now (e.g. a habit's
                // "will be missed within" reminder for the next cycle) instead of
                // waiting for the next sync or app launch
                if (!isIndependent && alertType == AlertType.REMINDER) {
                    val chit = entry.chitDao().getById(chitId)
                    if (chit != null) {
                        entry.notificationScheduler().scheduleAlarms(chit)
                        Log.d(TAG, "Re-queued alerts for chit=$chitId after reminder fired")
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "ringAndFollowUp($chitId/$alertIndex) failed: ${e.javaClass.simpleName}: ${e.message}", e)
            } finally {
                pending.finish()
            }
        }
    }

    /**
     * The alert's own `sound` id from the local database, or null (= category default).
     * Chit alerts: chit.alerts[alertIndex].sound. Independent alarms ("ia-{id}"): the
     * standalone alert's data.sound.
     */
    private suspend fun lookupItemSound(entry: AlarmReceiverEntryPoint, chitId: String, alertIndex: Int): String? {
        return try {
            val gson = Gson()
            val mapType = object : TypeToken<Map<String, Any?>>() {}.type
            if (IndependentAlarmScheduler.isIndependentKey(chitId)) {
                val id = chitId.removePrefix(IndependentAlarmScheduler.ID_PREFIX)
                val alert = entry.standaloneAlertDao().getAll().first().firstOrNull { it.id == id } ?: return null
                val parsed: Map<String, Any?> = gson.fromJson(alert.data, mapType) ?: return null
                @Suppress("UNCHECKED_CAST")
                val nested = parsed["data"] as? Map<String, Any?>
                val fields = if (nested != null && parsed["time"] == null) nested else parsed
                (fields["sound"] as? String)?.takeIf { it.isNotBlank() }
            } else {
                val chit = entry.chitDao().getById(chitId) ?: return null
                val alertsJson = chit.alerts ?: return null
                val list: List<Map<String, Any?>> = gson.fromJson(
                    alertsJson, object : TypeToken<List<Map<String, Any?>>>() {}.type
                ) ?: return null
                // _notify_flags alerts use sub-indices (index*100 + n) — map back to the list index
                val index = if (alertIndex >= 100) alertIndex / 100 else alertIndex
                (list.getOrNull(index)?.get("sound") as? String)?.takeIf { it.isNotBlank() }
            }
        } catch (e: Exception) {
            Log.e(TAG, "lookupItemSound($chitId/$alertIndex) failed: ${e.javaClass.simpleName}: ${e.message}", e)
            null
        }
    }

    /**
     * Handles the Snooze action: dismisses the current notification and schedules
     * a new alarm 5 minutes from now with the same parameters.
     */
    private fun handleSnooze(context: Context, intent: Intent) {
        val chitId = intent.getStringExtra(NotificationSchedulerImpl.EXTRA_CHIT_ID) ?: return
        val chitTitle = intent.getStringExtra(NotificationSchedulerImpl.EXTRA_CHIT_TITLE) ?: "CWOC Alert"
        val alertTypeStr = intent.getStringExtra(NotificationSchedulerImpl.EXTRA_ALERT_TYPE) ?: "REMINDER"
        val alertIndex = intent.getIntExtra(NotificationSchedulerImpl.EXTRA_ALERT_INDEX, 0)

        Log.d(TAG, "Snooze: chitId=$chitId, rescheduling in $DEFAULT_SNOOZE_MINUTES minutes")

        // Dismiss the current notification
        val notificationId = getRequestCode(chitId, alertIndex)
        NotificationManagerCompat.from(context).cancel(notificationId)
        AlarmSoundPlayer.stop(context, notificationId.toString())

        // Schedule a new alarm DEFAULT_SNOOZE_MINUTES from now
        val snoozeMillis = System.currentTimeMillis() + (DEFAULT_SNOOZE_MINUTES * 60_000L)

        val alarmIntent = Intent(context, AlarmReceiver::class.java).apply {
            action = NotificationSchedulerImpl.ACTION_ALARM_TRIGGER
            putExtra(NotificationSchedulerImpl.EXTRA_CHIT_ID, chitId)
            putExtra(NotificationSchedulerImpl.EXTRA_CHIT_TITLE, chitTitle)
            putExtra(NotificationSchedulerImpl.EXTRA_ALERT_TYPE, alertTypeStr)
            putExtra(NotificationSchedulerImpl.EXTRA_ALERT_INDEX, alertIndex)
        }

        val requestCode = getRequestCode(chitId, alertIndex)
        val pendingIntent = PendingIntent.getBroadcast(
            context, requestCode, alarmIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && alarmManager.canScheduleExactAlarms()) {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, snoozeMillis, pendingIntent)
        } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, snoozeMillis, pendingIntent)
        } else {
            alarmManager.set(AlarmManager.RTC_WAKEUP, snoozeMillis, pendingIntent)
        }

        Log.d(TAG, "Snoozed alarm rescheduled for ${java.time.Instant.ofEpochMilli(snoozeMillis)}")
        // Independent alarms share one PendingIntent slot with their next occurrence;
        // remember the snooze so a table change doesn't overwrite it
        if (IndependentAlarmScheduler.isIndependentKey(chitId)) {
            IndependentAlarmScheduler.rememberSnooze(context, chitId, snoozeMillis)
        }

        // Tell web tabs and other devices to stop ringing too
        reportAlertState(context, chitId, alertIndex, "snoozed", snoozeMillis)
    }

    /**
     * Handles the Dismiss action: cancels the notification.
     */
    private fun handleDismiss(context: Context, intent: Intent) {
        val chitId = intent.getStringExtra(NotificationSchedulerImpl.EXTRA_CHIT_ID) ?: return
        val alertIndex = intent.getIntExtra(NotificationSchedulerImpl.EXTRA_ALERT_INDEX, 0)

        Log.d(TAG, "Dismiss: chitId=$chitId, alertIndex=$alertIndex")

        // Cancel the notification
        val notificationId = getRequestCode(chitId, alertIndex)
        NotificationManagerCompat.from(context).cancel(notificationId)
        AlarmSoundPlayer.stop(context, notificationId.toString())

        // Tell web tabs and other devices to stop ringing too
        reportAlertState(context, chitId, alertIndex, "dismissed", null)
    }

    /**
     * Silences the ringing sound without reporting anything: the notification was swiped
     * away, or a timer's Dismiss was tapped. Also removes the notification if an id is given.
     */
    private fun handleStopSound(context: Context, intent: Intent) {
        val key = intent.getStringExtra(EXTRA_SOUND_KEY)
        val notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, -1)
        Log.d(TAG, "Stop sound: key=$key notificationId=$notificationId")
        if (notificationId != -1) NotificationManagerCompat.from(context).cancel(notificationId)
        AlarmSoundPlayer.stop(context, key)
    }

    /**
     * Report a dismiss/snooze to the server (which tells every other tab/device).
     * Runs off the main thread; goAsync keeps the receiver alive until it finishes.
     */
    private fun reportAlertState(context: Context, chitId: String, alertIndex: Int, state: String, untilMillis: Long?) {
        val pending = goAsync()
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            try {
                val api = dagger.hilt.android.EntryPointAccessors
                    .fromApplication(context.applicationContext, AlarmReceiverEntryPoint::class.java)
                    .apiService()
                // A "dismissed" report also removes an Ephemeral Alarm (done by the server,
                // which then tells the app to sync)
                AlertStateSync.report(api, chitId, alertIndex, state, untilMillis)
            } catch (e: Exception) {
                Log.e(TAG, "reportAlertState($state, $chitId/$alertIndex) failed: ${e.message}", e)
            } finally {
                pending.finish()
            }
        }
    }

    /**
     * Deterministic request code from "chitId:alertIndex" hash.
     * Matches the same algorithm used in NotificationSchedulerImpl.
     */
    private fun getRequestCode(chitId: String, alertIndex: Int): Int {
        return "$chitId:$alertIndex".hashCode() and Int.MAX_VALUE
    }
}
