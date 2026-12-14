/**
 * shared-alarms.js — Global alarm system + quick alert modal + global hotkeys.
 *
 * Runs on EVERY page (dashboard, editor, settings, etc.):
 *   - Fetches chits + independent alerts
 *   - Checks alarms every second, shows modal notifications
 *   - Handles snooze/dismiss with cross-device sync
 *   - Quick Alert modal (! hotkey — adds reminder/alarm/timer/stopwatch)
 *   - Global hotkey listener (!, `, ~ — works on all pages)
 *
 * Depends on: shared-utils.js (getCachedSettings), shared.js (syncSend, syncOn,
 *   cwocPlayAudio, initAudioUnlock — but those are defined before this runs
 *   at DOMContentLoaded time since all scripts are loaded synchronously).
 *
 * Loaded BEFORE shared.js.
 */

// ══════════════════════════════════════════════════════════════════════════════
// Global Alarm System — runs on EVERY page (dashboard, editor, settings, etc.)
// Fetches chits + independent alerts, checks alarms every second, shows modals.
// ══════════════════════════════════════════════════════════════════════════════

window._sharedAlarmTriggered = window._sharedAlarmTriggered || new Set();
window._sharedSnoozeRegistry = window._sharedSnoozeRegistry || {};
window._sharedAlarmInterval = null;
window._sharedAlarmTimeout = null;
window._sharedTimeFormat = '24hour';
window._sharedChits = [];
window._sharedIndependentAlerts = [];

// ── Time format ──
function _sharedFmtTime(time24) {
  if (!time24) return '';
  if (window._sharedTimeFormat === '12hour' || window._sharedTimeFormat === '12houranalog') {
    var parts = time24.split(':').map(Number);
    var h = parts[0], m = parts[1];
    var ampm = h >= 12 ? 'PM' : 'AM';
    return (h % 12 || 12) + ':' + String(m).padStart(2, '0') + ' ' + ampm;
  }
  return time24;
}

// ── Sound ──
// All playback goes through shared-sounds.js (cwocSoundPlay): resolves the item's
// sound -> category default -> built-in, applies the category volume and ramp-up.
/** Ring an alarm (loops until stopped). soundId = the alert's own `sound` ('' = default). */
function _sharedPlayAlarm(soundId) {
  cwocSoundPlay('alarm', soundId || '');
  if (window._sharedAlarmTimeout) clearTimeout(window._sharedAlarmTimeout);
  window._sharedAlarmTimeout = setTimeout(_sharedStopAlarm, 5 * 60 * 1000);
}
function _sharedStopAlarm() {
  cwocSoundStop('alarm');
  if (window._sharedAlarmTimeout) { clearTimeout(window._sharedAlarmTimeout); window._sharedAlarmTimeout = null; }
  if (navigator.vibrate) try { navigator.vibrate(0); } catch (e) {}
}
/** Ring a timer (loops until stopped). soundId = the timer's own `sound` ('' = default). */
function _sharedPlayTimer(soundId) {
  cwocSoundPlay('timer', soundId || '');
}
function _sharedStopTimer() {
  cwocSoundStop('timer');
}
// ── Snooze helpers ──
function _sharedGetSnoozeMs() {
  var len = window._snoozeLength || window._sharedSnoozeLength || '5 minutes';
  var match = String(len).match(/(\d+)\s*(minute|hour|second)/i);
  if (!match) return 5 * 60 * 1000;
  var val = parseInt(match[1]);
  var unit = match[2].toLowerCase();
  if (unit.startsWith('hour')) return val * 3600000;
  if (unit.startsWith('second')) return val * 1000;
  return val * 60000;
}

// ── Cross-tab / cross-device alert stop ─────────────────────────────────────
// One place used by every dismiss/snooze path (local and from other tabs or
// devices). Alert overlays carry data-cwoc-alert, _snoozeKey, _triggerKey and
// _shownAt (ms) so any path can find and close them.

/** Stop every alarm/timer sound this page may be playing. */
function cwocStopAllAlertSounds() {
  _sharedStopAlarm();
  _sharedStopTimer();
  cwocSoundStopAll();
}

function _cwocRemoveAlertOverlay(ov) {
  if (ov._blockKeys) document.removeEventListener('keydown', ov._blockKeys, true);
  ov.remove();
}

function _cwocAfterAlertsClosed(closed, why) {
  if (!closed) return;
  cwocStopAllAlertSounds();
  if (!document.querySelector('[data-cwoc-alert]')) {
    document.body.style.overflow = '';
    document.body.style.touchAction = '';
  }
  console.log('[AlertSync] Closed ' + closed + ' alert(s): ' + why);
}

/** Close open alerts matching any of the given keys (live dismiss/snooze message). */
function cwocCloseAlertModalsForKeys(keys) {
  var set = new Set((keys || []).filter(Boolean));
  if (set.size === 0) return 0;
  var closed = 0;
  document.querySelectorAll('[data-cwoc-alert]').forEach(function(ov) {
    if (set.has(ov._snoozeKey) || set.has(ov._triggerKey)) { _cwocRemoveAlertOverlay(ov); closed++; }
  });
  _cwocAfterAlertsClosed(closed, 'remote keys ' + Array.from(set).join(', '));
  return closed;
}

/**
 * Safety net for missed live messages: close open alerts that the server says
 * were dismissed/snoozed AFTER the alert appeared. Comparing times matters —
 * dismissals are kept 24h under the per-alarm key, so without it tomorrow's
 * ring of the same alarm would close itself.
 * @param {Array} states - rows from GET /api/alert-state
 */
function cwocReconcileOpenAlerts(states) {
  if (!Array.isArray(states) || states.length === 0) return 0;
  var SKEW_MS = 2 * 60 * 1000; // tolerate client/server clock difference
  var closed = 0;
  document.querySelectorAll('[data-cwoc-alert]').forEach(function(ov) {
    var shownAt = ov._shownAt || 0;
    var match = states.some(function(s) {
      if (s.alert_key !== ov._snoozeKey && s.alert_key !== ov._triggerKey) return false;
      var t = Date.parse(String(s.updated_at || '').replace(/Z?$/, 'Z')); // server stores UTC without "Z"
      return !isNaN(t) && t >= shownAt - SKEW_MS;
    });
    if (match) { _cwocRemoveAlertOverlay(ov); closed++; }
  });
  _cwocAfterAlertsClosed(closed, 'server state says dismissed/snoozed elsewhere');
  return closed;
}

function _sharedPersistDismiss(key) {
  window._sharedAlarmTriggered.add(key);
  fetch('/api/alert-state', { method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ alert_key: key, state: 'dismissed' }) }).catch(function() {});
}
function _sharedPersistSnooze(key, untilTs) {
  window._sharedSnoozeRegistry[key] = untilTs;
  fetch('/api/alert-state', { method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ alert_key: key, state: 'snoozed', until_ts: new Date(untilTs).toISOString() }) }).catch(function() {});
}

// ── Load persisted state ──
function _sharedLoadAlertStates() {
  fetch('/api/alert-state').then(function(r) { return r.json(); }).then(function(states) {
    states.forEach(function(s) {
      if (s.state === 'dismissed') window._sharedAlarmTriggered.add(s.alert_key);
      else if (s.state === 'snoozed' && s.until_ts) window._sharedSnoozeRegistry[s.alert_key] = new Date(s.until_ts).getTime();
    });
    cwocReconcileOpenAlerts(states);
  }).catch(function(e) { console.error('[AlertSync] Failed to load alert states:', e); });
}

// ── Fetch data ──
function _sharedFetchData() {
  // Sync from dashboard's chits array if available and populated
  if (typeof chits !== 'undefined' && Array.isArray(chits)) {
    window._sharedChits = chits;
  }

  // If this tab is a follower with recent data from the leader, skip the API fetch.
  // The leader broadcasts chit data — followers receive it via BroadcastChannel.
  var skipChitFetch = false;
  if (typeof cwocTabSyncIsLeader === 'function' && !cwocTabSyncIsLeader() &&
      window._cwocTabSync && window._cwocTabSync.lastBroadcastTs > 0 &&
      (Date.now() - window._cwocTabSync.lastBroadcastTs) < 15000) {
    skipChitFetch = true;
  }

  if (!skipChitFetch) {
    // Always fetch fresh from API too (covers non-dashboard pages and stale data)
    fetch('/api/chits').then(function(r) { return r.json(); }).then(function(data) {
      if (Array.isArray(data) && data.length > 0) window._sharedChits = data;
    }).catch(function() {});
  }

  if (typeof _independentAlerts !== 'undefined' && Array.isArray(_independentAlerts)) {
    window._sharedIndependentAlerts = _independentAlerts;
  }
  fetch('/api/standalone-alerts').then(function(r) { return r.json(); }).then(function(data) {
    if (Array.isArray(data)) window._sharedIndependentAlerts = data;
  }).catch(function() {});
}

// ── Sound row used by every alert editor (alarm card, timer card, notification row) ──
/**
 * "🔊 Sound" label + the shared sound picker, for one alert.
 * @param {string} category - alarm | timer | notification
 * @param {string} value - the alert's current sound id ('' = default)
 * @param {function} onChange - called with the new sound id
 * @param {boolean} [dimmed] - fade the row (disabled alert)
 */
function cwocBuildAlertSoundRow(category, value, onChange, dimmed) {
  var row = document.createElement('div');
  row.className = 'cwoc-alert-sound-row';
  if (dimmed) row.classList.add('cwoc-alert-sound-dimmed');
  var lbl = document.createElement('label');
  lbl.className = 'cwoc-alert-sound-label';
  lbl.textContent = '\uD83D\uDD0A Sound';
  row.appendChild(lbl);
  row.appendChild(cwocBuildSoundPicker({ category: category, value: value || '', onChange: onChange, ariaLabel: 'Alert sound' }));
  return row;
}
// ── Shared Alarm Card Builder ────────────────────────────────────────────────
// Used by both the chit editor (editor-alerts.js) and the independent alerts
// board (main-views-alarms.js) to render alarm cards with identical UI.
//
// opts:
//   alarm       — alarm data object { name, time, days, enabled, delete_after_dismiss }
//   onNameChange(name)   — called when name changes
//   onTimeChange(time24) — called when time changes (24h format "HH:MM")
//   onDaysChange(days)   — called when days array changes
//   onToggle()           — called when enabled toggled
//   onDelete()           — called when delete clicked
//   onSoundChange(soundId) — called when the alert sound changes (optional, omit to hide the sound picker)
//   onDeleteAfterDismissChange(val) — called when "delete after dismiss" changes (optional, omit to hide)
//   snoozeKey            — snooze registry key (optional, shows snooze bar if snoozed)
//   snoozeRegistry       — object mapping snoozeKey -> endTs (optional)
//   getSnoozeMs          — function returning snooze duration in ms (optional)
//   onSnoozeRestart(newEnd) — called when snooze is restarted (optional)
//   onSnoozeDismiss()    — called when snooze is cancelled (optional)

function cwocBuildAlarmCard(opts) {
  var alarm = opts.alarm;
  var wrap = document.createElement("div");
  wrap.className = "cwoc-alarm-card";
  if (!alarm.enabled) wrap.classList.add("cwoc-alarm-disabled");

  // Row 1: name, time, toggle, delete
  var row1 = document.createElement("div");
  row1.className = "cwoc-alarm-card-row";

  var nameInput = document.createElement("input");
  nameInput.type = "text";
  nameInput.value = alarm.name || "";
  nameInput.placeholder = "Alarm name";
  nameInput.className = "cwoc-alarm-name";
  if (!alarm.enabled) nameInput.style.opacity = "0.45";
  nameInput.addEventListener("input", function() { if (opts.onNameChange) opts.onNameChange(nameInput.value); });
  nameInput.addEventListener("change", function() { if (opts.onNameChange) opts.onNameChange(nameInput.value); });

  var timeInput = document.createElement("input");
  timeInput.type = "text";
  timeInput.className = "cwoc-alarm-time";
  timeInput.readOnly = true;
  timeInput.inputMode = "numeric";
  if (!alarm.enabled) timeInput.style.opacity = "0.45";

  // Format time for display using the global time format
  var _fmtTime = (typeof _fmtAlarmTime === 'function') ? _fmtAlarmTime : _sharedFmtTime;
  timeInput.value = _fmtTime(alarm.time || "") || "";

  var tf = (typeof _globalTimeFormat !== 'undefined') ? _globalTimeFormat
    : (typeof window._editorTimeFormat !== 'undefined') ? window._editorTimeFormat
    : (typeof window._sharedTimeFormat !== 'undefined') ? window._sharedTimeFormat
    : '24hour';
  timeInput.placeholder = (tf === '24hour') ? "HH:MM" : "H:MM AM";

  // Time picker integration
  timeInput.addEventListener("mousedown", function(e) { e.preventDefault(); });
  timeInput.addEventListener("click", function() {
    if (typeof cwocTimePicker === 'undefined') return;
    var raw24 = alarm.time || "12:00";
    var origVal = timeInput.value;
    timeInput.value = raw24;
    cwocTimePicker.open(timeInput);
    timeInput.addEventListener("change", function _onPickerDone() {
      timeInput.removeEventListener("change", _onPickerDone);
      var newVal = timeInput.value.trim();
      var match24 = newVal.match(/^(\d{1,2}):(\d{2})$/);
      if (match24) {
        var h = parseInt(match24[1]), m = parseInt(match24[2]);
        if (h >= 0 && h <= 23 && m >= 0 && m <= 59) {
          var parsed = String(h).padStart(2, '0') + ':' + String(m).padStart(2, '0');
          timeInput.value = _fmtTime(parsed);
          if (opts.onTimeChange) opts.onTimeChange(parsed);
          return;
        }
      }
      timeInput.value = origVal;
    }, { once: true });
  });

  var toggleBtn = document.createElement("button");
  toggleBtn.type = "button";
  toggleBtn.className = "cwoc-alarm-toggle";
  toggleBtn.textContent = alarm.enabled ? "On" : "Off";
  toggleBtn.onclick = function() { if (opts.onToggle) opts.onToggle(); };

  var delBtn = document.createElement("button");
  delBtn.type = "button";
  delBtn.className = "cwoc-alarm-del";
  delBtn.textContent = "\u274C";
  delBtn.onclick = function() { if (opts.onDelete) opts.onDelete(); };

  row1.appendChild(nameInput);
  row1.appendChild(timeInput);
  row1.appendChild(toggleBtn);
  row1.appendChild(delBtn);
  wrap.appendChild(row1);

  // Row 2: Days checkboxes
  var daysRow = document.createElement("div");
  daysRow.className = "cwoc-alarm-days";
  if (!alarm.enabled) daysRow.style.opacity = "0.45";
  var allDays = ["Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"];
  var wsd = (window._cwocSettings && window._cwocSettings.week_start_day !== undefined) ? parseInt(window._cwocSettings.week_start_day) || 0 : 0;
  for (var d = 0; d < 7; d++) {
    var day = allDays[(wsd + d) % 7];
    var lbl = document.createElement("label");
    lbl.className = "cwoc-alarm-day-label";
    var cb = document.createElement("input");
    cb.type = "checkbox";
    cb.value = day;
    cb.checked = (alarm.days || []).indexOf(day) !== -1;
    (function(dayVal, checkbox) {
      checkbox.addEventListener("change", function() {
        var days = (alarm.days || []).slice();
        if (checkbox.checked) { if (days.indexOf(dayVal) === -1) days.push(dayVal); }
        else { var i = days.indexOf(dayVal); if (i !== -1) days.splice(i, 1); }
        if (opts.onDaysChange) opts.onDaysChange(days);
      });
    })(day, cb);
    lbl.appendChild(cb);
    lbl.appendChild(document.createTextNode(day));
    daysRow.appendChild(lbl);
  }
  wrap.appendChild(daysRow);

  // Optional: Delete after dismissal checkbox (editor only)
  if (opts.onDeleteAfterDismissChange) {
    var dadRow = document.createElement("div");
    dadRow.className = "cwoc-alarm-dad-row";
    if (!alarm.enabled) dadRow.style.opacity = "0.45";
    var dadLbl = document.createElement("label");
    dadLbl.className = "cwoc-alarm-day-label";
    var dadCb = document.createElement("input");
    dadCb.type = "checkbox";
    dadCb.checked = !!alarm.delete_after_dismiss;
    dadCb.addEventListener("change", function() { opts.onDeleteAfterDismissChange(dadCb.checked); });
    dadLbl.appendChild(dadCb);
    dadLbl.appendChild(document.createTextNode("Delete chit after dismissal"));
    dadRow.appendChild(dadLbl);
    wrap.appendChild(dadRow);
  }

  // Optional: Snooze countdown bar
  if (opts.snoozeKey && opts.snoozeRegistry) {
    var snoozeEnd = opts.snoozeRegistry[opts.snoozeKey];
    if (snoozeEnd && Date.now() < snoozeEnd) {
      var snoozeBar = document.createElement("div");
      snoozeBar.className = "sa-timer-bar cwoc-alarm-snooze-bar";
      snoozeBar.style.cursor = "pointer";
      snoozeBar.title = "Click to restart snooze \xB7 Shift+click to cancel";
      var snoozeFill = document.createElement("div");
      snoozeFill.className = "sa-timer-bar-fill";
      snoozeFill.style.transition = "none";
      var snoozeText = document.createElement("div");
      snoozeText.className = "sa-timer-bar-text";
      snoozeText.style.fontSize = "1em";
      snoozeBar.appendChild(snoozeFill);
      snoozeBar.appendChild(snoozeText);
      wrap.appendChild(snoozeBar);

      var _snzMs = (opts.getSnoozeMs) ? opts.getSnoozeMs() : 300000;
      var _snEndLocal = snoozeEnd;
      var _snzInt = setInterval(function() {
        var remain = Math.max(0, _snEndLocal - Date.now());
        var secs = Math.ceil(remain / 1000);
        var pct = Math.max(0, (remain / _snzMs) * 100);
        snoozeFill.style.width = pct + '%';
        var m = Math.floor(secs / 60), s = secs % 60;
        snoozeText.textContent = '\uD83D\uDCA4 ' + m + ':' + String(s).padStart(2, '0');
        if (remain <= 0) { clearInterval(_snzInt); snoozeBar.remove(); }
      }, 200);

      snoozeBar.addEventListener("click", function(e) {
        if (e.shiftKey) {
          clearInterval(_snzInt);
          if (opts.onSnoozeDismiss) opts.onSnoozeDismiss();
          snoozeBar.remove();
        } else {
          var newEnd = Date.now() + _snzMs;
          _snEndLocal = newEnd;
          if (opts.onSnoozeRestart) opts.onSnoozeRestart(newEnd);
        }
      });

      // Long press on mobile = cancel snooze
      var _lpT = null;
      snoozeBar.addEventListener("touchstart", function() {
        _lpT = setTimeout(function() {
          clearInterval(_snzInt);
          if (opts.onSnoozeDismiss) opts.onSnoozeDismiss();
          snoozeBar.remove();
        }, 600);
      }, { passive: true });
      snoozeBar.addEventListener("touchend", function() { if (_lpT) { clearTimeout(_lpT); _lpT = null; } }, { passive: true });
      snoozeBar.addEventListener("touchmove", function() { if (_lpT) { clearTimeout(_lpT); _lpT = null; } }, { passive: true });
    }
  }

  return wrap;
}

// ── Bold alert modal (works on any page) ──
function _sharedShowAlertModal(opts) {
  document.body.style.overflow = 'hidden';
  document.body.style.touchAction = 'none';
  var overlay = document.createElement('div');
  overlay.style.cssText = 'position:fixed;top:0;left:0;width:100%;height:100%;background:rgba(0,0,0,0.7);z-index:100000;display:flex;justify-content:center;align-items:center;opacity:0;transition:opacity 0.3s ease;touch-action:none;user-select:none;';
  overlay.addEventListener('touchmove', function(e) { e.preventDefault(); }, { passive: false });
  overlay.addEventListener('wheel', function(e) { e.preventDefault(); }, { passive: false });

  var modal = document.createElement('div');
  modal.style.cssText = "background:url('/static/images/parchment.jpg') center/cover;background-color:#fff8e1;border:3px solid #8b4513;border-radius:12px;padding:0;width:90%;max-width:420px;box-shadow:0 8px 40px rgba(0,0,0,0.5),0 0 60px rgba(212,175,55,0.3);font-family:Lora, Georgia, serif;color:#3c2f2f;text-align:center;overflow:hidden;";
  var bar = document.createElement('div'); bar.style.cssText = 'width:100%;height:6px;background:#e8dcc8;overflow:hidden;';
  var barFill = document.createElement('div'); barFill.style.cssText = 'height:100%;width:100%;background:linear-gradient(90deg,#d4af37 0%,#c8965a 60%,#8b4513 100%);';
  bar.appendChild(barFill); modal.appendChild(bar);
  var iconEl = document.createElement('div'); iconEl.style.cssText = 'font-size:3em;margin:20px 0 8px;line-height:1;'; iconEl.textContent = opts.icon || '🔔'; modal.appendChild(iconEl);
  var titleEl = document.createElement('div'); titleEl.style.cssText = 'font-size:1.5em;font-weight:bold;color:#4a2c2a;margin:0 16px 6px;word-break:break-word;'; titleEl.textContent = opts.title || 'Alert'; modal.appendChild(titleEl);
  if (opts.subtitle) { var subEl = document.createElement('div'); subEl.style.cssText = 'font-size:1.1em;color:#6b4226;margin:0 16px 16px;opacity:0.85;'; subEl.textContent = opts.subtitle; modal.appendChild(subEl); }

  var btnRow = document.createElement('div'); btnRow.style.cssText = 'display:flex;gap:8px;padding:12px 16px 16px;flex-wrap:wrap;justify-content:center;';
  var btnStyle = "flex:1;min-width:100px;padding:10px 16px;font-size:1em;font-weight:bold;font-family:Lora, Georgia, serif;border:2px solid #8b5a2b;border-radius:6px;background:#fdf5e6;color:#4a2c2a;cursor:pointer;min-height:44px;";
  var btnPrimaryStyle = btnStyle + "background:#8b5a2b;color:#fff8e1;border-color:#5a3f2a;";

  // Navigation button — "Go to Chit" or "Go to Alerts"
  function _safeNavigate(url) {
    (async function() {
      // Check for unsaved changes on editor page
      if (typeof markEditorSaved === 'function' && typeof window._editorUnsaved !== 'undefined' && window._editorUnsaved) {
        if (!(await cwocConfirm('You have unsaved changes. Leave this page?', { title: 'Unsaved Changes', confirmLabel: 'Leave', danger: true }))) return;
      }
      // Check shared-page save system
      if (typeof CwocSaveSystem !== 'undefined' && CwocSaveSystem._instance && CwocSaveSystem._instance._dirty) {
        if (!(await cwocConfirm('You have unsaved changes. Leave this page?', { title: 'Unsaved Changes', confirmLabel: 'Leave', danger: true }))) return;
      }
      window.location.href = url;
    })();
  }

  if (opts.chitId) {
    var openBtn = document.createElement('button'); openBtn.style.cssText = btnStyle; openBtn.textContent = '📝 Go to Chit';
    openBtn.onclick = function() {
      cwocStopAllAlertSounds();
      _sharedDismissModal(overlay, opts);
      if (opts.triggerKey) _sharedPersistDismiss(opts.triggerKey);
      if (opts.snoozeKey) _sharedPersistDismiss(opts.snoozeKey);
      syncSend('alert_dismissed', { snoozeKey: opts.snoozeKey, triggerKey: opts.triggerKey });
      if (typeof cwocTabSyncAlertDismissed === 'function') cwocTabSyncAlertDismissed({ snoozeKey: opts.snoozeKey, triggerKey: opts.triggerKey });
      _safeNavigate('/editor?id=' + opts.chitId);
    };
    btnRow.appendChild(openBtn);
  } else {
    // Independent alert — navigate to the independent alerts view
    var goBtn = document.createElement('button'); goBtn.style.cssText = btnStyle; goBtn.textContent = '🛎️ Go to Alerts';
    goBtn.onclick = function() {
      cwocStopAllAlertSounds();
      _sharedDismissModal(overlay, opts);
      if (opts.triggerKey) _sharedPersistDismiss(opts.triggerKey);
      if (opts.snoozeKey) _sharedPersistDismiss(opts.snoozeKey);
      syncSend('alert_dismissed', { snoozeKey: opts.snoozeKey, triggerKey: opts.triggerKey });
      if (typeof cwocTabSyncAlertDismissed === 'function') cwocTabSyncAlertDismissed({ snoozeKey: opts.snoozeKey, triggerKey: opts.triggerKey });
      // Set the alarms view mode to independent and navigate to dashboard
      try { localStorage.setItem('cwoc_alarmsViewMode', 'independent'); } catch(e) {}
      _safeNavigate('/?tab=Alarms');
    };
    btnRow.appendChild(goBtn);
  }
  var dismissBtn = document.createElement('button'); dismissBtn.style.cssText = btnPrimaryStyle; dismissBtn.textContent = '✕ Dismiss';
  dismissBtn.onclick = function() {
    // Only a real dismiss runs onUserDismiss (e.g. "delete chit after dismissal")
    if (typeof opts.onUserDismiss === 'function') opts.onUserDismiss();
    cwocStopAllAlertSounds();
    // Also stop editor-specific audio
    _sharedDismissModal(overlay, opts);
    if (opts.triggerKey) _sharedPersistDismiss(opts.triggerKey);
    if (opts.snoozeKey) _sharedPersistDismiss(opts.snoozeKey);
    syncSend('alert_dismissed', { snoozeKey: opts.snoozeKey, triggerKey: opts.triggerKey });
    if (typeof cwocTabSyncAlertDismissed === 'function') cwocTabSyncAlertDismissed({ snoozeKey: opts.snoozeKey, triggerKey: opts.triggerKey });
  };
  btnRow.appendChild(dismissBtn);
  if (opts.showSnooze) {
    var snoozeBtn = document.createElement('button'); snoozeBtn.style.cssText = btnStyle; snoozeBtn.textContent = '💤 Snooze';
    snoozeBtn.onclick = function() {
      cwocStopAllAlertSounds();
      _sharedDismissModal(overlay, opts);
      if (opts.snoozeKey) {
        var untilTs = Date.now() + _sharedGetSnoozeMs();
        _sharedPersistSnooze(opts.snoozeKey, untilTs);
        if (opts.triggerKey) window._sharedAlarmTriggered.delete(opts.triggerKey);
        syncSend('alert_snoozed', { snoozeKey: opts.snoozeKey, triggerKey: opts.triggerKey, snoozeUntil: untilTs });
        if (typeof cwocTabSyncAlertSnoozed === 'function') cwocTabSyncAlertSnoozed({ snoozeKey: opts.snoozeKey, triggerKey: opts.triggerKey, snoozeUntil: untilTs });
      }
      // Re-render alarm containers to show snooze countdown bar
      setTimeout(function() {
        if (typeof renderAlarmsContainer === 'function') renderAlarmsContainer();
        if (typeof displayChits === 'function' && typeof currentTab !== 'undefined' && currentTab === 'Alarms') displayChits();
      }, 400);
    };
    btnRow.appendChild(snoozeBtn);
  }
  modal.appendChild(btnRow);
  overlay.appendChild(modal);
  overlay._snoozeKey = opts.snoozeKey; overlay._triggerKey = opts.triggerKey; overlay._shownAt = Date.now();
  overlay.setAttribute('data-cwoc-alert', 'true');
  document.body.appendChild(overlay);
  void overlay.offsetWidth;
  overlay.style.opacity = '1';

  // Block keyboard but allow ESC to dismiss and Tab for accessibility
  function _block(e) {
    if (e.key === 'Tab') return;
    if (e.key === 'Escape') {
      if (typeof opts.onUserDismiss === 'function') opts.onUserDismiss();
      e.preventDefault();
      e.stopImmediatePropagation();
      cwocStopAllAlertSounds();
      _sharedDismissModal(overlay, opts);
      if (opts.triggerKey) _sharedPersistDismiss(opts.triggerKey);
      if (opts.snoozeKey) _sharedPersistDismiss(opts.snoozeKey);
      syncSend('alert_dismissed', { snoozeKey: opts.snoozeKey, triggerKey: opts.triggerKey });
      if (typeof cwocTabSyncAlertDismissed === 'function') cwocTabSyncAlertDismissed({ snoozeKey: opts.snoozeKey, triggerKey: opts.triggerKey });
      return;
    }
    e.preventDefault(); e.stopImmediatePropagation();
  }
  document.addEventListener('keydown', _block, true);
  overlay._blockKeys = _block;

  // Try to unlock audio on click
  modal.addEventListener('click', function() {
    cwocSoundRetryBlocked();
  }, { once: true });

  return overlay;
}

function _sharedDismissModal(overlay, opts) {
  overlay.style.opacity = '0';
  if (overlay._blockKeys) document.removeEventListener('keydown', overlay._blockKeys, true);
  setTimeout(function() {
    if (overlay.parentNode) overlay.remove();
    if (!document.querySelector('[data-cwoc-alert]')) { document.body.style.overflow = ''; document.body.style.touchAction = ''; }
  }, 300);
}


// ── Browser notification ──
function _sharedBrowserNotif(title, body, chitId) {
  if (typeof Notification === 'undefined' || Notification.permission !== 'granted') return;
  var targetUrl = chitId
    ? '/frontend/html/editor.html?id=' + chitId
    : '/?tab=Alarms&view=independent';
  var opts = { body: body, icon: '/static/images/cwod_logo-favicon.png', tag: 'cwoc-' + (chitId || 'alert'), renotify: true, requireInteraction: true, silent: true, data: { url: targetUrl } };
  // Vibrate pattern for Android/mobile (200ms on, 100ms off, 200ms on, …)
  if ('vibrate' in navigator) opts.vibrate = [200, 100, 200, 100, 300];
  try {
    var n = new Notification(title, opts);
    n.onclick = function() { window.focus(); window.location.href = targetUrl; };
  } catch (e) {
    // Fallback: use service worker to show notification
    if ('serviceWorker' in navigator && navigator.serviceWorker.ready) {
      navigator.serviceWorker.ready.then(function(reg) {
        reg.showNotification(title, opts).catch(function() {});
      });
    }
  }
}

// ── Alarm chit options (moved from the dashboard's old, unused checker) ──

/** "Delete chit after dismissal" alarm option — runs only on a real Dismiss (button or ESC). */
function _sharedDeleteChitAfterDismiss(chitId) {
  console.log('[Alarms] Delete-after-dismiss: deleting chit ' + chitId);
  fetch('/api/chits/' + encodeURIComponent(chitId), { method: 'DELETE' })
    .then(function(r) {
      if (!r.ok) console.error('[Alarms] Delete after dismiss failed: HTTP ' + r.status + ' for chit ' + chitId);
      if (typeof fetchChits === 'function') fetchChits();
    })
    .catch(function(err) { console.error('[Alarms] Delete after dismiss failed for chit ' + chitId + ':', err); });
}

/**
 * "Delete past alarm chits" chit option: archive alarm-only chits (no dates, no
 * note) once all of today's enabled alarm times have passed. Runs in the leader
 * tab only (the checker returns early elsewhere) and at most once per chit per
 * page load, so several open tabs don't send the same request.
 */
function _sharedArchivePastAlarmChits(currentTime) {
  var opts = window._sharedChitOptions || {};
  if (!opts.delete_past_alarm_chits) return;
  window._sharedPastArchived = window._sharedPastArchived || new Set();
  window._sharedChits.forEach(function(chit) {
    if (!Array.isArray(chit.alerts) || chit.alerts.length === 0) return;
    if (chit.archived || chit.deleted || window._sharedPastArchived.has(chit.id)) return;
    if (chit.start_datetime || chit.due_datetime || chit.note) return; // alarm-only chits
    var alarms = chit.alerts.filter(function(a) { return a._type === 'alarm' && a.enabled && a.time; });
    if (alarms.length === 0) return;
    if (!alarms.every(function(a) { return a.time < currentTime; })) return;
    window._sharedPastArchived.add(chit.id);
    console.log('[Alarms] Archiving past alarm-only chit ' + chit.id);
    fetch('/api/chits/' + encodeURIComponent(chit.id), {
      method: 'PUT', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(Object.assign({}, chit, { archived: true }))
    }).then(function(r) {
      if (!r.ok) console.error('[Alarms] Archive past alarm chit failed: HTTP ' + r.status + ' for chit ' + chit.id);
    }).catch(function(err) { console.error('[Alarms] Archive past alarm chit failed for ' + chit.id + ':', err); });
  });
}

// ── Notification timing (shared by the dashboard and editor checkers) ────────
// One definition of when a chit notification fires, so the dashboard
// (_globalCheckNotifications) and the editor (_checkNotificationAlerts) agree.
// The Android app mirrors these rules in NotificationScheduler.notificationFireMillis.
//
// Standard notification alert:
//   { _type: 'notification', value, unit: 'minutes'|'hours'|'days'|'weeks',
//     atTarget, afterTarget, targetType: 'start'|'end'|'due'|'point'|'cycle',
//     only_if_undone, message, sound }
// Not timed here: unit 'weather' (forecast checks) and 'on_desktop' (fires on page open).

var CWOC_NOTIF_UNIT_MS = { minutes: 60000, hours: 3600000, days: 86400000, weeks: 604800000 };

/**
 * The standard "At point in time" reminder — exactly what the editor stores
 * for a notification set to "At" the chit's point in time. Quick Reminder
 * uses it so reminders are normal notification alerts.
 */
function cwocStandardReminderAlert(sound) {
  var alert = {
    _type: 'notification',
    value: 0,
    unit: 'minutes',
    atTarget: true,
    afterTarget: false,
    targetType: 'point',
    only_if_undone: true,
    message: ''
  };
  if (sound) alert.sound = sound;
  return alert;
}

/**
 * Read an alert in the standard shape. Quick Reminder used to save
 * { _type:'notification', time:'HH:MM', name, enabled } with no value/unit;
 * those are read as "At point in time" (the server also converts stored ones).
 */
function cwocNormalizeNotificationAlert(alert) {
  if (!alert || alert._type !== 'notification') return alert;
  var noOffset = (alert.value === undefined || alert.value === null || alert.value === '') && !alert.unit;
  if (alert.time && noOffset) {
    var normalized = Object.assign({}, alert, cwocStandardReminderAlert(alert.sound));
    if (alert.message) normalized.message = alert.message;
    return normalized;
  }
  return alert;
}

/**
 * Which date a notification counts from. An explicit targetType wins; otherwise
 * due (when only due is set), else start, else due, else point in time.
 * @param targets { start, end, due, point } date strings (any may be empty)
 * @returns { type, value } or null
 */
function _cwocNotifTarget(alert, targets) {
  var type = alert.targetType;
  if (!type) {
    if (targets.due && !targets.start) type = 'due';
    else if (targets.start) type = 'start';
    else if (targets.due) type = 'due';
    else type = 'point';
  }
  var value = null;
  if (type === 'end') value = targets.end || targets.start;
  else if (type === 'point') value = targets.point;
  else if (type === 'due') value = targets.due || targets.start;
  else value = targets.start || targets.due;
  return value ? { type: type, value: value } : null;
}

/**
 * When a notification fires, or null if it isn't a timed notification or has
 * no target date. "At" fires exactly at the target; Before/After apply the offset.
 * @param targets { start, end, due, point, cycleEnd (Date, habits) }
 */
function cwocNotificationFireTime(alert, targets) {
  var n = cwocNormalizeNotificationAlert(alert);
  if (!n || n._type !== 'notification') return null;
  if (!CWOC_NOTIF_UNIT_MS[n.unit]) return null; // weather, on_desktop, or malformed
  var offsetMs = 0;
  if (!n.atTarget) {
    var amount = Number(n.value);
    if (!isFinite(amount) || amount < 0) return null;
    offsetMs = amount * CWOC_NOTIF_UNIT_MS[n.unit];
  }
  var targetDate = null;
  if (n.targetType === 'cycle' && targets.cycleEnd) {
    targetDate = targets.cycleEnd;
  } else {
    // ('cycle' without a habit cycle end counts from start, as before)
    var target = _cwocNotifTarget(n, targets);
    if (!target) return null;
    targetDate = new Date(target.value);
  }
  if (!targetDate || isNaN(targetDate.getTime())) return null;
  if (n.atTarget) return targetDate;
  return new Date(targetDate.getTime() + (n.afterTarget ? offsetMs : -offsetMs));
}

/** "at point in time", "15 minutes before start", "will be missed within 2 hours". */
function cwocNotificationTimingLabel(alert, targets) {
  var n = cwocNormalizeNotificationAlert(alert);
  if (n.targetType === 'cycle') return 'will be missed within ' + n.value + ' ' + n.unit;
  var target = _cwocNotifTarget(n, targets || {});
  var type = target ? target.type : (n.targetType || 'start');
  var typeLabel = type === 'point' ? 'point in time' : type;
  if (n.atTarget) return 'at ' + typeLabel;
  return n.value + ' ' + n.unit + ' ' + (n.afterTarget ? 'after' : 'before') + ' ' + typeLabel;
}

// ── Chit notification checker — runs every 30 s on every page ───────────────
// Moved from the dashboard (main-alerts.js) so reminders fire on every page.
// Uses the shared timing rules above. Toast styles: css/shared/shared-alerts.css.

var _globalFiredNotifications = new Set();

/** Chits to check: the dashboard's live list when present, else the shared fetch. */
function _sharedNotifChits() {
  if (typeof chits !== 'undefined' && Array.isArray(chits) && chits.length) return chits;
  return Array.isArray(window._sharedChits) ? window._sharedChits : [];
}

/** The chit open in the editor (its own checker handles it), or null. */
function _sharedEditingChitId() {
  if (typeof _checkNotificationAlerts !== 'function') return null;
  return window.currentChitId || new URLSearchParams(window.location.search).get('id') || null;
}

/**
 * Show a persistent toast notification with chit title, Open, and Dismiss.
 * Open goes to the chit in the editor.
 */
function _showGlobalToast(emoji, label, chitTitle, chitId, onDismiss) {
  const toast = document.createElement("div");
  toast.className = "cwoc-notif-toast";
  const titleRow = document.createElement("div");
  titleRow.className = "cwoc-notif-toast-title";
  titleRow.textContent = `${emoji} ${chitTitle || "Alert"}`;
  const labelRow = document.createElement("div");
  labelRow.className = "cwoc-notif-toast-label";
  labelRow.textContent = label;
  const btnRow = document.createElement("div");
  btnRow.className = "cwoc-notif-toast-buttons";
  const openBtn = document.createElement("button");
  openBtn.className = "cwoc-notif-toast-btn cwoc-notif-toast-open";
  openBtn.textContent = chitTitle || "Open Chit";
  openBtn.onclick = () => { toast.remove(); if (onDismiss) onDismiss(); window.location.href = `/editor?id=${chitId}`; };
  const dismissBtn = document.createElement("button");
  dismissBtn.className = "cwoc-notif-toast-btn";
  dismissBtn.textContent = "Dismiss";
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

function _globalCheckNotifications() {
  const now = new Date();
  // The editor checks the chit it has open itself (with unsaved field values)
  const editingId = _sharedEditingChitId();
  _sharedNotifChits().forEach((chit) => {
    if (editingId && chit.id === editingId) return;
    if (!Array.isArray(chit.alerts)) return;
    chit.alerts.forEach((alert, alertIdx) => {
      if (alert._type !== "notification") return;

      // ── Weather notifications — check forecast against threshold ──
      if (alert.unit === "weather") {
        _globalCheckWeatherNotification(chit, alert, alertIdx);
        return;
      }

      // Only timed notifications (weather is above; on_desktop fires on page open)
      if (!CWOC_NOTIF_UNIT_MS[(cwocNormalizeNotificationAlert(alert) || {}).unit]) return;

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

      // Shared timing rules (shared-alarms.js): At / Before / After any of
      // start, end, due, point in time, or the habit cycle end
      const targets = {
        start: chit.start_datetime,
        end: chit.end_datetime,
        due: chit.due_datetime,
        point: chit.point_in_time,
        cycleEnd: (alert.targetType === "cycle" && chit.habit) ? _globalGetHabitCycleEnd(chit) : null
      };
      const fireAt = cwocNotificationFireTime(alert, targets);
      if (!fireAt) return;
      const diff = now - fireAt;

      // Fire if within 60 seconds past the fire time
      if (diff >= 0 && diff < 60000) {
        const key = `${chit.id}-notif-${alertIdx}-${fireAt.toISOString()}`;
        if (_globalFiredNotifications.has(key)) return;
        _globalFiredNotifications.add(key);

        const label = cwocNotificationTimingLabel(alert, targets);
        const toastTitle = alert.message ? `${chit.title} — ${alert.message}` : chit.title;
        _showGlobalToast("📢", label, toastTitle, chit.id, null);
        cwocPlayNotificationSound(alert.sound);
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

// ── The alarm checker — runs every second on every page ──
function _sharedCheckAlarms() {
  // Only the leader tab should fire alarms. Follower tabs receive alarm events
  // via BroadcastChannel from the leader (no duplicate ringing).
  if (typeof cwocTabSyncIsLeader === 'function' && !cwocTabSyncIsLeader()) return;

  var now = new Date();
  var hh = String(now.getHours()).padStart(2, '0');
  var mm = String(now.getMinutes()).padStart(2, '0');
  var currentTime = hh + ':' + mm;
  var days = ['Sun','Mon','Tue','Wed','Thu','Fri','Sat'];
  var currentDay = days[now.getDay()];
  var dateStr = now.toDateString();

  // Check chit alarms
  window._sharedChits.forEach(function(chit) {
    if (!Array.isArray(chit.alerts)) return;
    chit.alerts.forEach(function(alert, idx) {
      if (alert._type !== 'alarm' || !alert.enabled || !alert.time) return;
      var alertDays = alert.days && alert.days.length > 0 ? alert.days : [currentDay];
      if (alertDays.indexOf(currentDay) === -1) return;
      if (alert.time !== currentTime) return;
      var key = chit.id + '-' + idx + '-' + alert.time + '-' + dateStr;
      if (window._sharedAlarmTriggered.has(key)) return;
      var snoozeKey = chit.id + '-' + idx;
      if (window._sharedSnoozeRegistry[snoozeKey] && Date.now() < window._sharedSnoozeRegistry[snoozeKey]) return;
      window._sharedAlarmTriggered.add(key);
      _sharedPlayAlarm(alert.sound);
      _sharedShowAlertModal({ icon: '🔔', title: chit.title || 'Alarm', subtitle: _sharedFmtTime(alert.time) + (alert.name ? ' — ' + alert.name : ''), chitId: chit.id, onDismiss: _sharedStopAlarm, showSnooze: true, snoozeKey: snoozeKey, triggerKey: key,
        onUserDismiss: alert.delete_after_dismiss ? function() { _sharedDeleteChitAfterDismiss(chit.id); } : null });
      _sharedBrowserNotif('🔔 Alarm: ' + (chit.title || 'Alarm'), _sharedFmtTime(alert.time), chit.id);
      syncSend('alarm_fired', { title: chit.title, subtitle: _sharedFmtTime(alert.time), chitId: chit.id, snoozeKey: snoozeKey, triggerKey: key, sound: alert.sound || '' });
      if (typeof cwocTabSyncAlarmFired === 'function') {
        cwocTabSyncAlarmFired({ title: chit.title || 'Alarm', subtitle: _sharedFmtTime(alert.time) + (alert.name ? ' — ' + alert.name : ''), chitId: chit.id, snoozeKey: snoozeKey, triggerKey: key, sound: alert.sound || '' });
      }
    });
  });

  // Once a minute: archive alarm-only chits whose alarms have all passed (chit option)
  if (now.getSeconds() === 0) _sharedArchivePastAlarmChits(currentTime);
  // Check independent alarms
  window._sharedIndependentAlerts.forEach(function(ia) {
    var ad = ia.data || ia;
    if (ad._type !== 'alarm' || !ad.enabled || !ad.time) return;
    var alertDays = ad.days && ad.days.length > 0 ? ad.days : [currentDay];
    if (alertDays.indexOf(currentDay) === -1) return;
    if (ad.time !== currentTime) return;
    var key = 'ia-' + ia.id + '-' + ad.time + '-' + dateStr;
    if (window._sharedAlarmTriggered.has(key)) return;
    var snoozeKey = 'ia-' + ia.id;
    if (window._sharedSnoozeRegistry[snoozeKey] && Date.now() < window._sharedSnoozeRegistry[snoozeKey]) return;
    window._sharedAlarmTriggered.add(key);
    var name = ad.name || 'Independent Alarm';
    _sharedPlayAlarm(ad.sound);
    _sharedShowAlertModal({ icon: '🔔', title: name, subtitle: _sharedFmtTime(ad.time), onDismiss: _sharedStopAlarm, showSnooze: true, snoozeKey: snoozeKey, triggerKey: key });
    _sharedBrowserNotif('🔔 ' + name, _sharedFmtTime(ad.time));
    syncSend('alarm_fired', { title: name, subtitle: _sharedFmtTime(ad.time), snoozeKey: snoozeKey, triggerKey: key, sound: ad.sound || '' });
    if (typeof cwocTabSyncAlarmFired === 'function') {
      cwocTabSyncAlarmFired({ title: name, subtitle: _sharedFmtTime(ad.time), snoozeKey: snoozeKey, triggerKey: key, sound: ad.sound || '' });
    }
  });

  // Check expired snoozes
  Object.keys(window._sharedSnoozeRegistry).forEach(function(snoozeKey) {
    var until = window._sharedSnoozeRegistry[snoozeKey];
    if (!until || Date.now() < until) return;
    var refireKey = 'snooze-refire-' + snoozeKey + '-' + dateStr;
    if (window._sharedAlarmTriggered.has(refireKey)) return;
    window._sharedAlarmTriggered.add(refireKey);
    delete window._sharedSnoozeRegistry[snoozeKey];
    var name = 'Alarm', time = '', chitId = null, sound = '';
    if (snoozeKey.indexOf('ia-') === 0) {
      var iaId = snoozeKey.slice(3);
      var ia = window._sharedIndependentAlerts.find(function(a) { return a.id === iaId; });
      if (ia) { var ad = ia.data || ia; name = ad.name || 'Independent Alarm'; time = ad.time || ''; sound = ad.sound || ''; }
    } else {
      var parts = snoozeKey.split('-'); var cId = parts.slice(0,-1).join('-'); var aIdx = parseInt(parts[parts.length-1]);
      var chit = window._sharedChits.find(function(c) { return c.id === cId; });
      if (chit && Array.isArray(chit.alerts) && chit.alerts[aIdx]) { name = chit.title || 'Alarm'; time = chit.alerts[aIdx].time || ''; chitId = chit.id; sound = chit.alerts[aIdx].sound || ''; }
    }
    _sharedPlayAlarm(sound);
    _sharedShowAlertModal({ icon: '🔔', title: name, subtitle: _sharedFmtTime(time) + ' (snoozed)', chitId: chitId, onDismiss: _sharedStopAlarm, showSnooze: true, snoozeKey: snoozeKey, triggerKey: refireKey });
    _sharedBrowserNotif('🔔 ' + name, _sharedFmtTime(time));
    syncSend('alarm_fired', { title: name, subtitle: _sharedFmtTime(time) + ' (snoozed)', chitId: chitId, snoozeKey: snoozeKey, triggerKey: refireKey, sound: sound });
    if (typeof cwocTabSyncAlarmFired === 'function') {
      cwocTabSyncAlarmFired({ title: name, subtitle: _sharedFmtTime(time) + ' (snoozed)', chitId: chitId, snoozeKey: snoozeKey, triggerKey: refireKey, sound: sound });
    }
  });

  // Cleanup old keys
  window._sharedAlarmTriggered.forEach(function(key) {
    if (key.indexOf(dateStr) === -1 && key.indexOf('snooze-refire') === -1) window._sharedAlarmTriggered.delete(key);
  });
}

// ── Sync handlers for the shared alarm system ──
function _initSharedAlarmSync() {
  if (typeof syncOn !== 'function') return;

  syncOn('alarm_fired', function(msg) {
    if (msg.triggerKey && window._sharedAlarmTriggered.has(msg.triggerKey)) return;
    if (msg.triggerKey) window._sharedAlarmTriggered.add(msg.triggerKey);
    // Only the leader tab plays sound for cross-device sync messages
    if (typeof cwocTabSyncIsLeader === 'function' && cwocTabSyncIsLeader()) {
      _sharedPlayAlarm(msg.sound);
    }
    _sharedShowAlertModal({ icon: '🔔', title: msg.title || 'Alarm', subtitle: msg.subtitle || '', chitId: msg.chitId, onDismiss: _sharedStopAlarm, showSnooze: true, snoozeKey: msg.snoozeKey, triggerKey: msg.triggerKey });
    // If leader, broadcast to other local tabs (they show modal, no sound)
    if (typeof cwocTabSyncIsLeader === 'function' && cwocTabSyncIsLeader() && typeof cwocTabSyncAlarmFired === 'function') {
      cwocTabSyncAlarmFired({ title: msg.title || 'Alarm', subtitle: msg.subtitle || '', chitId: msg.chitId, snoozeKey: msg.snoozeKey, triggerKey: msg.triggerKey, sound: msg.sound || '' });
    }
  });

  syncOn('alert_dismissed', function(msg) {
    if (msg.triggerKey) window._sharedAlarmTriggered.add(msg.triggerKey);
    if (msg.snoozeKey) {
      window._sharedAlarmTriggered.add(msg.snoozeKey);
      // Clear snooze from registry so the bar disappears
      delete window._sharedSnoozeRegistry[msg.snoozeKey];
      if (typeof _snoozeRegistry !== 'undefined') delete _snoozeRegistry[msg.snoozeKey];
    }
    cwocStopAllAlertSounds();
    document.querySelectorAll('[data-cwoc-alert]').forEach(function(ov) {
      if (ov._snoozeKey === msg.snoozeKey || ov._triggerKey === msg.triggerKey) {
        if (ov._blockKeys) document.removeEventListener('keydown', ov._blockKeys, true);
        ov.remove();
      }
    });
    document.body.style.overflow = ''; document.body.style.touchAction = '';
    // Re-render to remove snooze bars
    setTimeout(function() {
      if (typeof renderAlarmsContainer === 'function') renderAlarmsContainer();
      if (typeof displayChits === 'function' && typeof currentTab !== 'undefined' && currentTab === 'Alarms') displayChits();
    }, 300);
  });

  syncOn('alert_snoozed', function(msg) {
    if (msg.snoozeKey && msg.snoozeUntil) window._sharedSnoozeRegistry[msg.snoozeKey] = msg.snoozeUntil;
    if (msg.triggerKey) window._sharedAlarmTriggered.delete(msg.triggerKey);
    cwocStopAllAlertSounds();
    document.querySelectorAll('[data-cwoc-alert]').forEach(function(ov) {
      if (ov._snoozeKey === msg.snoozeKey || ov._triggerKey === msg.triggerKey) {
        if (ov._blockKeys) document.removeEventListener('keydown', ov._blockKeys, true);
        ov.remove();
      }
    });
    document.body.style.overflow = ''; document.body.style.touchAction = '';
    // Re-render to show snooze countdown bar
    setTimeout(function() {
      if (typeof renderAlarmsContainer === 'function') renderAlarmsContainer();
      if (typeof displayChits === 'function' && typeof currentTab !== 'undefined' && currentTab === 'Alarms') displayChits();
    }, 400);
  });

  syncOn('timer_fired', function(msg) {
    _sharedPlayTimer(msg.sound);
    _sharedShowAlertModal({ icon: '⏱️', title: msg.timerName || 'Timer', subtitle: "Time's up!", chitId: msg.chitId || null, onDismiss: _sharedStopTimer, showSnooze: false });
  });

  syncOn('timer_dismissed', function(msg) {
    cwocStopAllAlertSounds();
    document.querySelectorAll('[data-cwoc-alert]').forEach(function(ov) {
      if (ov._blockKeys) document.removeEventListener('keydown', ov._blockKeys, true);
      ov.remove();
    });
    document.body.style.overflow = ''; document.body.style.touchAction = '';
  });

  // Data sync
  syncOn('alerts_changed', function() { _sharedFetchData(); });
  syncOn('chits_changed', function() { _sharedFetchData(); });
}

// ── Init the shared alarm system ──
function _initSharedAlarmSystem() {
  // Load settings
  getCachedSettings().then(function(s) {
    window._sharedTimeFormat = s.time_format || '24hour';
    window._sharedSnoozeLength = s.snooze_length || '5 minutes';
    var co = s.chit_options;
    if (typeof co === 'string') { try { co = JSON.parse(co); } catch (e) { co = {}; } }
    window._sharedChitOptions = co || {};
  }).catch(function(e) { console.error('[Alarms] Failed to load settings:', e); });

  // Load persisted state
  _sharedLoadAlertStates();

  // Fetch data
  _sharedFetchData();

  // Request notification permission
  if (typeof Notification !== 'undefined' && Notification.permission === 'default') {
    Notification.requestPermission();
  }

  // Start alarm checker (every second)
  if (!window._sharedAlarmInterval) {
    window._sharedAlarmInterval = setInterval(_sharedCheckAlarms, 1000);
  }

  // Periodic data refresh (every 30s)
  setInterval(function() { _sharedFetchData(); _sharedLoadAlertStates(); }, 30000);

  // Chit notification checker (every 30s) — first run once data has loaded
  if (!window._sharedNotifInterval) {
    window._sharedNotifInterval = setInterval(_globalCheckNotifications, 30000);
    setTimeout(_globalCheckNotifications, 3000);
  }

  // Init sync handlers
  _initSharedAlarmSync();
}


// ── Quick Alert Modal (! hotkey) ─────────────────────────────────────────────
// Opens a modal with R/A/T/S type picker, then shows a full inline editor
// for the selected alert type. Works on all pages.

function _openQuickAlertModal() {
  if (document.getElementById('cwoc-quick-alert-overlay')) return;

  var overlay = document.createElement('div');
  overlay.id = 'cwoc-quick-alert-overlay';
  overlay.style.cssText = 'position:fixed;top:0;left:0;width:100%;height:100%;background:rgba(0,0,0,0.5);z-index:99999;display:flex;align-items:center;justify-content:center;';
  overlay.addEventListener('click', function(e) {
    if (e.target === overlay) _closeQuickAlertModal();
  });

  var box = document.createElement('div');
  box.style.cssText = 'background:#fff8e1;border:2px solid #8b4513;border-radius:10px;padding:24px 32px;box-shadow:0 8px 32px rgba(0,0,0,0.4);font-family:Lora, Georgia, serif;min-width:260px;max-width:340px;text-align:center;color:#2b1e0f;';
  box.className = 'cwoc-quick-alert-box';

  var _optStyle = 'display:flex;align-items:center;gap:12px;padding:10px 14px;margin:4px 0;border:1px solid #e0d4b5;border-radius:6px;cursor:pointer;transition:background 0.15s;font-size:1.05em;';
  var _keyStyle = 'display:inline-flex;align-items:center;justify-content:center;min-width:2em;height:2em;background:#8b5a2b;color:#fff8e1;font-weight:bold;font-size:0.95em;border-radius:4px;border:1px solid #5a3f2a;flex-shrink:0;';
  var _btnStyle = 'padding:8px 24px;font-family:Lora, Georgia, serif;font-size:1em;background:#8b5a2b;color:#fff8e1;border:1px solid #5a3f2a;border-radius:4px;cursor:pointer;';

  box.innerHTML =
    '<h3 style="margin:0 0 12px;font-size:1.15em;color:#4a2c2a;">⚡ Quick Alert</h3>' +
    '<p style="margin:0 0 14px;font-size:0.9em;opacity:0.7;">Press a key or click to add:</p>' +
    '<div style="display:flex;flex-direction:column;gap:6px;">' +
      '<div class="cwoc-qa-opt" data-type="reminder" tabindex="0" style="' + _optStyle + '">' +
        '<span style="' + _keyStyle + '">R</span>' +
        '<span>📢 Reminder</span>' +
      '</div>' +
      '<div class="cwoc-qa-opt" data-type="alarm" tabindex="0" style="' + _optStyle + '">' +
        '<span style="' + _keyStyle + '">A</span>' +
        '<span>🔔 Alarm</span>' +
      '</div>' +
      '<div class="cwoc-qa-opt" data-type="timer" tabindex="0" style="' + _optStyle + '">' +
        '<span style="' + _keyStyle + '">T</span>' +
        '<span>⏱️ Timer</span>' +
      '</div>' +
      '<div class="cwoc-qa-opt" data-type="stopwatch" tabindex="0" style="' + _optStyle + '">' +
        '<span style="' + _keyStyle + '">S</span>' +
        '<span>⏲️ Stopwatch</span>' +
      '</div>' +
    '</div>' +
    '<div style="margin-top:14px;text-align:center;">' +
      '<button style="' + _btnStyle + '">Cancel</button>' +
    '</div>' +
    '<div style="margin-top:8px;font-size:0.75em;opacity:0.45;text-align:center;">ESC or click outside to close</div>';

  overlay.appendChild(box);
  document.body.appendChild(overlay);

  // Done button handler
  box.querySelector('button').addEventListener('click', function() {
    _closeQuickAlertModal();
  });

  // Hover effect for options
  var opts = box.querySelectorAll('.cwoc-qa-opt');
  for (var i = 0; i < opts.length; i++) {
    (function(opt) {
      opt.addEventListener('mouseenter', function() { opt.style.background = 'rgba(139,69,19,0.12)'; });
      opt.addEventListener('mouseleave', function() { opt.style.background = ''; });
      opt.addEventListener('click', function() {
        _quickAlertShowEditor(opt.getAttribute('data-type'));
      });
    })(opts[i]);
  }

  // Keyboard handler for the modal (capture phase so it fires before page handlers)
  function _qaKeyHandler(e) {
    if (e.key === 'Escape') {
      e.preventDefault();
      e.stopPropagation();
      _closeQuickAlertModal();
      return;
    }
    var k = e.key.toLowerCase();
    if (k === 'r') { e.preventDefault(); e.stopPropagation(); _quickAlertShowEditor('reminder'); }
    else if (k === 'a') { e.preventDefault(); e.stopPropagation(); _quickAlertShowEditor('alarm'); }
    else if (k === 't') { e.preventDefault(); e.stopPropagation(); _quickAlertShowEditor('timer'); }
    else if (k === 's') { e.preventDefault(); e.stopPropagation(); _quickAlertShowEditor('stopwatch'); }
  }
  overlay._keyHandler = _qaKeyHandler;
  document.addEventListener('keydown', _qaKeyHandler, true);
}

function _closeQuickAlertModal() {
  var overlay = document.getElementById('cwoc-quick-alert-overlay');
  if (!overlay) return;
  if (overlay._keyHandler) {
    document.removeEventListener('keydown', overlay._keyHandler, true);
  }
  overlay.remove();
}

/** Show the inline editor for the selected alert type inside the quick alert modal */
function _quickAlertShowEditor(type) {
  var overlay = document.getElementById('cwoc-quick-alert-overlay');
  if (!overlay) return;
  var box = overlay.querySelector('.cwoc-quick-alert-box');
  if (!box) return;
  if (overlay._keyHandler) { document.removeEventListener('keydown', overlay._keyHandler, true); overlay._keyHandler = null; }
  box.innerHTML = '';
  var labels = { reminder: '📢 Reminder', alarm: '🔔 Alarm', timer: '⏱️ Timer', stopwatch: '⏲️ Stopwatch' };
  var heading = document.createElement('h3');
  heading.style.cssText = 'margin:0 0 12px;font-size:1.15em;color:#4a2c2a;';
  heading.textContent = labels[type] || 'Alert';
  box.appendChild(heading);
  var formDiv = document.createElement('div');
  formDiv.style.cssText = 'display:flex;flex-direction:column;gap:8px;';
  if (type === 'reminder') {
    var titleInput = document.createElement('input');
    titleInput.type = 'text'; titleInput.placeholder = 'Reminder title';
    titleInput.style.cssText = 'width:100%;padding:6px 8px;font-family:inherit;font-size:0.95em;border:1px solid #8b5a2b;border-radius:4px;box-sizing:border-box;background:#f5e6cc;';
    formDiv.appendChild(titleInput);
    // Date input
    var dateRow = document.createElement('div');
    dateRow.style.cssText = 'display:flex;gap:6px;align-items:center;';
    var dateInput = document.createElement('input');
    dateInput.type = 'date';
    var today = new Date();
    dateInput.value = today.getFullYear() + '-' + String(today.getMonth()+1).padStart(2,'0') + '-' + String(today.getDate()).padStart(2,'0');
    dateInput.style.cssText = 'flex:1;padding:6px 8px;font-family:inherit;font-size:0.95em;border:1px solid #8b5a2b;border-radius:4px;background:#f5e6cc;';
    dateRow.appendChild(dateInput);
    formDiv.appendChild(dateRow);
    // Time input (uses cwocTimePicker)
    var now = new Date(); now.setMinutes(now.getMinutes() + 15);
    var defTime = String(now.getHours()).padStart(2,'0') + ':' + String(now.getMinutes()).padStart(2,'0');
    var timeInput = document.createElement('input');
    timeInput.type = 'text'; timeInput.value = defTime; timeInput.readOnly = true;
    timeInput.style.cssText = 'width:100%;padding:6px 8px;font-family:inherit;font-size:1.1em;font-weight:bold;border:1px solid #8b5a2b;border-radius:4px;box-sizing:border-box;background:#f5e6cc;cursor:pointer;text-align:center;';
    timeInput.addEventListener('mousedown', function(e) { e.preventDefault(); });
    timeInput.addEventListener('click', function() { if (typeof cwocTimePicker !== 'undefined') cwocTimePicker.open(timeInput); });
    formDiv.appendChild(timeInput);
    var reminderSound = '';
    formDiv.appendChild(cwocBuildAlertSoundRow('notification', '', function(id) { reminderSound = id; }));
    formDiv._getData = function() {
      return { _type: 'reminder', title: titleInput.value.trim(), date: dateInput.value, time: timeInput.value, sound: reminderSound };
    };
    setTimeout(function() { titleInput.focus(); }, 50);
  } else if (type === 'alarm') {
    var nameInput = document.createElement('input');
    nameInput.type = 'text'; nameInput.placeholder = 'Alarm name (optional)';
    nameInput.style.cssText = 'width:100%;padding:6px 8px;font-family:inherit;font-size:0.95em;border:1px solid #8b5a2b;border-radius:4px;box-sizing:border-box;background:#f5e6cc;';
    formDiv.appendChild(nameInput);
    var now = new Date(); now.setMinutes(now.getMinutes() + 1);
    var defTime = String(now.getHours()).padStart(2,'0') + ':' + String(now.getMinutes()).padStart(2,'0');
    var timeInput = document.createElement('input');
    timeInput.type = 'text'; timeInput.value = defTime; timeInput.readOnly = true;
    timeInput.style.cssText = 'width:100%;padding:6px 8px;font-family:inherit;font-size:1.1em;font-weight:bold;border:1px solid #8b5a2b;border-radius:4px;box-sizing:border-box;background:#f5e6cc;cursor:pointer;text-align:center;';
    timeInput.addEventListener('mousedown', function(e) { e.preventDefault(); });
    timeInput.addEventListener('click', function() { if (typeof cwocTimePicker !== 'undefined') cwocTimePicker.open(timeInput); });
    formDiv.appendChild(timeInput);
    var daysDiv = document.createElement('div');
    daysDiv.style.cssText = 'display:flex;gap:6px;flex-wrap:wrap;font-size:0.9em;';
    var allDays = ['Sun','Mon','Tue','Wed','Thu','Fri','Sat'];
    var today = allDays[new Date().getDay()];
    allDays.forEach(function(day) {
      var lbl = document.createElement('label');
      lbl.style.cssText = 'display:flex;align-items:center;gap:2px;cursor:pointer;';
      var cb = document.createElement('input'); cb.type = 'checkbox'; cb.value = day; cb.checked = (day === today);
      lbl.appendChild(cb); lbl.appendChild(document.createTextNode(day)); daysDiv.appendChild(lbl);
    });
    formDiv.appendChild(daysDiv);
    var alarmSound = '';
    formDiv.appendChild(cwocBuildAlertSoundRow('alarm', '', function(id) { alarmSound = id; }));
    formDiv._getData = function() {
      var days = []; daysDiv.querySelectorAll('input:checked').forEach(function(cb) { days.push(cb.value); });
      return { _type: 'alarm', name: nameInput.value.trim(), time: timeInput.value, days: days, enabled: true, sound: alarmSound };
    };
    setTimeout(function() { if (typeof cwocTimePicker !== 'undefined') cwocTimePicker.open(timeInput); }, 100);
  } else if (type === 'timer') {
    var nameInput = document.createElement('input');
    nameInput.type = 'text'; nameInput.placeholder = 'Timer name (optional)';
    nameInput.style.cssText = 'width:100%;padding:6px 8px;font-family:inherit;font-size:0.95em;border:1px solid #8b5a2b;border-radius:4px;box-sizing:border-box;background:#f5e6cc;';
    formDiv.appendChild(nameInput);
    var durRow = document.createElement('div');
    durRow.style.cssText = 'display:flex;align-items:center;gap:4px;justify-content:center;';
    var hInput = document.createElement('input'); hInput.type = 'number'; hInput.min = '0'; hInput.placeholder = 'HH'; hInput.value = '0';
    hInput.style.cssText = 'width:55px;padding:6px 4px;font-family:inherit;font-size:1.1em;text-align:center;border:1px solid #8b5a2b;border-radius:4px;background:#f5e6cc;';
    var mInput = document.createElement('input'); mInput.type = 'number'; mInput.min = '0'; mInput.max = '59'; mInput.placeholder = 'MM'; mInput.value = '5';
    mInput.style.cssText = hInput.style.cssText;
    var sInput = document.createElement('input'); sInput.type = 'number'; sInput.min = '0'; sInput.max = '59'; sInput.placeholder = 'SS'; sInput.value = '0';
    sInput.style.cssText = hInput.style.cssText;
    durRow.appendChild(hInput); durRow.appendChild(document.createTextNode(':')); durRow.appendChild(mInput);
    durRow.appendChild(document.createTextNode(':')); durRow.appendChild(sInput); formDiv.appendChild(durRow);
    var loopLbl = document.createElement('label');
    loopLbl.style.cssText = 'display:flex;align-items:center;gap:4px;font-size:0.9em;cursor:pointer;';
    var loopCb = document.createElement('input'); loopCb.type = 'checkbox';
    loopLbl.appendChild(loopCb); loopLbl.appendChild(document.createTextNode('🔁 Loop when done')); formDiv.appendChild(loopLbl);
    var timerSound = '';
    formDiv.appendChild(cwocBuildAlertSoundRow('timer', '', function(id) { timerSound = id; }));
    formDiv._getData = function() {
      var total = (parseInt(hInput.value)||0)*3600 + (parseInt(mInput.value)||0)*60 + (parseInt(sInput.value)||0);
      return { _type: 'timer', name: nameInput.value.trim(), totalSeconds: total, loop: loopCb.checked, sound: timerSound };
    };
    setTimeout(function() { mInput.focus(); mInput.select(); }, 50);
  } else if (type === 'stopwatch') {
    var nameInput = document.createElement('input');
    nameInput.type = 'text'; nameInput.placeholder = 'Stopwatch name (optional)';
    nameInput.style.cssText = 'width:100%;padding:6px 8px;font-family:inherit;font-size:0.95em;border:1px solid #8b5a2b;border-radius:4px;box-sizing:border-box;background:#f5e6cc;';
    formDiv.appendChild(nameInput);
    var note = document.createElement('div'); note.style.cssText = 'font-size:0.85em;opacity:0.6;text-align:center;';
    note.textContent = 'Stopwatch will start automatically'; formDiv.appendChild(note);
    formDiv._getData = function() { return { _type: 'stopwatch', name: nameInput.value.trim() }; };
    setTimeout(function() { nameInput.focus(); }, 50);
  }
  box.appendChild(formDiv);
  var btnRow = document.createElement('div');
  btnRow.style.cssText = 'display:flex;gap:8px;justify-content:center;margin-top:14px;';
  var _qaBtnPrimary = 'padding:8px 14px;cursor:pointer;font-size:0.95em;font-weight:bold;font-family:Lora, Georgia, serif;background:#8b5a2b;color:#fff8e1;border:1px solid #5a3f2a;border-radius:4px;white-space:nowrap;';
  var _qaBtnSecondary = 'padding:8px 14px;cursor:pointer;font-size:0.95em;font-family:Lora, Georgia, serif;background:#fdf5e6;color:#4a2c2a;border:1px solid #8b5a2b;border-radius:4px;white-space:nowrap;';

  var saveBtn = document.createElement('button');
  saveBtn.textContent = '✓ Create'; saveBtn.title = 'Enter'; saveBtn.style.cssText = _qaBtnPrimary;
  saveBtn.onclick = function() { _quickAlertSave(type, formDiv._getData(), false); };
  btnRow.appendChild(saveBtn);

  // Add "Create & Start" button for timers
  if (type === 'timer') {
    var startBtn = document.createElement('button');
    startBtn.textContent = '▶ Create & Start'; startBtn.title = 'Ctrl+Enter'; startBtn.style.cssText = _qaBtnPrimary + 'background:#2e7d32;border-color:#1b5e20;';
    startBtn.onclick = function() { _quickAlertSave(type, formDiv._getData(), false, true); };
    btnRow.appendChild(startBtn);
  }

  var saveViewBtn = document.createElement('button');
  saveViewBtn.textContent = '✓ Create & View'; saveViewBtn.title = 'Shift+Enter'; saveViewBtn.style.cssText = _qaBtnSecondary + 'font-weight:bold;';
  saveViewBtn.onclick = function() { _quickAlertSave(type, formDiv._getData(), true); };
  btnRow.appendChild(saveViewBtn);

  var cancelBtn = document.createElement('button');
  cancelBtn.textContent = 'Cancel'; cancelBtn.title = 'Escape'; cancelBtn.style.cssText = _qaBtnSecondary;
  cancelBtn.onclick = function() { _closeQuickAlertModal(); };
  btnRow.appendChild(cancelBtn);
  box.appendChild(btnRow);
  function _editorKeyHandler(e) {
    // A name prompt (sound upload) is on top: let it handle its own keys
    if (document.querySelector('.cwoc-prompt-modal-overlay')) return;
    if (e.key === 'Escape') { e.preventDefault(); e.stopPropagation(); _closeQuickAlertModal(); }
    else if (e.key === 'Enter') {
      var tag = (document.activeElement?.tagName || '').toLowerCase();
      if (tag !== 'textarea') {
        e.preventDefault(); e.stopPropagation();
        if (type === 'timer' && (e.ctrlKey || e.metaKey)) {
          _quickAlertSave(type, formDiv._getData(), false, true);
        } else {
          _quickAlertSave(type, formDiv._getData(), e.shiftKey);
        }
      }
    }
  }
  overlay._keyHandler = _editorKeyHandler;
  document.addEventListener('keydown', _editorKeyHandler, true);
}

function _quickAlertAddToChit() { /* deprecated — now handled by _quickAlertSave */ }
function _quickAlertAddIndependent() { /* deprecated */ }
function _quickAlertAddIndependentDashboard() { /* deprecated */ }

/** Save the alert from the quick alert editor — context-aware */
function _quickAlertSave(type, data, andView, autoStart) {
  // Handle reminder type separately — creates a chit, not an independent alert
  if (type === 'reminder') {
    _quickReminderSave(data, andView);
    return;
  }
  var isEditor = !!document.getElementById('mainEditor');
  if (isEditor) {
    if (!window._alertsData) window._alertsData = { alarms: [], timers: [], stopwatches: [], notifications: [] };
    var alertsSection = document.getElementById('alertsSection');
    var alertsContent = document.getElementById('alertsContent');
    if (alertsSection && alertsSection.classList.contains('collapsed')) {
      alertsSection.classList.remove('collapsed');
      if (alertsContent) alertsContent.style.display = '';
      var zIcon = alertsSection.querySelector('.zone-toggle-icon');
      if (zIcon) zIcon.textContent = '🔼';
      alertsSection.querySelectorAll('.zone-button').forEach(function(b) { b.style.display = ''; });
    }
    if (type === 'alarm') {
      window._alertsData.alarms.push(data);
      if (typeof renderAlarmsContainer === 'function') renderAlarmsContainer();
    } else if (type === 'timer') {
      window._alertsData.timers.push(data);
      var tIdx = window._alertsData.timers.length - 1;
      if (!window._timerRuntime) window._timerRuntime = {};
      window._timerRuntime[tIdx] = { remaining: data.totalSeconds, intervalId: null, running: false };
      if (typeof renderTimersContainer === 'function') renderTimersContainer();
      // Auto-start the timer if requested
      if (autoStart && data.totalSeconds > 0) {
        setTimeout(function() {
          var startBtn = document.getElementById('timer-startstop-' + tIdx);
          if (startBtn) startBtn.click();
        }, 100);
      }
    } else if (type === 'stopwatch') {
      var swIdx = window._alertsData.stopwatches.length;
      window._alertsData.stopwatches.push(data);
      if (!window._swRuntime) window._swRuntime = {};
      window._swRuntime[swIdx] = { running: false, elapsed: 0, intervalId: null, laps: [] };
      var swRt = window._swRuntime[swIdx]; var swStart = Date.now();
      swRt.intervalId = setInterval(function() { swRt.elapsed = Date.now() - swStart; var swD = document.getElementById('sw-display-' + swIdx); if (swD && typeof _swFmt === 'function') swD.textContent = _swFmt(swRt.elapsed); }, 50);
      swRt.running = true;
      if (typeof renderStopwatchesContainer === 'function') renderStopwatchesContainer();
      setTimeout(function() { var swBtn = document.getElementById('sw-startstop-' + swIdx); if (swBtn) swBtn.textContent = '⏸ Pause'; }, 50);
    }
    if (typeof setSaveButtonUnsaved === 'function') setSaveButtonUnsaved();
    _closeQuickAlertModal();
    if (alertsSection) alertsSection.scrollIntoView({ behavior: 'smooth', block: 'center' });
  } else if (typeof _createIndependentAlert === 'function') {
    _createIndependentAlert(data).then(function(created) {
      if (type === 'stopwatch' && created && created.id && typeof _saSwRuntime !== 'undefined') {
        if (!_saSwRuntime[created.id]) _saSwRuntime[created.id] = { running: false, elapsed: 0, intervalId: null, laps: [] };
        var saRt = _saSwRuntime[created.id]; var saMs = Date.now();
        saRt.intervalId = setInterval(function() { saRt.elapsed = Date.now() - saMs; var saD = document.getElementById('sa-sw-display-' + created.id); if (saD) saD.textContent = _saSwFmt(saRt.elapsed); }, 50);
        saRt.running = true;
      }
      // Auto-start timer if requested
      if (type === 'timer' && autoStart && created && created.id) {
        setTimeout(function() {
          var startBtn = document.getElementById('sa-timer-startstop-' + created.id);
          if (startBtn) startBtn.click();
        }, 200);
      }
      if (andView) {
        _quickAlertJumpToIndependent();
      } else {
        _closeQuickAlertModal();
      }
    });
  } else {
    fetch('/api/standalone-alerts', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(data) })
    .then(function(r) { if (!r.ok) throw new Error('Failed'); return r.json(); })
    .then(function() {
      _closeQuickAlertModal();
      if (andView || (type === 'timer' && autoStart)) {
        // Store desired tab in localStorage so dashboard picks it up on load
        try { localStorage.setItem('cwoc_jump_tab', 'Alarms'); localStorage.setItem('cwoc_jump_alarms_mode', 'independent'); } catch(e) {}
        window.location.href = '/';
      } else {
        _showQuickAlertToast(type);
      }
      if (typeof syncSend === 'function') syncSend('alerts_changed', {});
    })
    .catch(function(e) { console.error('Quick alert creation failed:', e); });
  }
}

/** Save a quick reminder — creates a chit with point_in_time and notification alert */
function _quickReminderSave(data, andView) {
  if (!data.title) {
    // Focus the title input if empty
    var overlay = document.getElementById('cwoc-quick-alert-overlay');
    if (overlay) {
      var titleEl = overlay.querySelector('input[type="text"]');
      if (titleEl) { titleEl.focus(); titleEl.style.borderColor = '#c0392b'; }
    }
    return;
  }
  // Build the point_in_time ISO string from date + time
  var pitDate = data.date; // YYYY-MM-DD
  var pitTime = data.time; // HH:MM
  if (!pitDate || !pitTime) { return; }
  var pointInTime = pitDate + 'T' + pitTime + ':00';

  // A standard "At point in time" notification — the same alert the editor saves
  var alertEntry = cwocStandardReminderAlert(data.sound || '');

  var chitPayload = {
    title: data.title,
    point_in_time: pointInTime,
    notification: true,
    alerts: [alertEntry]
  };

  fetch('/api/chits', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(chitPayload)
  })
  .then(function(r) { if (!r.ok) throw new Error('Failed to create reminder'); return r.json(); })
  .then(function(created) {
    _closeQuickAlertModal();
    if (andView && created && created.id) {
      window.location.href = '/frontend/html/editor.html?id=' + created.id;
    } else {
      _showQuickAlertToast('reminder');
    }
    if (typeof syncSend === 'function') syncSend('chit_updated', {});
    if (typeof fetchChits === 'function') fetchChits();
    else if (typeof displayChits === 'function') displayChits();
  })
  .catch(function(e) { console.error('Quick reminder creation failed:', e); });
}

function _quickAlertJumpToIndependent() {
  _closeQuickAlertModal();
  if (typeof _setAlarmsMode === 'function') {
    _setAlarmsMode('independent');
  } else if (typeof _alarmsViewMode !== 'undefined') {
    _alarmsViewMode = 'independent';
    localStorage.setItem('cwoc_alarmsViewMode', 'independent');
    if (typeof displayChits === 'function') displayChits();
  }
  if (typeof filterChits === 'function' && typeof currentTab !== 'undefined' && currentTab !== 'Alarms') {
    filterChits('Alarms');
  }
}

function _showQuickAlertToast(type) {
  var labels = { reminder: '📢 Reminder', alarm: '🔔 Alarm', timer: '⏱️ Timer', stopwatch: '⏲️ Stopwatch' };
  var toast = document.createElement('div');
  toast.style.cssText = 'position:fixed;top:20px;right:20px;z-index:99999;background:#fff8e1;border:2px solid #8b4513;border-radius:8px;padding:10px 18px;box-shadow:0 4px 16px rgba(0,0,0,0.3);font-family:Lora, Georgia, serif;font-size:0.95em;color:#4a2c2a;display:flex;align-items:center;gap:10px;';
  toast.appendChild(document.createTextNode((labels[type] || 'Alert') + ' created '));
  var viewLink = document.createElement('a');
  viewLink.textContent = 'View →';
  viewLink.href = (type === 'reminder') ? '/' : '/?tab=Alarms&view=independent';
  viewLink.style.cssText = 'color:#6b4226;font-weight:bold;text-decoration:underline;'; toast.appendChild(viewLink);
  document.body.appendChild(toast);
  setTimeout(function() { toast.style.opacity = '0'; toast.style.transition = 'opacity 0.3s'; }, 3000);
  setTimeout(function() { toast.remove(); }, 3300);
}

// ── Global Hotkey Listener (shared across ALL pages) ─────────────────────────
// This runs on every page that loads shared.js — dashboard, editor, settings, etc.
// Handles: ! (quick alert), ` (sidebar toggle, dashboard only), ~ (topbar toggle, dashboard only)

function _initSharedHotkeys() {
  document.addEventListener('keydown', function(e) {
    // Skip if inside a text input
    var el = document.activeElement;
    var tag = el ? (el.tagName || '').toLowerCase() : '';
    var inputType = el ? (el.type || '').toLowerCase() : '';
    var isTextInput = (tag === 'input' && inputType !== 'checkbox' && inputType !== 'radio')
      || tag === 'textarea' || tag === 'select'
      || (el && el.isContentEditable);
    if (isTextInput) return;

    // Skip if modifier keys (except Shift, which is needed for ! and ~)
    if (e.ctrlKey || e.metaKey || e.altKey) return;

    // Skip if the quick alert modal is already open (it has its own capture handler)
    if (document.getElementById('cwoc-quick-alert-overlay')) return;

    var key = e.key;

    // ── ! = Quick Alert modal (works on ALL pages) ──
    if (key === '!') {
      e.preventDefault();
      _openQuickAlertModal();
      return;
    }

    // ── Dashboard-only hotkeys (check for sidebar element) ──
    var sidebar = document.getElementById('sidebar');
    if (!sidebar) return; // Not on dashboard — skip ` and ~

    // Skip if dashboard has its own hotkey mode active
    if (typeof _hotkeyMode !== 'undefined' && _hotkeyMode) return;

    // ── ` = Toggle sidebar ──
    if (key === '`' && !e.shiftKey) {
      e.preventDefault();
      if (typeof toggleSidebar === 'function') toggleSidebar();
      return;
    }

    // ── ~ = Toggle topbar ──
    if (key === '~') {
      e.preventDefault();
      if (typeof _toggleTopbar === 'function') _toggleTopbar();
      return;
    }
  });
}
