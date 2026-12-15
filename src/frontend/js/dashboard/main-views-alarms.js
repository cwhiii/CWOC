/**
 * main-views-alarms.js — Alarms view + Independent Alerts board.
 *
 * Contains:
 *   - displayAlarmsView (chits with alerts)
 *   - _displayIndependentAlertsBoard (standalone alarms/timers/stopwatches)
 *   - _setAlarmsMode (list/independent toggle)
 *   - Independent alerts CRUD (_fetchIndependentAlerts, _createIndependentAlert, etc.)
 *   - Card builders (_buildSaAlarmCard, _buildSaTimerCard, _buildSaStopwatchCard)
 *   - Timer/stopwatch runtime state and formatters
 *
 * Depends on: main-views.js (shared helpers), shared.js, main.js globals
 */

// ── Alarms View Mode (Chits list vs Independent board) ───────────────────────
let _alarmsViewMode = localStorage.getItem('cwoc_alarmsViewMode') || 'independent'; // 'list' | 'independent'
let _independentAlerts = []; // cached independent alerts from API
let _saTimerRuntime = {}; // independent timer runtime state
let _saSwRuntime = {}; // independent stopwatch runtime state


function _setAlarmsMode(mode) {
  _alarmsViewMode = mode;
  localStorage.setItem('cwoc_alarmsViewMode', mode);
  _updateUrlHash();
  const listBtn = document.getElementById('alarms-mode-list');
  const indBtn = document.getElementById('alarms-mode-independent');
  const notifBtn = document.getElementById('alarms-mode-notifications');
  const remBtn = document.getElementById('alarms-mode-reminders');
  if (listBtn) { listBtn.style.background = mode === 'list' ? 'ivory' : ''; listBtn.style.color = mode === 'list' ? '#3b1f0a' : ''; }
  if (indBtn) { indBtn.style.background = mode === 'independent' ? 'ivory' : ''; indBtn.style.color = mode === 'independent' ? '#3b1f0a' : ''; }
  if (notifBtn) { notifBtn.style.background = mode === 'notifications' ? 'ivory' : ''; notifBtn.style.color = mode === 'notifications' ? '#3b1f0a' : ''; }
  if (remBtn) { remBtn.style.background = mode === 'reminders' ? 'ivory' : ''; remBtn.style.color = mode === 'reminders' ? '#3b1f0a' : ''; }
  // Entering/leaving the Independent board switches the sort context and options
  if (typeof _restoreSortForContext === 'function') _restoreSortForContext();
  if (mode === 'independent') {
    _fetchIndependentAlerts().then(() => displayChits());
  } else {
    displayChits();
  }
}

async function _fetchIndependentAlerts() {
  if (!cwocIsServerReachable()) return;
  try {
    const resp = await fetch('/api/standalone-alerts');
    if (!resp.ok) throw new Error('Failed to fetch independent alerts');
    cwocNetSuccess();
    const pendingDeletes = window._cwocPendingAlertDeletes || {};
    _independentAlerts = (await resp.json()).filter(a => !pendingDeletes[a.id]);
  } catch (e) {
    cwocNetFail();
    if (e.message && e.message.indexOf('NetworkError') === -1) {
      console.error('Error fetching independent alerts:', e);
    }
    _independentAlerts = [];
  }
}

async function _createIndependentAlert(alertData) {
  try {
    const resp = await fetch('/api/standalone-alerts', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(alertData),
    });
    if (!resp.ok) {
      const body = await resp.text().catch(() => '');
      throw new Error(`HTTP ${resp.status} ${body}`);
    }
    const created = await resp.json();
    // New alerts go to the very top: put the id first in the column's saved manual order
    const type = alertData._type;
    if (created && created.id && type) {
      const order = _independentManualOrder(type);
      if (order.length > 0 && typeof saveManualOrder === 'function') {
        saveManualOrder(_saOrderKey(type), [created.id].concat(order.filter(x => String(x) !== String(created.id))));
      }
    }
    await _fetchIndependentAlerts();
    displayChits();
    if (created && created.id) {
      const card = _scrollIndependentCardIntoView(created.id);
      // New alarm: go straight to choosing its time; new timer: to its duration
      if (type === 'alarm' && card) cwocOpenAlarmTimePicker(card);
      if (type === 'timer' && card) cwocFocusTimerDuration(card);
    }
    syncSend('alerts_changed', {});
    return created;
  } catch (e) {
    console.error('[IndependentAlerts] Create failed', { type: alertData && alertData._type, error: e.message, stack: e.stack });
    cwocToast('Could not create the alert.', 'error');
  }
}

/** Scroll the board (up, if needed) so a just-created card is visible. */
function _scrollIndependentCardIntoView(id) {
  const card = document.querySelector('.independent-alerts-board [data-alert-id="' + CSS.escape(String(id)) + '"]');
  if (!card) {
    console.error('[IndependentAlerts] New card not found to scroll to', { id: id });
    return null;
  }
  card.scrollIntoView({ block: 'nearest', behavior: 'smooth' });
  return card;
}

async function _updateIndependentAlert(id, alertData) {
  try {
    const resp = await fetch(`/api/standalone-alerts/${id}`, {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(alertData),
    });
    if (!resp.ok) {
      const body = await resp.text().catch(() => '');
      throw new Error(`HTTP ${resp.status} ${body}`);
    }
    await _fetchIndependentAlerts();
    _renderIndependentBoardWhenIdle();
    syncSend('alerts_changed', {});
  } catch (e) {
    console.error('[IndependentAlerts] Update failed', { id: id, error: e.message, stack: e.stack });
  }
}

/**
 * Re-render after a save, but never while the user is typing in one of the
 * board's fields: re-rendering replaces the field, focus drops to the page,
 * and the next keystrokes would fire dashboard hotkeys. Waits for focus to leave.
 */
function _renderIndependentBoardWhenIdle() {
  const el = document.activeElement;
  const tag = el ? (el.tagName || '').toLowerCase() : '';
  const typing = el && (tag === 'textarea' || el.isContentEditable
    || (tag === 'input' && !['checkbox', 'radio', 'button'].includes((el.type || '').toLowerCase())));
  if (!typing || !el.closest('.sa-board, .sa-column, .cwoc-alarm-card, .sa-card')) {
    displayChits();
    return;
  }
  if (el._cwocRenderDeferred) return;
  el._cwocRenderDeferred = true;
  el.addEventListener('blur', function() {
    el._cwocRenderDeferred = false;
    // Let focus settle first: if it moved into another board field, keep waiting
    setTimeout(_renderIndependentBoardWhenIdle, 0);
  }, { once: true });
}

// ── Delete with undo ─────────────────────────────────────────────────────────
// Deleting hides the alert at once and shows the standard undo toast
// (cwocUndoToast). The server delete runs when the toast expires — or right
// away if the page is closed first (pagehide flush with keepalive). While a
// delete is pending, refreshes and the shared alarm checker skip the alert.
window._cwocPendingAlertDeletes = window._cwocPendingAlertDeletes || {};
const _IA_KIND_LABELS = { alarm: 'alarm', timer: 'timer', stopwatch: 'stopwatch' };

function _deleteIndependentAlert(id) {
  const idx = _independentAlerts.findIndex(a => a.id === id);
  if (idx === -1) {
    console.error('[IndependentAlerts] Delete: alert not found', { id: id });
    return;
  }
  const removed = _independentAlerts[idx];
  // Pause a running timer/stopwatch so it can't fire while hidden (undo restores it paused)
  const rt = removed._type === 'timer' ? _saTimerRuntime[id] : removed._type === 'stopwatch' ? _saSwRuntime[id] : null;
  if (rt) { clearInterval(rt.intervalId); rt.intervalId = null; rt.running = false; }
  _independentAlerts.splice(idx, 1);
  window._cwocPendingAlertDeletes[id] = true;
  displayChits();

  const data = removed.data || removed;
  const name = removed.name || data.name || '';
  const kind = _IA_KIND_LABELS[removed._type] || 'alert';
  cwocUndoToast('Deleted ' + kind + (name ? ' \u201C' + _escHtml(name) + '\u201D' : ''), {
    id: 'cwoc-undo-independent-alert',
    onUndo: function() {
      delete window._cwocPendingAlertDeletes[id];
      _independentAlerts.splice(Math.min(idx, _independentAlerts.length), 0, removed);
      displayChits();
    },
    onExpire: function() { _commitIndependentAlertDelete(id, false); }
  });
}

/** Run the server delete for an alert whose undo window has passed. */
async function _commitIndependentAlertDelete(id, keepalive) {
  try {
    const resp = await fetch(`/api/standalone-alerts/${id}`, { method: 'DELETE', keepalive: !!keepalive });
    if (!resp.ok && resp.status !== 404) {
      const body = await resp.text().catch(() => '');
      throw new Error(`HTTP ${resp.status} ${body}`);
    }
    delete window._cwocPendingAlertDeletes[id];
    delete _saTimerRuntime[id];
    delete _saSwRuntime[id];
    _saSaveTimerState(id, null);
    if (keepalive) return; // page is closing
    await _fetchIndependentAlerts();
    displayChits();
    syncSend('alerts_changed', {});
  } catch (e) {
    console.error('[IndependentAlerts] Delete failed', { id: id, error: e.message, stack: e.stack });
    delete window._cwocPendingAlertDeletes[id];
    if (!keepalive) {
      cwocToast('Could not delete the alert — it was restored.', 'error');
      await _fetchIndependentAlerts();
      displayChits();
    }
  }
}

// Closing or leaving the page during the undo window still deletes
window.addEventListener('pagehide', function() {
  Object.keys(window._cwocPendingAlertDeletes).forEach(function(id) {
    _commitIndependentAlertDelete(id, true);
  });
});

/**
 * Alarms tab: list all chits that have any alert (alarm, notification, timer, stopwatch).
 */
function displayAlarmsView(chitsToDisplay) {
  if (_alarmsViewMode === 'independent') {
    return _displayIndependentAlertsBoard();
  }
  if (_alarmsViewMode === 'notifications') {
    return _displayNotificationsView();
  }
  if (_alarmsViewMode === 'reminders') {
    return _displayRemindersView(chitsToDisplay);
  }

  const chitList = document.getElementById("chit-list");
  chitList.innerHTML = "";
  const _viSettings = (window._cwocSettings || {}).visual_indicators || {};

  // Include chits with any alert type: alarm flag, notification flag, or alerts array entries
  // But don't count notify-at-start/due flags as alerts for this view
  const alertChits = chitsToDisplay.filter((c) => {
    if (!Array.isArray(c.alerts) || c.alerts.length === 0) {
      return c.alarm || c.notification;
    }
    return c.alerts.length > 0;
  });

  if (alertChits.length === 0) {
    chitList.innerHTML = _emptyState("No chits with alerts found.");
    return;
  }

  const view = document.createElement("div");
  view.className = "alarms-view";

  alertChits.forEach((chit) => {
    const card = document.createElement("div");
    card.className = "chit-card";
    card.draggable = true;
    card.dataset.chitId = chit.id;
    if (chit.archived) card.classList.add("archived-chit");
    if (_isDeclinedByCurrentUser(chit)) card.classList.add("declined-chit");
    applyChitColors(card, chitColor(chit));

    card.appendChild(_buildChitHeader(chit, `<a href="/editor?id=${chit.id}">${chit.title || '(Untitled)'}</a>`, _viSettings));

    // Alert summary
    const alerts = Array.isArray(chit.alerts) ? chit.alerts : [];
    const alarmCount = alerts.filter((a) => a._type === "alarm").length;
    const timerCount = alerts.filter((a) => a._type === "timer").length;
    const swCount = alerts.filter((a) => a._type === "stopwatch").length;
    const notifCount = alerts.filter((a) => a._type === "notification").length;

    const summaryRow = document.createElement("div");
    summaryRow.style.cssText = "margin-top:0.3em;display:flex;align-items:center;gap:0.5em;font-size:0.9em;";
    if (notifCount > 0 || chit.notification) summaryRow.appendChild(Object.assign(document.createElement("span"), { textContent: `📢 ${notifCount || 1}` }));
    if (alarmCount > 0 || chit.alarm) summaryRow.appendChild(Object.assign(document.createElement("span"), { textContent: `🔔 ${alarmCount || 1}` }));
    if (timerCount > 0) summaryRow.appendChild(Object.assign(document.createElement("span"), { textContent: `⏱️ ${timerCount}` }));
    if (swCount > 0) summaryRow.appendChild(Object.assign(document.createElement("span"), { textContent: `⏲️ ${swCount}` }));
    if (summaryRow.children.length > 0) card.appendChild(summaryRow);

    card.addEventListener("dblclick", () => {
      storePreviousState();
      window.location.href = `/editor?id=${chit.id}`;
    });
    // Shift+click: open quick-edit modal
    card.addEventListener("click", (e) => {
      if (!e.shiftKey) return;
      e.preventDefault();
      if (typeof showQuickEditModal === 'function') {
        showQuickEditModal(chit, function() { displayChits(); });
      }
    });
    // Right-click: open context menu
    card.addEventListener("contextmenu", (e) => {
      e.preventDefault();
      if (typeof _showChitContextMenu === 'function') {
        _showChitContextMenu(e, chit, function() { displayChits(); });
      }
    });

    view.appendChild(card);
  });

  chitList.appendChild(view);

  // Build long-press map for unified touch gesture (drag + quick-edit)
  var _alLongPressMap = {};
  alertChits.forEach(function (chit) {
    _alLongPressMap[chit.id] = function () { showQuickEditModal(chit, function () { displayChits(); }); };
  });
  enableDragToReorder(view, 'Alarms', () => displayChits(), _alLongPressMap);
}

// ── Independent Alerts Board ─────────────────────────────────────────────────

function _displayIndependentAlertsBoard() {
  const chitList = document.getElementById("chit-list");
  chitList.innerHTML = "";

  const types = [
    { key: 'alarm', icon: '🔔', label: 'Alarms' },
    { key: 'timer', icon: '⏱️', label: 'Timers' },
    { key: 'stopwatch', icon: '⏲️', label: 'Stopwatches' },
  ];

  const wrapper = document.createElement("div");
  wrapper.className = "independent-alerts-board";


  types.forEach(typeInfo => {
    const col = document.createElement("div");
    col.className = "sa-column";
    col.dataset.saType = typeInfo.key;

    // Column header with add button
    const colHeader = document.createElement("div");
    colHeader.className = "sa-column-header";
    colHeader.innerHTML = `<span>${typeInfo.icon} ${typeInfo.label}</span>`;
    const addBtn = document.createElement("button");
    addBtn.className = "sa-add-btn";
    addBtn.textContent = "+";
    addBtn.title = `Add ${typeInfo.label.slice(0, -1)}`;
    addBtn.onclick = () => _addIndependentAlert(typeInfo.key);
    colHeader.appendChild(addBtn);
    col.appendChild(colHeader);

    // Cards for this type, ordered by the sidebar Order dropdown (Manual / Time).
    // Stopwatches have no time, so they stay manual (and draggable) in Time mode.
    var items = _orderIndependentColumn(typeInfo.key, _independentAlerts.filter(a => a._type === typeInfo.key));
    var dragEnabled = !_independentTimeMode() || typeInfo.key === 'stopwatch';

    if (items.length === 0) {
      const empty = document.createElement("div");
      empty.className = "sa-empty";
      empty.textContent = `No independent ${typeInfo.label.toLowerCase()} yet.`;
      col.appendChild(empty);
    } else {
      items.forEach((alert, cardIdx) => {
        const data = alert.data || alert;
        var card = _buildIndependentCard(alert.id, typeInfo.key, data);
        // Alternate shades so stacked cards don't blend together
        if (cardIdx % 2 === 1) card.classList.add('sa-card-alt');
        card.draggable = dragEnabled;
        col.appendChild(card);
      });

      if (dragEnabled) {
      // ── HTML5 drag events for desktop parity ─────────────────────────
      var _html5DraggedCard = null;
      col.addEventListener('dragstart', function (e) {
        var card = e.target.closest('.sa-card');
        if (!card) return;
        _html5DraggedCard = card;
        card.classList.add('cwoc-dragging');
        e.dataTransfer.effectAllowed = 'move';
        e.dataTransfer.setData('text/plain', card.dataset.alertId || '');
      });
      col.addEventListener('dragend', function (e) {
        if (_html5DraggedCard) {
          _html5DraggedCard.classList.remove('cwoc-dragging');
          _html5DraggedCard = null;
        }
        col.querySelectorAll('.sa-card').forEach(function (c) {
          c.style.borderTop = '';
          c.style.borderBottom = '';
        });
      });
      col.addEventListener('dragover', function (e) {
        e.preventDefault();
        e.dataTransfer.dropEffect = 'move';
        col.querySelectorAll('.sa-card').forEach(function (c) {
          c.style.borderTop = '';
          c.style.borderBottom = '';
        });
        var target = e.target.closest('.sa-card');
        if (target && target !== _html5DraggedCard) {
          var rect = target.getBoundingClientRect();
          if (e.clientY < rect.top + rect.height / 2) {
            target.style.borderTop = '3px solid #8b5a2b';
          } else {
            target.style.borderBottom = '3px solid #8b5a2b';
          }
        }
      });
      col.addEventListener('drop', function (e) {
        e.preventDefault();
        if (!_html5DraggedCard) return;
        var target = e.target.closest('.sa-card');
        if (!target || target === _html5DraggedCard) return;
        var rect = target.getBoundingClientRect();
        if (e.clientY < rect.top + rect.height / 2) {
          col.insertBefore(_html5DraggedCard, target);
        } else {
          col.insertBefore(_html5DraggedCard, target.nextSibling);
        }
        // Save new order to localStorage
        var ids = Array.from(col.querySelectorAll('.sa-card[data-alert-id]')).map(function (c) { return c.dataset.alertId; });
        _saveIndependentOrder(typeInfo.key, ids);
        _html5DraggedCard.classList.remove('cwoc-dragging');
        _html5DraggedCard = null;
      });

      // ── Touch drag-to-reorder within column (mobile) ─────────────────
      if (typeof enableTouchGesture === 'function') {
        var _saDraggedCard = null;
        col.querySelectorAll('.sa-card').forEach(function (cardEl) {
          enableTouchGesture(cardEl, {
            onDragStart: function () {
              _saDraggedCard = cardEl;
              cardEl.classList.add('cwoc-dragging');
            },
            onDragMove: function (data) {
              if (!_saDraggedCard) return;
              // Clear all drop indicators in this column
              col.querySelectorAll('.sa-card').forEach(function (c) {
                c.style.borderTop = '';
                c.style.borderBottom = '';
              });
              // Temporarily hide dragged card from hit testing
              _saDraggedCard.style.pointerEvents = 'none';
              var target = document.elementFromPoint(data.clientX, data.clientY);
              _saDraggedCard.style.pointerEvents = '';
              if (!target) return;
              var targetCard = target.closest('.sa-card');
              if (targetCard && targetCard !== _saDraggedCard) {
                var rect = targetCard.getBoundingClientRect();
                var midY = rect.top + rect.height / 2;
                if (data.clientY < midY) {
                  targetCard.style.borderTop = '3px solid #8b5a2b';
                } else {
                  targetCard.style.borderBottom = '3px solid #8b5a2b';
                }
              }
            },
            onDragEnd: function (data) {
              if (!_saDraggedCard) return;
              _saDraggedCard.classList.remove('cwoc-dragging');
              // Clear all drop indicators
              col.querySelectorAll('.sa-card').forEach(function (c) {
                c.style.borderTop = '';
                c.style.borderBottom = '';
              });
              // Find drop target
              _saDraggedCard.style.pointerEvents = 'none';
              var target = document.elementFromPoint(data.clientX, data.clientY);
              _saDraggedCard.style.pointerEvents = '';
              if (!target) { _saDraggedCard = null; return; }
              var targetCard = target.closest('.sa-card');
              if (!targetCard || targetCard === _saDraggedCard) { _saDraggedCard = null; return; }

              // Reorder in DOM
              var rect = targetCard.getBoundingClientRect();
              if (data.clientY < rect.top + rect.height / 2) {
                col.insertBefore(_saDraggedCard, targetCard);
              } else {
                col.insertBefore(_saDraggedCard, targetCard.nextSibling);
              }

              // Save new order to localStorage
              var ids = Array.from(col.querySelectorAll('.sa-card[data-alert-id]')).map(function (c) { return c.dataset.alertId; });
              _saveIndependentOrder(typeInfo.key, ids);
              _saDraggedCard = null;
            },
          });
        });
      }
      } // end if (dragEnabled)
    }

    wrapper.appendChild(col);
  });

  chitList.appendChild(wrapper);
}

// ── Independent board ordering ──────────────────────────────────────────────
// Manual orders are saved on the server (shared with mobile and the app) under
// "sa_alarm", "sa_timer", "sa_stopwatch". Time mode: alarms by time of day
// (ignoring repeat days, ties by name), timers by duration (shortest first).

/** True when the sidebar Order dropdown is set to Time for the Independent board. */
function _independentTimeMode() {
  return currentSortField === 'time';
}

function _saOrderKey(type) { return 'sa_' + type; }

/** Alarm time as minutes after midnight; missing/bad times sort last. */
// Alarms with no time yet (new ones) sort first, so a new alarm is at the top
function _saAlarmMinutes(alert) {
  var t = (alert.data || alert).time;
  if (typeof t !== 'string' || t.indexOf(':') === -1) return -Infinity;
  var parts = t.split(':');
  var h = parseInt(parts[0], 10), m = parseInt(parts[1], 10) || 0;
  return isNaN(h) ? -Infinity : h * 60 + m;
}

function _saNameKey(alert) {
  return String((alert.data || alert).name || alert.name || '').toLowerCase();
}

/** Return one column's alerts in display order. */
function _orderIndependentColumn(type, items) {
  if (_independentTimeMode() && type === 'alarm') {
    return items.slice().sort(function (a, b) {
      return (_saAlarmMinutes(a) - _saAlarmMinutes(b)) || _saNameKey(a).localeCompare(_saNameKey(b));
    });
  }
  if (_independentTimeMode() && type === 'timer') {
    var secs = function (a) { var v = (a.data || a).totalSeconds; return typeof v === 'number' ? v : Infinity; };
    return items.slice().sort(function (a, b) {
      return (secs(a) - secs(b)) || _saNameKey(a).localeCompare(_saNameKey(b));
    });
  }
  // Manual: saved order; anything not in it yet (new alerts) goes first, newest first
  var order = _independentManualOrder(type);
  var pos = {};
  order.forEach(function (id, i) { pos[String(id)] = i; });
  return items.slice().sort(function (a, b) {
    var pa = pos[String(a.id)] !== undefined ? pos[String(a.id)] : -1;
    var pb = pos[String(b.id)] !== undefined ? pos[String(b.id)] : -1;
    if (pa === -1 && pb === -1) return _saCreatedKey(b).localeCompare(_saCreatedKey(a));
    return pa - pb;
  });
}

/** Creation time for newest-first ordering of alerts not yet in a manual order. */
function _saCreatedKey(alert) {
  return String(alert.created_datetime || (alert.data || {}).created_datetime || '');
}

/**
 * Manual order for a column from the server-synced store. If only the old
 * per-browser order exists, copy it up once so it isn't lost.
 */
function _independentManualOrder(type) {
  var order = (typeof getManualOrder === 'function') ? getManualOrder(_saOrderKey(type)) : [];
  if (order.length > 0) return order;
  var legacyKey = 'cwoc_sa_order_' + type;
  try {
    var legacy = JSON.parse(localStorage.getItem(legacyKey));
    if (Array.isArray(legacy) && legacy.length > 0) {
      console.log('[IndependentSort] Migrating per-browser order to server: ' + type + ' (' + legacy.length + ')');
      _saveIndependentOrder(type, legacy.map(String));
      localStorage.removeItem(legacyKey);
      return legacy.map(String);
    }
  } catch (e) {
    console.error('[IndependentSort] Bad legacy order for ' + type + ':', e);
  }
  return [];
}

/** Save a column's manual order (localStorage for instant UI + server for all devices). */
function _saveIndependentOrder(type, ids) {
  console.log('[IndependentSort] Save order ' + _saOrderKey(type) + ': ' + ids.length + ' ids');
  if (typeof saveManualOrder === 'function') saveManualOrder(_saOrderKey(type), ids);
}

function _addIndependentAlert(type) {
  if (type === 'alarm') {
    // No time until the user sets one (an alarm with no time never rings).
    // No repeat days (rings once) and Ephemeral on by default.
    _createIndependentAlert({ _type: 'alarm', name: '', time: '', days: [], enabled: true, ephemeral: true });
  } else if (type === 'timer') {
    _createIndependentAlert({ _type: 'timer', name: '', totalSeconds: 0, loop: false });
  } else if (type === 'stopwatch') {
    _createIndependentAlert({ _type: 'stopwatch', name: '' }).then(created => {
      // Auto-start the stopwatch immediately
      if (created && created.id) {
        const id = created.id;
        if (!_saSwRuntime[id]) {
          _saSwRuntime[id] = { running: false, elapsed: 0, intervalId: null, laps: [] };
        }
        const rt = _saSwRuntime[id];
        const startMs = Date.now();
        rt.intervalId = setInterval(() => {
          rt.elapsed = Date.now() - startMs;
          const d = document.getElementById(`sa-sw-display-${id}`);
          if (d) d.textContent = _saSwFmt(rt.elapsed);
        }, 50);
        rt.running = true;
        const btn = document.getElementById(`sa-sw-startstop-${id}`);
        if (btn) btn.textContent = "⏸ Pause";
      }
    });
  }
}

function _buildIndependentCard(id, type, data) {
  const card = document.createElement("div");
  card.className = "sa-card sa-card-" + type;
  card.dataset.alertId = id;

  if (type === 'alarm') _buildSaAlarmCard(card, id, data);
  else if (type === 'timer') _buildSaTimerCard(card, id, data);
  else if (type === 'stopwatch') _buildSaStopwatchCard(card, id, data);

  return card;
}

// ── Independent Alarm Card ───────────────────────────────────────────────────

function _parseTimeInput(str) {
  // Parse "HH:MM", "H:MM", "HH:MM AM/PM", "H:MM PM" etc. into "HH:MM" 24h format
  if (!str) return null;
  str = str.trim().toUpperCase();
  var match = str.match(/^(\d{1,2}):(\d{2})\s*(AM|PM)?$/);
  if (!match) return null;
  var h = parseInt(match[1]), m = parseInt(match[2]), ampm = match[3];
  if (ampm === 'PM' && h < 12) h += 12;
  if (ampm === 'AM' && h === 12) h = 0;
  if (h < 0 || h > 23 || m < 0 || m > 59) return null;
  return String(h).padStart(2, '0') + ':' + String(m).padStart(2, '0');
}

function _buildSaAlarmCard(card, id, data) {
  var snoozeKey = 'ia-' + id;

  var alarmCard = cwocBuildAlarmCard({
    alarm: data,
    // Save the name once editing finishes, not per keystroke (see nameCommitOnly)
    nameCommitOnly: true,
    onNameChange: function(name) {
      data.name = name;
      _updateIndependentAlert(id, data);
    },
    onTimeChange: function(time24) {
      data.time = time24;
      // Setting a time never adds a repeat day: no days = rings at the next occurrence
      _updateIndependentAlert(id, data);
    },
    onDaysChange: function(days) {
      data.days = days;
      _updateIndependentAlert(id, data);
    },
    onToggle: function() {
      data.enabled = !data.enabled;
      // If turning off while snoozed, cancel the snooze
      if (!data.enabled) {
        if (_snoozeRegistry[snoozeKey]) {
          delete _snoozeRegistry[snoozeKey];
          if (window._sharedSnoozeRegistry) delete window._sharedSnoozeRegistry[snoozeKey];
          _sharedPersistDismiss(snoozeKey, { keepAlarm: true });
          syncSend('alert_dismissed', { snoozeKey: snoozeKey });
        }
      }
      _updateIndependentAlert(id, data);
    },
    onDelete: function() { _deleteIndependentAlert(id); },
    onEphemeralChange: function(val) {
      data.ephemeral = val;
      _updateIndependentAlert(id, data);
    },
    onSoundChange: function(soundId) {
      data.sound = soundId;
      _updateIndependentAlert(id, data);
    },
    snoozeKey: snoozeKey,
    snoozeRegistry: _snoozeRegistry,
    getSnoozeMs: _sharedGetSnoozeMs,
    onSnoozeRestart: function(newEnd) {
      _snoozeRegistry[snoozeKey] = newEnd;
      if (window._sharedSnoozeRegistry) window._sharedSnoozeRegistry[snoozeKey] = newEnd;
      _sharedPersistSnooze(snoozeKey, newEnd);
      syncSend('alert_snoozed', { snoozeKey: snoozeKey, snoozeUntil: newEnd });
    },
    onSnoozeDismiss: function() {
      delete _snoozeRegistry[snoozeKey];
      if (window._sharedSnoozeRegistry) delete window._sharedSnoozeRegistry[snoozeKey];
      _sharedPersistDismiss(snoozeKey);
      syncSend('alert_dismissed', { snoozeKey: snoozeKey });
    }
  });

  card.appendChild(alarmCard);
}

// ── Independent Timer Card ───────────────────────────────────────────────────

function _saFmtTimer(s, tenths) {
  if (s === undefined || s === null) s = 0;
  const h = Math.floor(s / 3600), m = Math.floor((s % 3600) / 60), sec = Math.floor(s % 60);
  let str = `${String(h).padStart(2,'0')}:${String(m).padStart(2,'0')}:${String(sec).padStart(2,'0')}`;
  if (tenths !== undefined) str += `.${tenths}`;
  return str;
}

// ── Independent timer state that survives a page refresh ─────────────────────
// Stored by the shared timer store (shared-alarms.js) under "ia:{id}".
function _saSaveTimerState(id, state) {
  cwocSaveTimerState('ia:' + id, state);
}

/** Put a saved state back into a fresh runtime (after a page load). */
function _saRestoreTimerRuntime(id, rt) {
  const saved = cwocRestoreTimerState('ia:' + id);
  if (!saved) return;
  rt.remaining = saved.remaining;
  if (saved.running) {
    rt.running = true;   // the card resumes the countdown from here
    rt._endTs = saved.endTs;
  }
}

function _buildSaTimerCard(card, id, data) {
  if (!_saTimerRuntime[id]) {
    _saTimerRuntime[id] = { remaining: data.totalSeconds || 0, intervalId: null, running: false };
    _saRestoreTimerRuntime(id, _saTimerRuntime[id]);
  }
  const rt = _saTimerRuntime[id];

  // Name row (always visible)
  const nameRow = document.createElement("div");
  nameRow.className = "sa-card-row cwoc-alert-top-row";
  const nameInput = document.createElement("input");
  nameInput.type = "text";
  nameInput.value = data.name || "";
  nameInput.placeholder = "Timer name";
  nameInput.className = "sa-input sa-name-input";
  const loopLbl = document.createElement("label");
  loopLbl.className = "sa-day-label";
  const loopCb = document.createElement("input");
  loopCb.type = "checkbox";
  loopCb.checked = !!data.loop;
  loopCb.addEventListener("change", () => { data.loop = loopCb.checked; _updateIndependentAlert(id, data); });
  loopLbl.appendChild(loopCb);
  loopLbl.appendChild(document.createTextNode("🔁"));
  const delBtn = document.createElement("button");
  delBtn.className = "sa-btn sa-del-btn";
  delBtn.textContent = "❌";
  delBtn.onclick = () => _deleteIndependentAlert(id);
  // This timer's own sound: 🔊 button in the name row, picker panel below it
  const soundToggle = cwocBuildSoundToggle('timer', data.sound, (soundId) => { data.sound = soundId; _updateIndependentAlert(id, data); });
  nameRow.appendChild(nameInput);
  nameRow.appendChild(loopLbl);
  nameRow.appendChild(soundToggle.button);
  nameRow.appendChild(delBtn);
  card.appendChild(nameRow);
  card.appendChild(soundToggle.panel);
  nameInput.addEventListener("change", () => { data.name = nameInput.value; _updateIndependentAlert(id, data); });

  // Shared display area
  const displayArea = document.createElement("div");
  displayArea.className = "sa-timer-area";

  // Input mode: HH:MM:SS inputs
  const inputRow = document.createElement("div");
  inputRow.className = "sa-timer-input-row";
  const hInput = document.createElement("input");
  hInput.type = "number"; hInput.min = "0"; hInput.placeholder = "HH";
  hInput.value = Math.floor((data.totalSeconds || 0) / 3600) || "";
  hInput.className = "sa-dur-input";
  const mInput = document.createElement("input");
  mInput.type = "number"; mInput.min = "0"; mInput.max = "59"; mInput.placeholder = "MM";
  mInput.value = Math.floor(((data.totalSeconds || 0) % 3600) / 60) || "";
  mInput.className = "sa-dur-input";
  const sInput = document.createElement("input");
  sInput.type = "number"; sInput.min = "0"; sInput.max = "59"; sInput.placeholder = "SS";
  sInput.value = (data.totalSeconds || 0) % 60 || "";
  sInput.className = "sa-dur-input";
  inputRow.appendChild(hInput);
  inputRow.appendChild(document.createTextNode(":"));
  inputRow.appendChild(mInput);
  inputRow.appendChild(document.createTextNode(":"));
  inputRow.appendChild(sInput);

  // Countdown mode: progress bar (HST-style, no CSS transition — instant updates)
  const countdownBar = document.createElement("div");
  countdownBar.className = "sa-timer-bar";
  const barFill = document.createElement("div");
  barFill.className = "sa-timer-bar-fill";
  barFill.style.transition = 'none';
  const barText = document.createElement("div");
  barText.className = "sa-timer-bar-text";
  barText.textContent = _saFmtTimer(rt.remaining);
  countdownBar.appendChild(barFill);
  countdownBar.appendChild(barText);

  displayArea.appendChild(inputRow);
  displayArea.appendChild(countdownBar);
  card.appendChild(displayArea);

  function _showInputMode() { inputRow.style.display = ''; countdownBar.style.display = 'none'; }
  function _showBarMode() { inputRow.style.display = 'none'; countdownBar.style.display = ''; }
  function _updateBar(remainSec, tenths) {
    const total = data.totalSeconds || 1;
    const effective = tenths !== undefined ? remainSec + tenths / 10 : remainSec;
    const pct = Math.max(0, Math.min(100, (effective / total) * 100));
    barFill.style.width = pct + '%';
    barFill.style.background = '';
    barText.textContent = (remainSec < 10 && tenths !== undefined) ? _saFmtTimer(remainSec, tenths) : _saFmtTimer(remainSec);
  }

  // Click countdown bar to pause (keep bar visible, frozen)
  countdownBar.addEventListener("click", () => {
    if (rt.running) {
      clearInterval(rt.intervalId); rt.intervalId = null; rt.running = false;
      if (startStopBtn) startStopBtn.textContent = "▶ Start";
      _saSaveTimerState(id, { remaining: rt.remaining });
    } else {
      _showInputMode();
    }
  });

  // Controls (declared early so auto-start can reference startStopBtn)
  const controls = document.createElement("div");
  controls.className = "sa-controls";

  const startStopBtn = document.createElement("button");
  startStopBtn.className = "sa-btn";
  startStopBtn.textContent = rt.running ? "⏸ Pause" : "▶ Start";

  const resetBtn = document.createElement("button");
  resetBtn.className = "sa-btn";
  resetBtn.textContent = "🔄 Reset";

  // Set initial mode — if running (from sync), auto-start the local countdown
  if (rt.running) {
    _showBarMode();
    _updateBar(rt.remaining);
    if (!rt.intervalId) {
      var _fracRemainInit = rt.remaining * 10;
      rt.intervalId = setInterval(function() {
        _fracRemainInit = Math.max(0, _fracRemainInit - 1);
        rt.remaining = _fracRemainInit / 10;
        var wholeSec = Math.floor(rt.remaining);
        var tenths = Math.floor(_fracRemainInit % 10);
        if (wholeSec < 10) { _updateBar(wholeSec, tenths); } else { _updateBar(Math.ceil(rt.remaining)); }
        if (_fracRemainInit <= 0) {
          clearInterval(rt.intervalId); rt.intervalId = null; rt.running = false;
          startStopBtn.textContent = "▶ Start";
          rt.remaining = 0;
          _saSaveTimerState(id, null);
          _sharedPlayTimer(data.sound);
          barFill.style.width = '100%'; barFill.style.background = ''; barText.textContent = '✓ DONE';
          _showTimerDoneModal(data.name, function() { _sharedStopTimer(); });
          if (data.loop) { setTimeout(function() { rt.remaining = data.totalSeconds || 0; startStopBtn.click(); }, 1500); }
          else { setTimeout(function() { _showInputMode(); }, 2500); }
        }
      }, 100);
      startStopBtn.textContent = "⏸ Pause";
    }
  } else if (rt.remaining > 0 && rt.remaining < (data.totalSeconds || 0)) {
    _showBarMode(); _updateBar(rt.remaining);
  } else {
    _showInputMode();
  }

  const updateDuration = () => {
    const total = (parseInt(hInput.value) || 0) * 3600 + (parseInt(mInput.value) || 0) * 60 + (parseInt(sInput.value) || 0);
    data.totalSeconds = total;
    if (!rt.running) { rt.remaining = total; }
    _updateIndependentAlert(id, data);
  };
  [hInput, mInput, sInput].forEach(inp => inp.addEventListener("change", updateDuration));

  // Wire up button handlers
  startStopBtn.onclick = () => {
    if (rt.running) {
      clearInterval(rt.intervalId); rt.intervalId = null; rt.running = false;
      startStopBtn.textContent = "▶ Start";
      _saSaveTimerState(id, { remaining: rt.remaining });
      syncSend('timer_paused', { alertId: id, remaining: rt.remaining });
      // Cancel server-side timer tracking
      fetch('/api/timer-state', { method: 'DELETE', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ source_type: 'independent', source_id: id }) }).catch(function() {});
    } else {
      if (rt.remaining <= 0) rt.remaining = data.totalSeconds || 0;
      _showBarMode();
      _updateBar(rt.remaining);
      var endTs = Date.now() + rt.remaining * 1000;
      rt._endTs = endTs;
      _saSaveTimerState(id, { running: true, endTs: endTs });
      syncSend('timer_started', { alertId: id, totalSeconds: data.totalSeconds, endTs: endTs, name: data.name });
      // Register with server for Ntfy notification when timer expires
      fetch('/api/timer-state', { method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ source_type: 'independent', source_id: id,
          end_ts: new Date(endTs).toISOString(), name: data.name || 'Timer' }) }).catch(function() {});
      // Use 100ms ticks for precision; decrement by 0.1s internally
      let _fracRemain = rt.remaining * 10; // tenths of a second
      rt.intervalId = setInterval(() => {
        _fracRemain = Math.max(0, _fracRemain - 1);
        rt.remaining = _fracRemain / 10;
        const wholeSec = Math.floor(rt.remaining);
        const tenths = Math.floor(_fracRemain % 10);
        if (wholeSec < 10) {
          _updateBar(wholeSec, tenths);
        } else {
          _updateBar(Math.ceil(rt.remaining));
        }
        if (_fracRemain <= 0) {
          clearInterval(rt.intervalId); rt.intervalId = null; rt.running = false;
          startStopBtn.textContent = "▶ Start";
          rt.remaining = 0;
          _saSaveTimerState(id, null);
          _sharedPlayTimer(data.sound);
          barFill.style.width = '100%';
          barFill.style.background = '';
          barText.textContent = '✓ DONE';
          _showTimerDoneModal(data.name, () => { _sharedStopTimer(); });
          syncSend('timer_fired', { timerName: data.name, alertId: id, sound: data.sound || '' });
          if (data.loop) {
            setTimeout(() => {
              rt.remaining = data.totalSeconds || 0;
              startStopBtn.click();
            }, 1500);
          } else {
            setTimeout(() => { _showInputMode(); }, 2500);
          }
        }
      }, 100);
      rt.running = true;
      startStopBtn.textContent = "⏸ Pause";
    }
  };

  resetBtn.onclick = () => {
    clearInterval(rt.intervalId); rt.intervalId = null; rt.running = false;
    rt.remaining = data.totalSeconds || 0;
    startStopBtn.textContent = "▶ Start";
    _showInputMode();
    _saSaveTimerState(id, null);
    syncSend('timer_reset', { alertId: id });
    // Cancel server-side timer tracking
    fetch('/api/timer-state', { method: 'DELETE', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ source_type: 'independent', source_id: id }) }).catch(function() {});
  };

  controls.appendChild(startStopBtn);
  controls.appendChild(resetBtn);
  card.appendChild(controls);
}

// ── Independent Stopwatch Card ───────────────────────────────────────────────

function _saSwFmt(ms) {
  const totalSec = Math.floor(ms / 1000);
  const h = Math.floor(totalSec / 3600), m = Math.floor((totalSec % 3600) / 60), s = totalSec % 60;
  const cs = Math.floor((ms % 1000) / 10);
  return `${String(h).padStart(2,'0')}:${String(m).padStart(2,'0')}:${String(s).padStart(2,'0')}.${String(cs).padStart(2,'0')}`;
}

function _buildSaStopwatchCard(card, id, data) {
  if (!_saSwRuntime[id]) {
    _saSwRuntime[id] = { running: false, elapsed: 0, intervalId: null, laps: [] };
  }
  const rt = _saSwRuntime[id];

  // Name row
  const row1 = document.createElement("div");
  row1.className = "sa-card-row cwoc-alert-top-row";

  const nameInput = document.createElement("input");
  nameInput.type = "text";
  nameInput.value = data.name || "";
  nameInput.placeholder = "Stopwatch name";
  nameInput.className = "sa-input sa-name-input";
  nameInput.addEventListener("change", () => { data.name = nameInput.value; _updateIndependentAlert(id, data); });

  const delBtn = document.createElement("button");
  delBtn.className = "sa-btn sa-del-btn";
  delBtn.textContent = "❌";
  delBtn.onclick = () => _deleteIndependentAlert(id);

  row1.appendChild(nameInput);
  row1.appendChild(delBtn);
  card.appendChild(row1);

  // Display
  const display = document.createElement("div");
  display.className = "sa-timer-display";
  display.id = `sa-sw-display-${id}`;
  display.textContent = _saSwFmt(rt.elapsed);
  card.appendChild(display);

  // Controls
  const controls = document.createElement("div");
  controls.className = "sa-controls";

  const startStopBtn = document.createElement("button");
  startStopBtn.className = "sa-btn";
  startStopBtn.id = `sa-sw-startstop-${id}`;
  startStopBtn.textContent = rt.running ? "⏸ Pause" : "▶ Start";
  startStopBtn.onclick = () => {
    if (rt.running) {
      clearInterval(rt.intervalId); rt.intervalId = null; rt.running = false;
      startStopBtn.textContent = "▶ Start";
    } else {
      const startMs = Date.now() - rt.elapsed;
      rt.intervalId = setInterval(() => {
        rt.elapsed = Date.now() - startMs;
        display.textContent = _saSwFmt(rt.elapsed);
      }, 50);
      rt.running = true;
      startStopBtn.textContent = "⏸ Pause";
    }
  };

  const lapBtn = document.createElement("button");
  lapBtn.className = "sa-btn";
  lapBtn.textContent = "🏁 Lap";
  lapBtn.onclick = () => {
    if (rt.running) {
      rt.laps.push(_saSwFmt(rt.elapsed));
      _renderSaLaps(lapsDiv, rt.laps);
    }
  };

  const resetBtn = document.createElement("button");
  resetBtn.className = "sa-btn";
  resetBtn.textContent = "🔄 Reset";
  resetBtn.onclick = () => {
    clearInterval(rt.intervalId); rt.intervalId = null; rt.running = false;
    rt.elapsed = 0; rt.laps = [];
    display.textContent = _saSwFmt(0);
    startStopBtn.textContent = "▶ Start";
    _renderSaLaps(lapsDiv, rt.laps);
  };

  controls.appendChild(startStopBtn);
  controls.appendChild(lapBtn);
  controls.appendChild(resetBtn);
  card.appendChild(controls);

  // Laps
  const lapsDiv = document.createElement("div");
  lapsDiv.className = "sa-laps";
  _renderSaLaps(lapsDiv, rt.laps);
  card.appendChild(lapsDiv);
}

function _renderSaLaps(container, laps) {
  container.innerHTML = "";
  if (!laps || laps.length === 0) return;
  laps.forEach((lap, i) => {
    const el = document.createElement("div");
    el.style.cssText = "font-size:0.8em;opacity:0.7;font-family:monospace;";
    el.textContent = `Lap ${i + 1}: ${lap}`;
    container.appendChild(el);
    container.appendChild(el);
  });
}


/* ── Notifications View (Alarms tab mode) ─────────────────────────────────── */

var _notifViewRendering = false;

async function _displayNotificationsView() {
  // Prevent duplicate concurrent renders
  if (_notifViewRendering) return;
  _notifViewRendering = true;

  // Clear the profile notification badge — user is viewing notifications
  var _badge = document.getElementById('cwoc-profile-notif-badge');
  if (_badge) _badge.style.display = 'none';
  // Also clear the sidebar badge
  var _sidebarBadge = document.getElementById('notif-badge');
  if (_sidebarBadge) _sidebarBadge.style.display = 'none';

  var chitList = document.getElementById('chit-list');
  chitList.innerHTML = '';

  var container = document.createElement('div');
  container.className = 'notifications-view';
  container.style.cssText = 'padding:12px;';

  try {
    var deviceParam = (typeof _isMobileOverlay === 'function' && _isMobileOverlay()) ? '?device=mobile' : '?device=desktop';
    var resp = await fetch('/api/notifications' + deviceParam);
    if (!resp.ok) { chitList.innerHTML = '<div class="cwoc-empty">Failed to load notifications.</div>'; return; }
    var allNotifs = await resp.json();

    if (allNotifs.length === 0) {
      chitList.innerHTML = '<div class="cwoc-empty">No notifications.</div>';
      return;
    }

    // Split into unread (pending) and addressed (everything else)
    var unread = allNotifs.filter(function(n) { return n.status === 'pending'; });
    var addressed = allNotifs.filter(function(n) { return n.status !== 'pending'; });

    // Sort both by most recent first
    var _sortByDate = function(a, b) { return (b.created_datetime || '').localeCompare(a.created_datetime || ''); };
    unread.sort(_sortByDate);
    addressed.sort(_sortByDate);

    // ── Unread section ──
    if (unread.length > 0) {
      var unreadHeader = document.createElement('div');
      unreadHeader.style.cssText = 'font-size:0.95em;font-weight:bold;color:#4a2c2a;margin-bottom:8px;';
      unreadHeader.textContent = '📬 Unread (' + unread.length + ')';
      container.appendChild(unreadHeader);

      unread.forEach(function(notif) {
        container.appendChild(_buildNotifCard(notif, true));
      });
    }

    // ── Addressed section ──
    if (addressed.length > 0) {
      var addressedHeader = document.createElement('div');
      addressedHeader.style.cssText = 'font-size:0.95em;font-weight:bold;color:#4a2c2a;margin:16px 0 8px;display:flex;align-items:center;gap:10px;';

      var addressedLabel = document.createElement('span');
      addressedLabel.textContent = '📭 Addressed (' + addressed.length + ')';
      addressedHeader.appendChild(addressedLabel);

      var clearBtn = document.createElement('button');
      clearBtn.className = 'action-button';
      clearBtn.style.cssText = 'font-size:0.85em;padding:5px 14px;margin:0;width:auto;';
      clearBtn.textContent = 'Clear Addressed';
      clearBtn.onclick = function(e) { e.stopPropagation(); _clearAddressedNotifsInView(); };
      addressedHeader.appendChild(clearBtn);

      container.appendChild(addressedHeader);

      addressed.forEach(function(notif) {
        container.appendChild(_buildNotifCard(notif, false));
      });
    }

    chitList.appendChild(container);
  } catch (e) {
    chitList.innerHTML = '<div class="cwoc-empty">Error loading notifications.</div>';
  } finally {
    _notifViewRendering = false;
  }
}

/* ── Reminders View (Alarms tab mode) ─────────────────────────────────────── */

function _displayRemindersView(chitsToDisplay) {
  var chitList = document.getElementById('chit-list');
  chitList.innerHTML = '';
  var _viSettings = (window._cwocSettings || {}).visual_indicators || {};

  // Filter to reminder chits: have notification flag + point_in_time (created via Quick Reminder)
  var reminderChits = chitsToDisplay.filter(function(c) {
    return c.notification && c.point_in_time;
  });

  // Sort by point_in_time ascending (soonest first)
  reminderChits.sort(function(a, b) {
    return (a.point_in_time || '').localeCompare(b.point_in_time || '');
  });

  if (reminderChits.length === 0) {
    chitList.innerHTML = '<div class="cwoc-empty">No reminders. Press <kbd>!</kbd> then <kbd>R</kbd> to create one.</div>';
    return;
  }

  var now = new Date();
  var upcoming = reminderChits.filter(function(c) { return new Date(c.point_in_time) >= now; });
  var past = reminderChits.filter(function(c) { return new Date(c.point_in_time) < now; });

  var container = document.createElement('div');
  container.className = 'reminders-view';
  container.style.cssText = 'padding:12px;';

  function _fmtReminderDate(iso) {
    var d = new Date(iso);
    if (isNaN(d.getTime())) return '';
    var months = ['Jan','Feb','Mar','Apr','May','Jun','Jul','Aug','Sep','Oct','Nov','Dec'];
    var dateStr = d.getFullYear() + '-' + months[d.getMonth()] + '-' + String(d.getDate()).padStart(2,'0');
    var h = d.getHours(), m = d.getMinutes();
    var timeStr = String(h).padStart(2,'0') + ':' + String(m).padStart(2,'0');
    return dateStr + ' ' + timeStr;
  }

  function _buildReminderCard(chit) {
    var card = document.createElement('div');
    card.className = 'chit-card reminder-card';
    card.style.cssText = 'margin-bottom:6px;padding:10px 14px;cursor:pointer;position:relative;';
    card.dataset.chitId = chit.id;
    if (chit.archived) card.classList.add('archived-chit');
    if (chit.status === 'Complete') card.style.opacity = '0.6';
    applyChitColors(card, chitColor(chit));

    // Top row: pin icon + title + action buttons
    var topRow = document.createElement('div');
    topRow.style.cssText = 'display:flex;align-items:center;gap:8px;';

    // Pin button (same as email — bookmark icon)
    var pinBtn = document.createElement('button');
    pinBtn.className = 'email-pin-btn';
    pinBtn.title = chit.pinned ? 'Unpin' : 'Pin';
    pinBtn.innerHTML = chit.pinned
      ? '<i class="fas fa-bookmark"></i>'
      : '<i class="far fa-bookmark"></i>';
    if (chit.pinned) pinBtn.classList.add('email-pin-active');
    pinBtn.addEventListener('click', function(e) {
      e.stopPropagation();
      var newVal = !chit.pinned;
      fetch('/api/chits/' + encodeURIComponent(chit.id), {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ pinned: newVal })
      }).then(function(r) {
        if (r.ok) { chit.pinned = newVal; displayChits(); }
      });
    });
    topRow.appendChild(pinBtn);

    // Title
    var titleEl = document.createElement('a');
    titleEl.href = '/editor?id=' + chit.id;
    titleEl.textContent = chit.title || '(Untitled)';
    titleEl.style.cssText = 'flex:1;font-weight:bold;color:#4a2c2a;text-decoration:none;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;';
    titleEl.addEventListener('click', function(e) { e.preventDefault(); storePreviousState(); window.location.href = this.href; });
    topRow.appendChild(titleEl);

    // Action buttons (hover-visible like email)
    var actions = document.createElement('div');
    actions.className = 'reminder-actions';
    actions.style.cssText = 'display:flex;gap:4px;opacity:0;transition:opacity 0.15s;';

    // Status toggle (Complete / ToDo) — check-circle icon
    var statusBtn = document.createElement('button');
    statusBtn.className = 'email-hover-btn';
    statusBtn.title = chit.status === 'Complete' ? 'Mark Incomplete' : 'Mark Complete';
    statusBtn.innerHTML = chit.status === 'Complete'
      ? '<i class="fas fa-undo"></i>'
      : '<i class="fas fa-check-circle"></i>';
    statusBtn.addEventListener('click', function(e) {
      e.stopPropagation();
      if (chit.status === 'Complete') {
        // Revert immediately — no undo needed
        fetch('/api/chits/' + encodeURIComponent(chit.id), {
          method: 'PUT',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ status: null, archived: false })
        }).then(function(r) {
          if (r.ok) { chit.status = null; chit.archived = false; displayChits(); }
        });
      } else {
        // Mark complete with undo countdown
        card.style.transition = 'opacity 0.3s, transform 0.3s';
        card.style.opacity = '0.4';
        card.style.transform = 'translateX(20px)';
        cwocUndoToast('✓ Completed: ' + (chit.title || 'Reminder'), {
          onExpire: function() {
            fetch('/api/chits/' + encodeURIComponent(chit.id), {
              method: 'PUT',
              headers: { 'Content-Type': 'application/json' },
              body: JSON.stringify({ status: 'Complete', archived: true })
            }).then(function(r) {
              if (r.ok) {
                chit.status = 'Complete'; chit.archived = true;
                card.remove();
                if (typeof chits !== 'undefined' && Array.isArray(chits)) {
                  var found = chits.find(function(c) { return c.id === chit.id; });
                  if (found) { found.status = 'Complete'; found.archived = true; }
                }
              } else {
                card.style.opacity = ''; card.style.transform = '';
              }
            });
          },
          onUndo: function() {
            card.style.opacity = '';
            card.style.transform = '';
          },
          id: 'emailUndoToast'
        });
      }
    });
    actions.appendChild(statusBtn);

    // Archive — same icon as email
    var archiveBtn = document.createElement('button');
    archiveBtn.className = 'email-hover-btn';
    archiveBtn.title = chit.archived ? 'Unarchive' : 'Archive';
    archiveBtn.innerHTML = '<i class="fas fa-archive"></i>';
    archiveBtn.addEventListener('click', function(e) {
      e.stopPropagation();
      var newVal = !chit.archived;
      fetch('/api/chits/' + encodeURIComponent(chit.id), {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ archived: newVal })
      }).then(function(r) {
        if (r.ok) { chit.archived = newVal; displayChits(); }
      });
    });
    actions.appendChild(archiveBtn);

    // Delete (soft) — same icon as email
    var deleteBtn = document.createElement('button');
    deleteBtn.className = 'email-hover-btn';
    deleteBtn.title = 'Delete';
    deleteBtn.innerHTML = '<i class="fas fa-trash"></i>';
    deleteBtn.addEventListener('click', function(e) {
      e.stopPropagation();
      if (typeof cwocConfirm === 'function') {
        cwocConfirm('Delete reminder "' + (chit.title || 'Untitled') + '"?', function() {
          fetch('/api/chits/' + encodeURIComponent(chit.id), {
            method: 'PUT',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ deleted: true })
          }).then(function(r) {
            if (r.ok) {
              card.style.transition = 'opacity 0.3s';
              card.style.opacity = '0';
              setTimeout(function() { card.remove(); }, 300);
              // Remove from local chits array
              if (typeof chits !== 'undefined' && Array.isArray(chits)) {
                var idx = chits.findIndex(function(c) { return c.id === chit.id; });
                if (idx !== -1) chits[idx].deleted = true;
              }
            }
          });
        });
      }
    });
    actions.appendChild(deleteBtn);

    topRow.appendChild(actions);
    card.appendChild(topRow);

    // Show actions on hover
    card.addEventListener('mouseenter', function() { actions.style.opacity = '1'; });
    card.addEventListener('mouseleave', function() { actions.style.opacity = '0'; });

    // Meta row: date/time + status badge
    var meta = document.createElement('div');
    meta.style.cssText = 'font-size:0.85em;color:#6b4e31;margin-top:4px;display:flex;align-items:center;gap:8px;';
    var timeSpan = document.createElement('span');
    timeSpan.textContent = '📢 ' + _fmtReminderDate(chit.point_in_time);
    meta.appendChild(timeSpan);

    // Show if past due
    if (new Date(chit.point_in_time) < now && chit.status !== 'Complete') {
      var pastBadge = document.createElement('span');
      pastBadge.style.cssText = 'background:#c0392b;color:#fff;font-size:0.8em;padding:1px 6px;border-radius:3px;';
      pastBadge.textContent = 'past';
      meta.appendChild(pastBadge);
    }
    // Show complete badge
    if (chit.status === 'Complete') {
      var doneBadge = document.createElement('span');
      doneBadge.style.cssText = 'background:#27ae60;color:#fff;font-size:0.8em;padding:1px 6px;border-radius:3px;';
      doneBadge.textContent = '✓ done';
      meta.appendChild(doneBadge);
    }
    card.appendChild(meta);

    card.addEventListener('dblclick', function() {
      storePreviousState();
      window.location.href = '/editor?id=' + chit.id;
    });
    card.addEventListener('click', function(e) {
      if (!e.shiftKey) return;
      e.preventDefault();
      if (typeof showQuickEditModal === 'function') showQuickEditModal(chit, function() { displayChits(); });
    });
    card.addEventListener('contextmenu', function(e) {
      e.preventDefault();
      if (typeof _showChitContextMenu === 'function') _showChitContextMenu(e, chit, function() { displayChits(); });
    });
    return card;
  }

  // Upcoming section
  if (upcoming.length > 0) {
    var upHeader = document.createElement('div');
    upHeader.style.cssText = 'font-size:0.95em;font-weight:bold;color:#4a2c2a;margin-bottom:8px;';
    upHeader.textContent = '⏰ Upcoming (' + upcoming.length + ')';
    container.appendChild(upHeader);
    upcoming.forEach(function(chit) { container.appendChild(_buildReminderCard(chit)); });
  }

  // Past section
  if (past.length > 0) {
    var pastHeader = document.createElement('div');
    pastHeader.style.cssText = 'font-size:0.95em;font-weight:bold;color:#4a2c2a;margin:16px 0 8px;';
    pastHeader.textContent = '📭 Past (' + past.length + ')';
    container.appendChild(pastHeader);
    past.forEach(function(chit) { container.appendChild(_buildReminderCard(chit)); });
  }

  chitList.appendChild(container);
}

/** Build a notification card for the notifications view. */
function _buildNotifCard(notif, isUnread) {
  var months = ['Jan','Feb','Mar','Apr','May','Jun','Jul','Aug','Sep','Oct','Nov','Dec'];
  function _fmtD(iso) { var d = new Date(iso); if (isNaN(d.getTime())) return ''; return d.getFullYear() + '-' + months[d.getMonth()] + '-' + String(d.getDate()).padStart(2,'0'); }

  var card = document.createElement('div');
  card.className = 'chit-card';
  card.style.cssText = 'margin-bottom:6px;padding:8px 14px;display:flex;align-items:center;gap:10px;cursor:pointer;';
  if (!isUnread) card.style.opacity = '0.7';

  // Title
  if (notif.notification_type === 'reminder') {
    var reminderTitle = document.createElement('span');
    reminderTitle.style.cssText = 'font-weight:bold;color:#4a2c2a;white-space:nowrap;';
    reminderTitle.textContent = notif.chit_title || 'Reminder';
    card.appendChild(reminderTitle);
  } else {
    var titleLink = document.createElement('a');
    titleLink.href = '/editor?id=' + encodeURIComponent(notif.chit_id);
    titleLink.textContent = notif.chit_title || '(Untitled)';
    titleLink.style.cssText = 'font-weight:bold;color:#4a2c2a;text-decoration:none;white-space:nowrap;';
    titleLink.onclick = function(e) { e.preventDefault(); if (typeof storePreviousState === 'function') storePreviousState(); window.location.href = this.href; };
    card.appendChild(titleLink);
  }

  // Separator + type info
  var sep1 = document.createElement('span');
  sep1.style.cssText = 'opacity:0.4;';
  sep1.textContent = '·';
  card.appendChild(sep1);

  var infoSpan = document.createElement('span');
  infoSpan.style.cssText = 'font-size:0.8em;opacity:0.7;white-space:nowrap;';
  if (notif.notification_type === 'reminder') {
    infoSpan.textContent = 'Type: ' + (notif.delivery_target === 'desktop' ? 'Next Time On Desktop' : (notif.delivery_target ? notif.delivery_target : 'Reminder'));
  } else {
    var typeWord = notif.notification_type === 'assigned' ? 'Assigned by' : 'From';
    infoSpan.textContent = typeWord + ': ' + (notif.owner_display_name || '?');
  }
  card.appendChild(infoSpan);

  // Sent date
  if (notif.created_datetime) {
    var sentDate = _fmtD(notif.created_datetime);
    if (sentDate) {
      var sep2 = document.createElement('span');
      sep2.style.cssText = 'opacity:0.4;';
      sep2.textContent = '·';
      card.appendChild(sep2);
      var sentSpan = document.createElement('span');
      sentSpan.style.cssText = 'font-size:0.8em;opacity:0.7;white-space:nowrap;';
      sentSpan.textContent = 'Sent: ' + sentDate;
      card.appendChild(sentSpan);
    }
  }

  // Due date
  if (notif.due_datetime) {
    var dueDate = _fmtD(notif.due_datetime);
    if (dueDate) {
      var sepDue = document.createElement('span');
      sepDue.style.cssText = 'opacity:0.4;';
      sepDue.textContent = '·';
      card.appendChild(sepDue);
      var dueSpan = document.createElement('span');
      dueSpan.style.cssText = 'font-size:0.8em;opacity:0.7;white-space:nowrap;';
      dueSpan.textContent = 'Due: ' + dueDate;
      card.appendChild(dueSpan);
    }
  }

  // Start date
  if (notif.start_datetime) {
    var startDate = _fmtD(notif.start_datetime);
    if (startDate) {
      var sepStart = document.createElement('span');
      sepStart.style.cssText = 'opacity:0.4;';
      sepStart.textContent = '·';
      card.appendChild(sepStart);
      var startSpan = document.createElement('span');
      startSpan.style.cssText = 'font-size:0.8em;opacity:0.7;white-space:nowrap;';
      startSpan.textContent = 'Starts: ' + startDate;
      card.appendChild(startSpan);
    }
  }

  // Status badge for addressed items
  if (!isUnread && notif.status) {
    var sep3 = document.createElement('span');
    sep3.style.cssText = 'opacity:0.4;';
    sep3.textContent = '·';
    card.appendChild(sep3);
    var statusSpan = document.createElement('span');
    statusSpan.style.cssText = 'font-size:0.75em;opacity:0.6;white-space:nowrap;font-style:italic;';
    statusSpan.textContent = 'State: ' + notif.status;
    card.appendChild(statusSpan);
  }

  // Spacer
  var spacer = document.createElement('div');
  spacer.style.cssText = 'flex:1;';
  card.appendChild(spacer);

  // Action buttons
  var btnWrap = document.createElement('div');
  btnWrap.style.cssText = 'display:flex;gap:6px;flex-shrink:0;align-items:center;';

  if (notif.notification_type === 'reminder') {
    // Reminder: Snooze + Dismiss (only if still unread)
    if (isUnread) {
      var snoozeLen = window._snoozeLength || window._sharedSnoozeLength || '5 minutes';
      var snoozeMatch = String(snoozeLen).match(/(\d+)/);
      var snoozeMins = snoozeMatch ? parseInt(snoozeMatch[1]) : 5;

      var snoozeBtn = document.createElement('button');
      snoozeBtn.className = 'action-button';
      snoozeBtn.style.cssText = 'font-size:0.85em;padding:5px 12px;margin:0;width:auto;';
      snoozeBtn.textContent = 'Snooze ' + snoozeMins + 'm';
      snoozeBtn.onclick = function(e) { e.stopPropagation(); _snoozeNotifInView(notif.id, snoozeMins); };
      btnWrap.appendChild(snoozeBtn);

      var dismissBtn = document.createElement('button');
      dismissBtn.className = 'action-button';
      dismissBtn.style.cssText = 'font-size:0.85em;padding:5px 12px;margin:0;width:auto;';
      dismissBtn.textContent = 'Dismiss';
      dismissBtn.onclick = function(e) { e.stopPropagation(); _dismissNotifInView(notif.id); };
      btnWrap.appendChild(dismissBtn);
    }
  } else if (notif.notification_type === 'email') {
    // Email notifications: just Dismiss (no Accept/Decline)
    if (isUnread) {
      var emailDismissBtn = document.createElement('button');
      emailDismissBtn.className = 'action-button';
      emailDismissBtn.style.cssText = 'font-size:0.85em;padding:5px 12px;margin:0;width:auto;';
      emailDismissBtn.textContent = 'Dismiss';
      emailDismissBtn.onclick = function(e) { e.stopPropagation(); _dismissNotifInView(notif.id); };
      btnWrap.appendChild(emailDismissBtn);
    }
  } else if (notif.notification_type === 'calendar_invite') {
    // Calendar invite: Accept / Decline pill
    var pill = document.createElement('div');
    pill.className = 'cwoc-pill-toggle';
    pill.style.cssText = 'font-size:0.8em;flex-shrink:0;';
    var acceptOpt = document.createElement('span');
    acceptOpt.dataset.val = 'accepted';
    acceptOpt.textContent = '✓ Accept';
    acceptOpt.className = notif.status === 'accepted' ? 'pill-active' : (notif.status === 'pending' ? '' : 'pill-inactive');
    acceptOpt.onclick = function(e) { e.stopPropagation(); _respondNotifInView(notif.id, 'accepted'); };
    pill.appendChild(acceptOpt);
    var declineOpt = document.createElement('span');
    declineOpt.dataset.val = 'declined';
    declineOpt.textContent = '✕ Decline';
    declineOpt.className = notif.status === 'declined' ? 'pill-active' : (notif.status === 'pending' ? '' : 'pill-inactive');
    declineOpt.onclick = function(e) { e.stopPropagation(); _respondNotifInView(notif.id, 'declined'); };
    pill.appendChild(declineOpt);
    btnWrap.appendChild(pill);
  } else {
    // Sharing notifications (invited/assigned): Accept / Decline pill
    var pill = document.createElement('div');
    pill.className = 'cwoc-pill-toggle';
    pill.style.cssText = 'font-size:0.8em;flex-shrink:0;';
    var acceptOpt = document.createElement('span');
    acceptOpt.dataset.val = 'accepted';
    acceptOpt.textContent = '✓ Accept';
    acceptOpt.className = notif.status === 'accepted' ? 'pill-active' : (notif.status === 'pending' ? '' : 'pill-inactive');
    acceptOpt.onclick = function(e) { e.stopPropagation(); _respondNotifInView(notif.id, 'accepted'); };
    pill.appendChild(acceptOpt);
    var declineOpt = document.createElement('span');
    declineOpt.dataset.val = 'declined';
    declineOpt.textContent = '✕ Decline';
    declineOpt.className = notif.status === 'declined' ? 'pill-active' : (notif.status === 'pending' ? '' : 'pill-inactive');
    declineOpt.onclick = function(e) { e.stopPropagation(); _respondNotifInView(notif.id, 'declined'); };
    pill.appendChild(declineOpt);
    btnWrap.appendChild(pill);
  }

  // Delete button (always present)
  var delBtn = document.createElement('button');
  delBtn.className = 'action-button';
  delBtn.style.cssText = 'font-size:0.85em;padding:5px 8px;margin:0;opacity:0.6;width:auto;';
  delBtn.textContent = '🗑️';
  delBtn.title = 'Delete permanently';
  delBtn.onclick = function(e) { e.stopPropagation(); _deleteNotifInView(notif.id); };
  btnWrap.appendChild(delBtn);

  card.appendChild(btnWrap);

  // Double-click to open chit
  if (notif.chit_id) {
    card.addEventListener('dblclick', function() {
      if (typeof storePreviousState === 'function') storePreviousState();
      window.location.href = '/editor?id=' + encodeURIComponent(notif.chit_id);
    });
  }

  return card;
}

async function _respondNotifInView(notifId, status) {
  try {
    var resp = await fetch('/api/notifications/' + encodeURIComponent(notifId), {
      method: 'PATCH',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ status: status })
    });
    if (resp.ok) {
      _displayNotificationsView();
      // Update sidebar/profile badge
      if (typeof _fetchNotifications === 'function') _fetchNotifications();
      if (typeof _fetchProfileNotifications === 'function') _fetchProfileNotifications();
    }
  } catch (e) { console.error('Failed to respond to notification:', e); }
}

async function _dismissNotifInView(notifId) {
  try {
    var resp = await fetch('/api/notifications/' + encodeURIComponent(notifId), {
      method: 'PATCH',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ status: 'dismissed' })
    });
    if (resp.ok) {
      _displayNotificationsView();
      if (typeof _fetchNotifications === 'function') _fetchNotifications();
      if (typeof _fetchProfileNotifications === 'function') _fetchProfileNotifications();
    }
  } catch (e) { console.error('Failed to dismiss notification:', e); }
}

async function _deleteNotifInView(notifId) {
  try {
    var resp = await fetch('/api/notifications/' + encodeURIComponent(notifId), {
      method: 'DELETE'
    });
    if (resp.ok) {
      _displayNotificationsView();
      if (typeof _fetchNotifications === 'function') _fetchNotifications();
      if (typeof _fetchProfileNotifications === 'function') _fetchProfileNotifications();
    }
  } catch (e) { console.error('Failed to delete notification:', e); }
}

async function _clearAddressedNotifsInView() {
  try {
    var deviceParam = (typeof _isMobileOverlay === 'function' && _isMobileOverlay()) ? '?device=mobile' : '?device=desktop';
    var resp = await fetch('/api/notifications' + deviceParam);
    if (!resp.ok) return;
    var all = await resp.json();
    var addressed = all.filter(function(n) { return n.status !== 'pending'; });
    for (var i = 0; i < addressed.length; i++) {
      await fetch('/api/notifications/' + encodeURIComponent(addressed[i].id), { method: 'DELETE' });
    }
    _displayNotificationsView();
    if (typeof _fetchNotifications === 'function') _fetchNotifications();
    if (typeof _fetchProfileNotifications === 'function') _fetchProfileNotifications();
  } catch (e) { console.error('Failed to clear addressed notifications:', e); }
}

async function _snoozeNotifInView(notifId, minutes) {
  try {
    var resp = await fetch('/api/notifications/' + encodeURIComponent(notifId) + '/snooze', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ minutes: minutes })
    });
    if (resp.ok) {
      if (typeof cwocToast === 'function') cwocToast('Snoozed for ' + minutes + ' minutes', 'info');
      _displayNotificationsView();
      if (typeof _fetchNotifications === 'function') _fetchNotifications();
      if (typeof _fetchProfileNotifications === 'function') _fetchProfileNotifications();
    }
  } catch (e) { console.error('Failed to snooze notification:', e); }
}
