/**
 * main-alerts.js — Dashboard-specific alert pieces.
 *
 * Alarm checking, alarm/timer sounds, the bold alert modal, browser
 * notifications, and dismiss/snooze persistence all live in
 * shared/shared-alarms.js (one implementation, used on every page).
 *
 * Contains:
 *   - Notification checker (_globalCheckNotifications, weather + habit cycle targets)
 *   - Compact notification toast (_showGlobalToast)
 *   - Timer-done modal wrapper (_showTimerDoneModal → _sharedShowAlertModal)
 *   - Dashboard startup + WebSocket listeners for independent alerts (_startGlobalAlertSystem)
 *
 * Depends on shared-alarms.js: _sharedShowAlertModal, _sharedBrowserNotif,
 *   _sharedFmtTime, _sharedLoadAlertStates, _sharedGetSnoozeMs.
 * Depends on main-views.js / main-views-alarms.js: _independentAlerts, _alarmsViewMode,
 *   _saTimerRuntime, _fetchIndependentAlerts, displayChits, fetchChits
 */

/* ── Global Alert System state ───────────────────────────────────────────── */

const _globalFiredNotifications = new Set();
let _globalNotifInterval = null;
let _globalTimeFormat = "24hour";









/**
 * Show a persistent toast notification with chit title and Open button.
 * Clicking Open navigates to the chit editor.
 */
function _showGlobalToast(emoji, label, chitTitle, chitId, onDismiss) {
  // Notifications use a compact toast (alarms use _sharedShowAlertModal)
  const toast = document.createElement("div");
  toast.style.cssText = "position:fixed;top:16px;right:16px;z-index:99999;background:#fff5e6;border:2px solid #8b5a2b;border-radius:8px;padding:0.75em 1em;box-shadow:0 4px 20px rgba(0,0,0,0.35);min-width:240px;max-width:320px;font-family:Lora, Georgia, serif;display:flex;flex-direction:column;gap:0.4em;";
  const titleRow = document.createElement("div");
  titleRow.style.cssText = "font-weight:bold;font-size:1em;";
  titleRow.textContent = `${emoji} ${chitTitle || "Alert"}`;
  const labelRow = document.createElement("div");
  labelRow.style.cssText = "font-size:0.85em;opacity:0.8;";
  labelRow.textContent = label;
  const btnRow = document.createElement("div");
  btnRow.style.cssText = "display:flex;gap:0.5em;margin-top:0.2em;";
  const openBtn = document.createElement("button");
  openBtn.textContent = chitTitle || "Open Chit";
  openBtn.style.cssText = "flex:1;padding:3px 8px;cursor:pointer;font-weight:bold;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;max-width:160px;";
  openBtn.onclick = () => { toast.remove(); if (onDismiss) onDismiss(); window.location.href = `/editor?id=${chitId}`; };
  const dismissBtn = document.createElement("button");
  dismissBtn.textContent = "Dismiss";
  dismissBtn.style.cssText = "padding:3px 8px;cursor:pointer;";
  dismissBtn.onclick = () => { toast.remove(); if (onDismiss) onDismiss(); };
  btnRow.appendChild(openBtn);
  btnRow.appendChild(dismissBtn);
  toast.appendChild(titleRow);
  toast.appendChild(labelRow);
  toast.appendChild(btnRow);
  document.body.appendChild(toast);
  setTimeout(() => { if (toast.parentNode) toast.remove(); }, 60000);
  return toast;
}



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



function _globalCheckNotifications() {
  const now = new Date();

  chits.forEach((chit) => {
    if (!Array.isArray(chit.alerts)) return;
    chit.alerts.forEach((alert, alertIdx) => {
      if (alert._type !== "notification") return;

      // ── Weather notifications — check forecast against threshold ──
      if (alert.unit === "weather") {
        _globalCheckWeatherNotification(chit, alert, alertIdx);
        return;
      }

      if (!alert.value || !alert.unit) return;

      // "Only if undone" — for habits, skip if goal met; for normal chits, skip if complete
      const onlyIfUndone = alert.only_if_undone !== false; // default true
      if (onlyIfUndone) {
        if (chit.habit) {
          const goal = chit.habit_goal || 1;
          const success = chit.habit_success || 0;
          if (success >= goal) return;
        } else if (chit.status === 'Complete') {
          return;
        }
      }

      const unitMs = { minutes: 60000, hours: 3600000, days: 86400000, weeks: 604800000 };
      const offsetMs = alert.value * (unitMs[alert.unit] || 60000);

      let targetDate = null;

      if (alert.targetType === "cycle" && chit.habit) {
        // Calculate end of current habit cycle period
        targetDate = _globalGetHabitCycleEnd(chit);
      } else {
        // Determine target based on targetType field
        const targetType = alert.targetType || (chit.due_datetime && !chit.start_datetime ? "due" : "start");
        const targetStr = targetType === "due" ? (chit.due_datetime || chit.start_datetime) : (chit.start_datetime || chit.due_datetime);
        if (!targetStr) return;
        targetDate = new Date(targetStr);
      }

      if (!targetDate || isNaN(targetDate.getTime())) return;

      // before = target - offset, after = target + offset
      const fireAt = alert.afterTarget
        ? new Date(targetDate.getTime() + offsetMs)
        : new Date(targetDate.getTime() - offsetMs);
      const diff = now - fireAt;

      // Fire if within 60 seconds past the fire time
      if (diff >= 0 && diff < 60000) {
        const key = `${chit.id}-notif-${alertIdx}-${fireAt.toISOString()}`;
        if (_globalFiredNotifications.has(key)) return;
        _globalFiredNotifications.add(key);

        const dir = alert.afterTarget ? "after" : "before";
        const label = alert.targetType === "cycle"
          ? `will be missed within ${alert.value} ${alert.unit}`
          : `${alert.value} ${alert.unit} ${dir} ${alert.targetType || "start"}`;
        const toastTitle = alert.message ? `${chit.title} — ${alert.message}` : chit.title;
        _showGlobalToast("📢", label, toastTitle, chit.id, null);
        _sharedBrowserNotif(`📢 Reminder: ${toastTitle}`, label, chit.id);
      }
    });
  });
}

/**
 * Check a weather-based notification on the dashboard.
 * Fires once per chit per day if the forecast condition is met.
 */
function _globalCheckWeatherNotification(chit, alert, alertIdx) {
  var condition = alert.weather_condition;
  if (!condition) return;

  // Get weather data from the chit
  var wd = chit.weather_data;
  if (typeof wd === 'string') { try { wd = JSON.parse(wd); } catch (e) { return; } }
  if (!wd) return;

  var threshold = alert.weather_threshold; // Stored in canonical units (°C, km/h, mm)
  var precipMode = alert.weather_precip_mode || 'any';
  var conditionMet = false;
  var condLabel = '';
  var unitLabel = (typeof _tempUnit === 'function') ? _tempUnit() : '°F';
  var windUnit = (typeof _isMetricUnits === 'function' && _isMetricUnits()) ? 'km/h' : 'mph';
  var precipUnit = (typeof _isMetricUnits === 'function' && _isMetricUnits()) ? 'mm' : 'in';
  var isMetric = (typeof _isMetricUnits === 'function' && _isMetricUnits());

  switch (condition) {
    case 'high_above':
    case 'high_below':
    case 'low_above':
    case 'low_below': {
      if (wd.high == null || wd.low == null || threshold == null) return;
      // Compare in Celsius (canonical). wd.high/low are in Celsius from Open-Meteo.
      var highC = wd.high;
      var lowC = wd.low;
      if (condition === 'high_above') conditionMet = highC > threshold;
      else if (condition === 'high_below') conditionMet = highC < threshold;
      else if (condition === 'low_above') conditionMet = lowC > threshold;
      else if (condition === 'low_below') conditionMet = lowC < threshold;
      if (conditionMet) {
        var highDisp = isMetric ? Math.round(highC) : Math.round(highC * 9 / 5 + 32);
        var lowDisp = isMetric ? Math.round(lowC) : Math.round(lowC * 9 / 5 + 32);
        var threshDisp = isMetric ? Math.round(threshold) : Math.round(threshold * 9 / 5 + 32);
        if (condition === 'high_above') condLabel = 'high (' + highDisp + unitLabel + ') above ' + threshDisp + unitLabel;
        else if (condition === 'high_below') condLabel = 'high (' + highDisp + unitLabel + ') below ' + threshDisp + unitLabel;
        else if (condition === 'low_above') condLabel = 'low (' + lowDisp + unitLabel + ') above ' + threshDisp + unitLabel;
        else if (condition === 'low_below') condLabel = 'low (' + lowDisp + unitLabel + ') below ' + threshDisp + unitLabel;
      }
      break;
    }
    case 'precipitation': {
      if (precipMode === 'more_than') {
        if (wd.precipitation == null || threshold == null) return;
        // Compare in mm (canonical)
        conditionMet = wd.precipitation > threshold;
        if (conditionMet) {
          var pDisp = isMetric ? wd.precipitation.toFixed(1) : (wd.precipitation / 25.4).toFixed(1);
          var pThresh = isMetric ? threshold.toFixed(1) : (threshold / 25.4).toFixed(1);
          condLabel = 'precipitation (' + pDisp + ' ' + precipUnit + ') over ' + pThresh + ' ' + precipUnit;
        }
      } else {
        if (wd.weather_code == null) return;
        conditionMet = [51,53,55,56,57,61,63,65,66,67,71,73,75,77,80,81,82,85,86,95,96,99].includes(wd.weather_code);
        condLabel = 'precipitation in forecast';
      }
      break;
    }
    case 'rain': {
      if (precipMode === 'more_than') {
        if (wd.precipitation == null || threshold == null) return;
        var rCodes = [61,63,65,66,67,80,81,82,51,53,55,56,57];
        var isRain = wd.weather_code != null && rCodes.includes(wd.weather_code);
        conditionMet = isRain && wd.precipitation > threshold;
        if (conditionMet) {
          var rDisp = isMetric ? wd.precipitation.toFixed(1) : (wd.precipitation / 25.4).toFixed(1);
          var rThresh = isMetric ? threshold.toFixed(1) : (threshold / 25.4).toFixed(1);
          condLabel = 'rain (' + rDisp + ' ' + precipUnit + ') over ' + rThresh + ' ' + precipUnit;
        }
      } else {
        if (wd.weather_code == null) return;
        conditionMet = [61,63,65,66,67,80,81,82,51,53,55,56,57].includes(wd.weather_code);
        condLabel = 'rain in forecast';
      }
      break;
    }
    case 'snow': {
      if (precipMode === 'more_than') {
        if (wd.precipitation == null || threshold == null) return;
        var sCodes = [71,73,75,77,85,86];
        var isSnow = wd.weather_code != null && sCodes.includes(wd.weather_code);
        conditionMet = isSnow && wd.precipitation > threshold;
        if (conditionMet) {
          var sDisp = isMetric ? wd.precipitation.toFixed(1) : (wd.precipitation / 25.4).toFixed(1);
          var sThresh = isMetric ? threshold.toFixed(1) : (threshold / 25.4).toFixed(1);
          condLabel = 'snow (' + sDisp + ' ' + precipUnit + ') over ' + sThresh + ' ' + precipUnit;
        }
      } else {
        if (wd.weather_code == null) return;
        conditionMet = [71,73,75,77,85,86].includes(wd.weather_code);
        condLabel = 'snow in forecast';
      }
      break;
    }
    case 'hail': {
      if (precipMode === 'more_than') {
        if (wd.precipitation == null || threshold == null) return;
        var hCodes = [96,99];
        var isHail = wd.weather_code != null && hCodes.includes(wd.weather_code);
        conditionMet = isHail && wd.precipitation > threshold;
        if (conditionMet) {
          var hDisp = isMetric ? wd.precipitation.toFixed(1) : (wd.precipitation / 25.4).toFixed(1);
          var hThresh = isMetric ? threshold.toFixed(1) : (threshold / 25.4).toFixed(1);
          condLabel = 'hail (' + hDisp + ' ' + precipUnit + ') over ' + hThresh + ' ' + precipUnit;
        }
      } else {
        if (wd.weather_code == null) return;
        conditionMet = [96,99].includes(wd.weather_code);
        condLabel = 'hail in forecast';
      }
      break;
    }
    case 'wind_above': {
      // Check higher of sustained wind and gusts
      var wGusts = wd.wind_gusts != null ? wd.wind_gusts : null;
      var wSpeed = wd.wind_speed != null ? wd.wind_speed : null;
      var wMax = null;
      if (wGusts != null && wSpeed != null) wMax = Math.max(wGusts, wSpeed);
      else if (wGusts != null) wMax = wGusts;
      else if (wSpeed != null) wMax = wSpeed;
      if (wMax == null || threshold == null) return;
      // Compare in km/h (canonical). wMax is in km/h from Open-Meteo.
      conditionMet = wMax > threshold;
      if (conditionMet) {
        var windDisp = isMetric ? Math.round(wMax) : Math.round(wMax * 0.621371);
        var windThresh = isMetric ? Math.round(threshold) : Math.round(threshold * 0.621371);
        condLabel = 'wind (' + windDisp + ' ' + windUnit + ') over ' + windThresh + ' ' + windUnit;
      }
      break;
    }
  }
  if (!conditionMet) return;

  var today = new Date().toDateString();
  var key = chit.id + '-weather-' + alertIdx + '-' + today;
  if (_globalFiredNotifications.has(key)) return;
  _globalFiredNotifications.add(key);

  var label = '🌡️ ' + condLabel;
  _showGlobalToast('🌡️', label, chit.title, chit.id, null);
  _sharedBrowserNotif('🌡️ Weather: ' + chit.title, label, chit.id);
}

/**
 * Calculate the end-of-cycle datetime for a habit chit (dashboard version).
 * Uses the chit's recurrence_rule.freq to determine the period.
 */
function _globalGetHabitCycleEnd(chit) {
  var freq = (chit.recurrence_rule && chit.recurrence_rule.freq) || 'DAILY';
  return _cwocGetHabitCycleEnd(freq);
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

  // Start notification checker (every 30 seconds)
  if (!_globalNotifInterval) {
    _globalNotifInterval = setInterval(_globalCheckNotifications, 30000);
    _globalCheckNotifications(); // check immediately on start
  }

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
