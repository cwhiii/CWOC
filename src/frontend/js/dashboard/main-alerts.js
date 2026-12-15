/**
 * main-alerts.js — Dashboard-specific alert pieces.
 *
 * Alarm checking, alarm/timer sounds, the bold alert modal, browser
 * notifications, and dismiss/snooze persistence all live in
 * shared/shared-alarms.js (one implementation, used on every page).
 *
 * The chit notification checker (_globalCheckNotifications), its weather and
 * habit-cycle helpers, and the notification toast (_showGlobalToast) moved to
 * shared-alarms.js so reminders fire on every page, not just the dashboard.
 *
 * Contains:
 *   - Timer-done modal wrapper (_showTimerDoneModal → _sharedShowAlertModal)
 *   - Dashboard startup + WebSocket listeners for independent alerts (_startGlobalAlertSystem)
 *
 * Depends on shared-alarms.js: _sharedShowAlertModal, _sharedBrowserNotif,
 *   _sharedFmtTime, _sharedLoadAlertStates, _sharedGetSnoozeMs.
 * Depends on main-views.js / main-views-alarms.js: _independentAlerts, _alarmsViewMode,
 *   _saTimerRuntime, _fetchIndependentAlerts, displayChits, fetchChits
 */

/* ── Global Alert System state ───────────────────────────────────────────── */

let _globalTimeFormat = "24hour";









function _showTimerDoneModal(timerName, onDismiss) {
  return _sharedShowAlertModal({
    icon: "⏱",
    title: timerName || "Timer",
    subtitle: "Time's up!",
    showSnooze: false,
    onUserDismiss: function() {
      if (onDismiss) onDismiss();
      syncSend('timer_dismissed', { timerName: timerName });
    },
  });
}



function _startGlobalAlertSystem() {
  // Request notification permission
  if (typeof Notification !== "undefined" && Notification.permission === "default") {
    Notification.requestPermission();
  }

  // Parse snooze length from settings
  window._snoozeLength = '5 minutes'; // default
  getCachedSettings().then(s => {
    if (s.snooze_length) window._snoozeLength = s.snooze_length;
  }).catch(() => {});

  // Audio unlock is handled by shared.js initAudioUnlock()

  // Load time format
  getCachedSettings()
    .then((s) => { _globalTimeFormat = s.time_format || "24hour"; })
    .catch(() => {});

  // Load persisted dismiss/snooze states. Alarm checking, sound, and alert
  // modals all live in shared-alarms.js (_sharedCheckAlarms) on every page.
  _sharedLoadAlertStates();

  // The chit notification checker runs on every page from shared-alarms.js
  // (_initSharedAlarmSystem → _globalCheckNotifications every 30 s).

  // ── WebSocket sync listeners — dashboard-specific (alarm/timer modals handled by shared.js) ──
  if (typeof syncOn === 'function') {
    // Re-render snooze bars when snoozed on another device
    syncOn('alert_snoozed', function(msg) {
      if (msg.snoozeKey && msg.snoozeUntil) _snoozeRegistry[msg.snoozeKey] = msg.snoozeUntil;
      if (currentTab === 'Alarms' && _alarmsViewMode === 'independent') {
        displayChits();
      }
    });

    // Another device started a timer — start local countdown from end timestamp
    syncOn('timer_started', function(msg) {
      if (!msg.alertId || !msg.endTs) return;
      var rt = _saTimerRuntime[msg.alertId];
      if (!rt) { rt = { remaining: 0, intervalId: null, running: false }; _saTimerRuntime[msg.alertId] = rt; }
      var remainMs = msg.endTs - Date.now();
      if (remainMs <= 0) return;
      rt.remaining = remainMs / 1000;
      rt.running = true;
      rt._endTs = msg.endTs;
      if (typeof _saSaveTimerState === 'function') _saSaveTimerState(msg.alertId, { running: true, endTs: msg.endTs });
      if (currentTab === 'Alarms' && _alarmsViewMode === 'independent') {
        displayChits();
      }
    });

    // Another device paused a timer
    syncOn('timer_paused', function(msg) {
      if (!msg.alertId) return;
      var rt = _saTimerRuntime[msg.alertId];
      if (!rt) return;
      clearInterval(rt.intervalId); rt.intervalId = null; rt.running = false;
      if (msg.remaining !== undefined) rt.remaining = msg.remaining;
      if (typeof _saSaveTimerState === 'function') _saSaveTimerState(msg.alertId, { remaining: rt.remaining });
      if (currentTab === 'Alarms' && _alarmsViewMode === 'independent') {
        displayChits();
      }
    });

    // Another device reset a timer
    syncOn('timer_reset', function(msg) {
      if (!msg.alertId) return;
      var rt = _saTimerRuntime[msg.alertId];
      if (rt) {
        clearInterval(rt.intervalId); rt.intervalId = null; rt.running = false;
        var alert = _independentAlerts.find(function(a) { return a.id === msg.alertId; });
        var alertData = alert ? (alert.data || alert) : {};
        rt.remaining = alertData.totalSeconds || 0;
      }
      if (typeof _saSaveTimerState === 'function') _saSaveTimerState(msg.alertId, null);
      if (currentTab === 'Alarms' && _alarmsViewMode === 'independent') {
        displayChits();
      }
    });

    // Another device created/updated/deleted an independent alert — re-fetch
    syncOn('alerts_changed', function() {
      _fetchIndependentAlerts();
    });

    // ── Granular chit sync: targeted single-chit updates ──
    // When a specific chit is updated/created, fetch just that one chit and
    // patch the in-memory array. Only re-render if the change affects the view.

    syncOn('chit_updated', function(msg) {
      if (!msg.chit_id) return;
      _syncPatchSingleChit(msg.chit_id);
    });

    syncOn('chit_created', function(msg) {
      if (!msg.chit_id) return;
      _syncPatchSingleChit(msg.chit_id);
    });

    // Bulk signal — only used as fallback when granular messages aren't available
    // (e.g., web-to-web sync via syncSend('chits_changed'))
    syncOn('chits_changed', function() {
      _syncSmartRefresh();
    });
  }

  // Periodic re-fetch of independent alerts as safety net (every 30s)
  setInterval(function() {
    _fetchIndependentAlerts();
    _sharedLoadAlertStates();
  }, 30000);
}

// ── End Global Alert System ──────────────────────────────────────────────────
