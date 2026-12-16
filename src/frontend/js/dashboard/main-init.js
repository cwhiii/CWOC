/**
 * main-init.js — Application initialization and core orchestration for the dashboard.
 *
 * Contains:
 *   - DOMContentLoaded handler (app startup)
 *   - displayChits orchestrator (main render dispatcher)
 *   - fetchChits (API data loading)
 *   - Filter application (_applySort, _applyMultiSelectFilters, _applyArchiveFilter)
 *   - Chit display options (_applyChitDisplayOptions, _updateTabCounts)
 *   - UI state persistence (storePreviousState, _restoreUIState)
 *   - Resize handling (_onDebouncedResize, _getBreakpointCategory, _checkTabOverflow)
 *   - Weather refresh scheduling (_scheduleWeatherRefresh)
 *   - Keyboard event dispatcher (hotkey state machine)
 *   - Mobile swipe navigation
 *
 * Depends on globals from main.js: currentTab, chits, currentWeekStart, currentView,
 *   currentSortField, currentSortDir, _hotkeyMode, _cachedTagObjects, _chitOptions,
 *   _snoozeRegistry, _defaultFilters, _weekViewDayOffset, previousState,
 *   _globalSearchResults, _globalSearchQuery
 * Depends on all other main-*.js sub-scripts for view rendering and sidebar/hotkey functions.
 */

/* ── Omni View state ─────────────────────────────────────────────────────── */
var _omniViewActive = false;

/* ── Breakpoint state ────────────────────────────────────────────────────── */
let _lastBreakpointCategory = null;
let _resizeDebounceTimer = null;

/** Return the current breakpoint category based on viewport width. */
function _getBreakpointCategory() {
  var w = window.innerWidth;
  if (w <= 480) return 'mobile';
  if (w <= 768) return 'tablet';
  return 'desktop';
}

/** Debounced resize handler — only re-renders when viewport crosses a breakpoint boundary. */
function _onDebouncedResize() {
  clearTimeout(_resizeDebounceTimer);
  _resizeDebounceTimer = setTimeout(function() {
    _checkTabOverflow();
    var category = _getBreakpointCategory();
    if (category !== _lastBreakpointCategory) {
      _lastBreakpointCategory = category;
      _weekViewDayOffset = 0;
      displayChits();
    }
  }, 200);
}

/* ── Tab overflow detection ──────────────────────────────────────────────── */

/** Reorder the tab bar based on the user's saved view_order setting and hide excluded tabs. */
function _applyViewOrder(viewOrder) {
  if (!viewOrder) return;
  var order = viewOrder;
  if (typeof order === 'string') {
    try { order = JSON.parse(order); } catch (e) { return; }
  }
  if (!Array.isArray(order)) return;
  window._cwocViewOrder = order; // used by the mobile Views panel (shared.js)

  var tabsContainer = document.getElementById('cwoc-tabs');
  if (!tabsContainer) return;

  var allTabs = Array.from(tabsContainer.querySelectorAll('.tab'));
  // Build a map from tab name to DOM element (using the onclick attribute)
  var tabMap = {};
  allTabs.forEach(function(tab) {
    var onclick = tab.getAttribute('onclick') || '';
    var match = onclick.match(/filterChits\('([^']+)'\)/);
    if (match) tabMap[match[1]] = tab;
  });

  // Reorder: place tabs in the specified order
  order.forEach(function(viewName) {
    if (tabMap[viewName]) {
      tabMap[viewName].style.display = '';
      tabsContainer.appendChild(tabMap[viewName]);
      delete tabMap[viewName];
    }
  });

  // Hide tabs not in the order (but keep Search always visible at the end)
  Object.keys(tabMap).forEach(function(key) {
    if (key === 'Search') {
      tabMap[key].style.display = '';
      tabsContainer.appendChild(tabMap[key]);
    } else {
      tabMap[key].style.display = 'none';
      tabsContainer.appendChild(tabMap[key]);
    }
  });
}

function _checkTabOverflow() {
  var tabs = document.getElementById('cwoc-tabs');
  if (!tabs) return;
  var allTabs = Array.from(tabs.querySelectorAll('.tab'));
  if (allTabs.length === 0) return;

  // Reset to full labels
  tabs.classList.remove('icon-only');
  allTabs.forEach(function(t) { t.style.paddingLeft = ''; t.style.paddingRight = ''; });
  void tabs.offsetWidth; // force reflow

  // Check if all tabs fit with full labels
  if (tabs.scrollWidth <= tabs.clientWidth + 2) return;

  // Try reducing padding gradually (keeps labels visible, just tighter)
  for (var pad = 18; pad >= 8; pad -= 2) {
    allTabs.forEach(function(t) { t.style.paddingLeft = pad + 'px'; t.style.paddingRight = pad + 'px'; });
    void tabs.offsetWidth;
    if (tabs.scrollWidth <= tabs.clientWidth + 2) return;
  }

  // Still doesn't fit — hide labels entirely (icon-only)
  tabs.classList.add('icon-only');
  allTabs.forEach(function(t) { t.style.paddingLeft = ''; t.style.paddingRight = ''; });
}

/* ── Filter application ──────────────────────────────────────────────────── */
function _applyArchiveFilter(chitList) {
  const showPinned   = document.getElementById('show-pinned')?.checked ?? true;
  const showArchived = document.getElementById('show-archived')?.checked ?? true;
  const showUnmarked = document.getElementById('show-unmarked')?.checked ?? true;

  if (showPinned && showArchived && showUnmarked) return chitList;
  if (!showPinned && !showArchived && !showUnmarked) return chitList;

  return chitList.filter((c) => {
    const isPinned   = !!c.pinned;
    const isArchived = !!c.archived;
    const isUnmarked = !isPinned && !isArchived;
    return (isPinned && showPinned) || (isArchived && showArchived) || (isUnmarked && showUnmarked);
  });
}

/* ── Filter value getters are in main-sidebar.js ─────────────────────────── */

function _applyMultiSelectFilters(chitList) {
  let result = chitList;

  const statuses = _getSelectedStatuses();
  if (statuses.length > 0) {
    result = result.filter(c => c.status && statuses.includes(c.status));
  }

  // Tag filter — uses the shared function for all cases
  result = result.filter(c => cwocChitPassesTagFilter(c.tags));

  const priorities = _getSelectedPriorities();
  if (priorities.length > 0) {
    result = result.filter(c => c.priority && priorities.includes(c.priority));
  }

  // People filter
  const selectedPeople = window._sidebarPeopleSelection || [];
  if (selectedPeople.length > 0) {
    result = result.filter(c => {
      const people = c.people || [];
      return selectedPeople.some(name => people.includes(name));
    });
  }

  // Sharing filters (Requirement 7.2, 7.3, 7.4)
  var sharedWithMe = document.getElementById('filter-shared-with-me');
  var sharedByMe = document.getElementById('filter-shared-by-me');
  var sharedWithMeActive = sharedWithMe && sharedWithMe.checked;
  var sharedByMeActive = sharedByMe && sharedByMe.checked;

  if (sharedWithMeActive || sharedByMeActive) {
    var currentUser = typeof getCurrentUser === 'function' ? getCurrentUser() : null;
    var currentUserId = currentUser ? currentUser.user_id : null;

    result = result.filter(function(c) {
      var matchesWithMe = false;
      var matchesByMe = false;

      if (sharedWithMeActive && currentUserId) {
        // Shared with me: _shared is true and user is not the owner
        matchesWithMe = c._shared === true && c.owner_id !== currentUserId;
      }

      if (sharedByMeActive && currentUserId) {
        // Shared by me: owned by current user with at least one share entry
        var shares = Array.isArray(c.shares) ? c.shares : [];
        matchesByMe = c.owner_id === currentUserId && shares.length > 0;
      }

      // If both filters are active, show chits matching either condition (union)
      if (sharedWithMeActive && sharedByMeActive) return matchesWithMe || matchesByMe;
      if (sharedWithMeActive) return matchesWithMe;
      if (sharedByMeActive) return matchesByMe;
      return true;
    });
  }

  // Project filter — only show children of the selected project (+ the project itself)
  var selectedProjectId = typeof _getSelectedProjectId === 'function' ? _getSelectedProjectId() : '';
  if (selectedProjectId) {
    var allChits = typeof chits !== 'undefined' ? chits : [];

    if (selectedProjectId === '__any__') {
      // Show only chits that belong to ANY project (are in some project's child_chits)
      var allChildIds = new Set();
      allChits.forEach(function(c) {
        if (c.is_project_master && Array.isArray(c.child_chits)) {
          c.child_chits.forEach(function(id) { allChildIds.add(id); });
        }
      });
      result = result.filter(function(c) { return allChildIds.has(c.id) || c.is_project_master; });
    } else if (selectedProjectId === '__none__') {
      // Show only chits that do NOT belong to any project
      var allChildIds2 = new Set();
      allChits.forEach(function(c) {
        if (c.is_project_master && Array.isArray(c.child_chits)) {
          c.child_chits.forEach(function(id) { allChildIds2.add(id); });
        }
      });
      result = result.filter(function(c) { return !allChildIds2.has(c.id) && !c.is_project_master; });
    } else {
      // Specific project — show its children + the project master itself
      var projectMaster = allChits.find(function(c) { return c.id === selectedProjectId; });
      if (projectMaster) {
        var childIds = Array.isArray(projectMaster.child_chits) ? projectMaster.child_chits : [];
        var allowedIds = new Set(childIds);
        allowedIds.add(selectedProjectId);
        result = result.filter(function(c) { return allowedIds.has(c.id); });
      }
    }
  }

  return result;
}

function _applySort(chitList) {
  if (!currentSortField) return chitList;
  if (currentSortField === 'manual') {
    return applyManualOrder(currentTab, chitList);
  }
  if (currentSortField === 'random') {
    const arr = [...chitList];
    for (let i = arr.length - 1; i > 0; i--) {
      const j = Math.floor(Math.random() * (i + 1));
      [arr[i], arr[j]] = [arr[j], arr[i]];
    }
    return arr;
  }
  if (currentSortField === 'upcoming') {
    return [...chitList].sort((a, b) => {
      // Completed/Rejected always at bottom
      var aTerminal = (a.status === 'Complete' || a.status === 'Rejected');
      var bTerminal = (b.status === 'Complete' || b.status === 'Rejected');
      if (aTerminal && !bTerminal) return 1;
      if (bTerminal && !aTerminal) return -1;
      const aDate = a.due_datetime ? (a._due_datetime_obj || new Date(a.due_datetime)).getTime() : (a.start_datetime ? (a.start_datetime_obj || new Date(a.start_datetime)).getTime() : Infinity);
      const bDate = b.due_datetime ? (b._due_datetime_obj || new Date(b.due_datetime)).getTime() : (b.start_datetime ? (b.start_datetime_obj || new Date(b.start_datetime)).getTime() : Infinity);
      return aDate - bDate;
    });
  }
  const nullLast = currentSortDir === 'asc' ? Infinity : -Infinity;
  return [...chitList].sort((a, b) => {
    let valA, valB;
    if (currentSortField === 'title') {
      valA = a.title ? a.title.toLowerCase() : null;
      valB = b.title ? b.title.toLowerCase() : null;
      if (valA === null && valB === null) return 0;
      if (valA === null) return 1;
      if (valB === null) return -1;
    } else if (currentSortField === 'start') {
      valA = a.start_datetime ? (a.start_datetime_obj || new Date(a.start_datetime)).getTime() : nullLast;
      valB = b.start_datetime ? (b.start_datetime_obj || new Date(b.start_datetime)).getTime() : nullLast;
    } else if (currentSortField === 'due') {
      valA = a.due_datetime ? (a._due_datetime_obj || new Date(a.due_datetime)).getTime() : nullLast;
      valB = b.due_datetime ? (b._due_datetime_obj || new Date(b.due_datetime)).getTime() : nullLast;
    } else if (currentSortField === 'updated') {
      valA = a.modified_datetime ? new Date(a.modified_datetime).getTime() : nullLast;
      valB = b.modified_datetime ? new Date(b.modified_datetime).getTime() : nullLast;
    } else if (currentSortField === 'created') {
      valA = a.created_datetime ? new Date(a.created_datetime).getTime() : nullLast;
      valB = b.created_datetime ? new Date(b.created_datetime).getTime() : nullLast;
    } else if (currentSortField === 'status') {
      const order = { 'ToDo': 1, 'In Progress': 2, 'Blocked': 3, 'Complete': 4, 'Rejected': 5 };
      valA = order[a.status] || 99;
      valB = order[b.status] || 99;
    }
    if (valA < valB) return currentSortDir === 'asc' ? -1 : 1;
    if (valA > valB) return currentSortDir === 'asc' ? 1 : -1;
    return 0;
  });
}


/* ── UI state persistence ────────────────────────────────────────────────── */
function storePreviousState() {
  previousState = { tab: currentTab, view: currentView };
  // Save the current tab separately so the editor knows which view we came from
  localStorage.setItem('cwoc_source_tab', currentTab);
  // Also save the tasks view mode so the editor can auto-enable habit mode
  if (typeof _tasksViewMode !== 'undefined') {
    localStorage.setItem('cwoc_source_tasks_mode', _tasksViewMode);
  }
  // Save full UI state to localStorage for restoration after editor
  const state = {
    tab: currentTab,
    view: currentView,
    weekStart: currentWeekStart ? currentWeekStart.toISOString() : null,
    sortField: currentSortField,
    sortDir: currentSortDir,
    search: document.getElementById('search')?.value || '',
    statusFilters: Array.from(document.querySelectorAll('#status-multi input:checked')).map(cb => cb.value),
    labelFilters: (window._sidebarTagSelection || []).slice(),
    priorityFilters: Array.from(document.querySelectorAll('#priority-multi input:checked')).map(cb => cb.value),
    showPinned: document.getElementById('show-pinned')?.checked ?? true,
    showArchived: document.getElementById('show-archived')?.checked ?? false,
    showUnmarked: document.getElementById('show-unmarked')?.checked ?? true,
    showPastDue: document.getElementById('show-past-due')?.checked ?? true,
    showComplete: document.getElementById('show-complete')?.checked ?? true,
    showDeclined: document.getElementById('show-declined')?.checked ?? true,
    hideEmailReceived: document.getElementById('show-email-received')?.checked ?? false,
    hideEmailSent: document.getElementById('show-email-sent')?.checked ?? false,
    highlightOverdue: document.getElementById('highlight-overdue')?.checked ?? true,
    highlightBlocked: document.getElementById('highlight-blocked')?.checked ?? true,
  };
  localStorage.setItem('cwoc_ui_state', JSON.stringify(state));
}

/* ── Calendar event helpers are in main-calendar.js ──────────────────────── */

function _restoreUIState() {
  try {
    // sessionStorage refresh state is always the most recent (saved on every displayChits call)
    var refreshRaw = null;
    try { refreshRaw = sessionStorage.getItem('cwoc_refresh_state'); } catch (e) { /* ignore */ }
    var rs = refreshRaw ? JSON.parse(refreshRaw) : null;

    // localStorage ui state is saved before navigating away (editor, settings, etc.)
    // It contains richer data (filters, search, toggles) but may be stale for tab/view/period
    const raw = localStorage.getItem('cwoc_ui_state');
    var state = null;
    if (raw) {
      state = JSON.parse(raw);
      localStorage.removeItem('cwoc_ui_state'); // one-time restore
    }

    // Nothing to restore at all
    if (!rs && !state) return false;

    // Restore tab/view/period from sessionStorage first (most recent), fall back to localStorage
    if (rs) {
      if (rs.tab) currentTab = rs.tab;
      if (rs.view) currentView = rs.view;
      if (rs.weekStart) currentWeekStart = new Date(rs.weekStart);
      if (rs.sortField !== undefined) currentSortField = rs.sortField || null;
      if (rs.sortDir) currentSortDir = rs.sortDir;
    } else if (state) {
      if (state.tab) currentTab = state.tab;
      if (state.view) currentView = state.view;
      if (state.weekStart) currentWeekStart = new Date(state.weekStart);
      if (state.sortField !== undefined) currentSortField = state.sortField;
      if (state.sortDir) currentSortDir = state.sortDir;
    }

    // Update tab highlight
    document.querySelectorAll('.tab').forEach(function(t) { t.classList.remove('active'); });
    if (currentTab === 'Omni') {
      _omniViewActive = true;
    } else {
      var activeTab = document.querySelector(".tab[onclick=\"filterChits('" + currentTab + "')\"]");
      if (activeTab) activeTab.classList.add('active');
    }

    // Update favicon for restored tab
    if (typeof _updateFavicon === 'function') _updateFavicon(currentTab);

    // Restore period select
    var periodSel = document.getElementById('period-select');
    if (periodSel) periodSel.value = currentView;

    // Restore sort UI
    var sortSel = document.getElementById('sort-select');
    if (sortSel && currentSortField) sortSel.value = currentSortField;
    _updateSortUI();

    // If no sort field was restored from session state, try backend preference
    if (!currentSortField && typeof getSortPreference === 'function') {
      var pref = getSortPreference(_sortPrefKey());
      if (pref && pref.field) {
        currentSortField = pref.field;
        currentSortDir = pref.dir || 'asc';
        if (sortSel) sortSel.value = currentSortField;
        _updateSortUI();
      }
    }
    // Show the right Order options for this view (Independent alerts: Manual / Time)
    _applySortOptionsForContext();

    // If we have full state from editor return, also restore filters/search/toggles
    if (state) {
      // Restore search
      const search = document.getElementById('search');
      if (search && state.search) search.value = state.search;

      // Restore status checkboxes
      if (state.statusFilters) {
        document.querySelectorAll('#status-multi input[type="checkbox"]').forEach(cb => {
          cb.checked = state.statusFilters.includes(cb.value);
        });
      }

      // Restore priority checkboxes
      if (state.priorityFilters) {
        document.querySelectorAll('#priority-multi input[type="checkbox"]').forEach(cb => {
          cb.checked = state.priorityFilters.includes(cb.value);
        });
      }

      // Restore archive/pinned toggles
      const sp = document.getElementById('show-pinned');
      const sa = document.getElementById('show-archived');
      const su = document.getElementById('show-unmarked');
      if (sp) sp.checked = state.showPinned ?? true;
      if (sa) sa.checked = state.showArchived ?? false;
      if (su) su.checked = state.showUnmarked ?? true;
      const hpd = document.getElementById('show-past-due');
      if (hpd) hpd.checked = state.showPastDue ?? true;
      const hc = document.getElementById('show-complete');
      if (hc) hc.checked = state.showComplete ?? true;
      const hd = document.getElementById('show-declined');
      if (hd) hd.checked = state.showDeclined ?? true;
      const her = document.getElementById('show-email-received');
      if (her) her.checked = state.hideEmailReceived ?? false;
      const hes = document.getElementById('show-email-sent');
      if (hes) hes.checked = state.hideEmailSent ?? false;
      const hlO = document.getElementById('highlight-overdue');
      if (hlO && state.highlightOverdue !== undefined) hlO.checked = state.highlightOverdue;
      const hlB = document.getElementById('highlight-blocked');
      if (hlB && state.highlightBlocked !== undefined) hlB.checked = state.highlightBlocked;

      // Restore label filters after they load
      if (state.labelFilters && state.labelFilters.length > 0) {
        window._pendingLabelFilters = state.labelFilters;
      }

      // Auto-expand sidebar filter groups that have active filters
      if (state.statusFilters && state.statusFilters.some(v => v !== '')) {
        expandFilterGroup('filter-status');
      }
      if (state.priorityFilters && state.priorityFilters.some(v => v !== '')) {
        expandFilterGroup('filter-priority');
      }
      if (state.labelFilters && state.labelFilters.length > 0) {
        expandFilterGroup('filter-label');
      }
      if (state.showArchived || !state.showPinned || !state.showUnmarked || state.showPastDue === false || state.showComplete === false || state.showDeclined === false || state.hideEmailReceived === false || state.hideEmailSent === false || state.highlightOverdue === false || state.highlightBlocked === false) {
        expandFilterGroup('filter-archive');
      }
    }

    // Show/hide sections based on tab
    const periodSection = document.getElementById('section-period');
    const yearWeekContainer = document.getElementById('year-week-container');
    const orderSection = document.getElementById('section-order');
    if (periodSection) periodSection.style.display = (currentTab === 'Calendar') ? '' : 'none';
    if (yearWeekContainer) yearWeekContainer.style.display = (currentTab === 'Calendar') ? '' : 'none';
    if (orderSection) orderSection.style.display = (currentTab === 'Calendar' || currentTab === 'Indicators' || currentTab === 'Email') ? 'none' : '';
    const kanbanSectionRestore = document.getElementById('section-kanban');
    if (kanbanSectionRestore) kanbanSectionRestore.style.display = (currentTab === 'Projects') ? '' : 'none';
    const calOptsRestore2 = document.getElementById('section-cal-options');
    if (calOptsRestore2) calOptsRestore2.style.display = (currentTab === 'Calendar' && currentView === 'Month') ? '' : 'none';
    const indSectionRestore = document.getElementById('section-indicators');
    if (indSectionRestore) indSectionRestore.style.display = (currentTab === 'Indicators') ? '' : 'none';
    const filtersSectionRestore = document.getElementById('section-filters');
    if (filtersSectionRestore && currentTab === 'Indicators') filtersSectionRestore.style.display = 'none';
    const alarmsSectionRestore = document.getElementById('section-alarms-mode');
    if (alarmsSectionRestore) alarmsSectionRestore.style.display = (currentTab === 'Alarms') ? '' : 'none';
    const tasksSectionRestore = document.getElementById('section-tasks-mode');
    if (tasksSectionRestore) tasksSectionRestore.style.display = (currentTab === 'Tasks') ? '' : 'none';
    // Sync tasks mode button highlighting to match restored _tasksViewMode
    if (currentTab === 'Tasks' && typeof _tasksViewMode !== 'undefined' && _tasksViewMode !== 'tasks') {
      var _tmBtnsR = ['tasks', 'habits', 'assigned', 'timeline'];
      _tmBtnsR.forEach(function(m) {
        var btn = document.getElementById('tasks-mode-' + m);
        if (btn) { btn.style.background = (m === _tasksViewMode) ? 'ivory' : ''; btn.style.color = (m === _tasksViewMode) ? '#3b1f0a' : ''; }
      });
    }
    // Show timeline controls if in timeline mode
    var _tlCtrlRestore = document.getElementById('section-timeline-controls');
    if (_tlCtrlRestore) _tlCtrlRestore.style.display = (currentTab === 'Tasks' && typeof _tasksViewMode !== 'undefined' && _tasksViewMode === 'timeline') ? '' : 'none';
    // Restore email sidebar visibility
    if (typeof _updateEmailSidebarVisibility === 'function') _updateEmailSidebarVisibility(currentTab);

    // Update favicon to match restored tab
    if (typeof _updateFavicon === 'function') _updateFavicon(currentTab);

    return true;
  } catch (e) {
    return false;
  }
}

/**
 * Check for a pending delete-undo from the editor.
 * If the editor deleted a chit and stored undo info in sessionStorage,
 * show the undo toast on the dashboard so the user can restore it.
 */
function _checkPendingDeleteUndo() {
  try {
    var raw = sessionStorage.getItem('cwoc_pending_undo');
    if (!raw) return;
    sessionStorage.removeItem('cwoc_pending_undo');
    var info = JSON.parse(raw);
    if (!info || !info.id) return;
    // Only honour if the delete happened within the last 15 seconds
    if (Date.now() - (info.time || 0) > 15000) return;
    _showDeleteUndoToast(info.id, info.title, null, function () {
      fetch('/api/trash/' + info.id + '/restore', { method: 'POST' })
        .then(function () { fetchChits(); })
        .catch(function (err) { console.error('Undo restore failed:', err); });
    });
  } catch (e) { /* ignore */ }
}

/* ── Sort preference sync helpers ─────────────────────────────────────────── */

/**
 * Wait for sort preferences and sort orders to finish loading from the server.
 * Returns a Promise that resolves once both are ready (or after a timeout).
 */
function _waitForSortPrefs() {
  var _wsStart = performance.now();
  var prefs = window._sortPrefsReady || Promise.resolve();
  var orders = window._sortOrdersReady || Promise.resolve();
  // Race against a timeout so we never block rendering for more than 2s
  var timeout = new Promise(function(resolve) { setTimeout(resolve, 2000); });
  return Promise.race([Promise.all([prefs, orders]), timeout]).then(function(result) {
    console.log('[PERF] _waitForSortPrefs resolved in ' + (performance.now() - _wsStart).toFixed(0) + 'ms' + (result === undefined ? ' (TIMEOUT!)' : ''));
    return result;
  });
}

/**
 * Apply the server-synced sort preference for the current tab.
 * Called after sort prefs have loaded to ensure the first render uses the correct sort.
 */
function _applySortPrefForCurrentTab() {
  if (typeof getSortPreference !== 'function') return;
  // The Independent alerts board defaults to Manual before prefs load, so always
  // re-read its saved choice once prefs arrive.
  if (_isIndependentAlertsView()) { _restoreSortForContext(); return; }
  if (currentSortField) return; // Already set (e.g., from session restore)
  var pref = getSortPreference(_sortPrefKey());
  if (pref && pref.field) {
    currentSortField = pref.field;
    currentSortDir = pref.dir || 'asc';
    var sortSel = document.getElementById('sort-select');
    if (sortSel) sortSel.value = currentSortField;
    _updateSortUI();
  }
  _applySortOptionsForContext();
}

/* ── Targeted Sync Updates ───────────────────────────────────────────────── */
// Instead of re-fetching ALL chits and rebuilding the entire DOM on every sync
// message, these functions fetch only the changed chit and patch it in place.

/**
 * Fetch a single chit by ID and patch it into the in-memory chits array.
 * Only calls displayChits() if the chit data actually changed or is new.
 * Preserves scroll position to avoid jarring visual jumps.
 */
function _syncPatchSingleChit(chitId) {
  fetch('/api/chit/' + encodeURIComponent(chitId))
    .then(function(r) {
      if (r.status === 404) {
        // Chit was deleted — remove from array and re-render only if it was visible
        var idx = chits.findIndex(function(c) { return c.id === chitId; });
        if (idx !== -1) {
          chits.splice(idx, 1);
          if (typeof _emailInvalidateThreadCache === 'function') _emailInvalidateThreadCache();
          if (typeof _emailInvalidateDomCache === 'function') _emailInvalidateDomCache();
          _syncRemoveChitFromDOM(chitId);
        }
        return;
      }
      if (!r.ok) throw new Error('HTTP ' + r.status);
      return r.json();
    })
    .then(function(updatedChit) {
      if (!updatedChit) return;

      // Apply timezone conversion (same as fetchChits does)
      _syncApplyTimezone(updatedChit);

      // Find existing chit in array
      var idx = chits.findIndex(function(c) { return c.id === chitId; });

      if (idx === -1) {
        // New chit — add to array and re-render
        chits.push(updatedChit);
        _computePrerequisiteFlags(chits);
        if (typeof _emailInvalidateThreadCache === 'function') _emailInvalidateThreadCache();
        if (typeof _emailInvalidateDomCache === 'function') _emailInvalidateDomCache();
        _syncDisplayChitsPreserved();
        return;
      }

      // Existing chit — check if anything actually changed
      var existing = chits[idx];
      if (_syncChitUnchanged(existing, updatedChit)) {
        return; // Nothing changed — don't touch the DOM
      }

      // Update in-memory array
      // Preserve client-side flags that aren't in the API response
      if (existing._shared) updatedChit._shared = true;
      if (existing._isBirthday) updatedChit._isBirthday = true;
      chits[idx] = updatedChit;
      _computePrerequisiteFlags(chits);

      // Invalidate email thread cache — chit data changed
      if (typeof _emailInvalidateThreadCache === 'function') _emailInvalidateThreadCache();
      if (typeof _emailInvalidateDomCache === 'function') _emailInvalidateDomCache();

      // Re-render with scroll position preserved
      _syncDisplayChitsPreserved();
    })
    .catch(function(e) {
      console.warn('[Sync] Single-chit patch failed for ' + chitId + ':', e);
    });
}

/**
 * Smart refresh for bulk chits_changed signal.
 * Fetches all chits but only re-renders if the data actually differs.
 */
function _syncSmartRefresh() {
  fetch('/api/chits')
    .then(function(r) {
      if (!r.ok) throw new Error('HTTP ' + r.status);
      return r.json();
    })
    .then(function(newChits) {
      if (!Array.isArray(newChits)) return;

      // Quick check: if count differs, definitely changed
      var ownedChits = chits.filter(function(c) { return !c._shared && !c._isBirthday; });
      if (newChits.length !== ownedChits.length) {
        // Data changed — do a full fetchChits to also get shared/birthday chits
        fetchChits();
        return;
      }

      // Check if any chit's modified_datetime differs
      var existingMap = {};
      ownedChits.forEach(function(c) { existingMap[c.id] = c.modified_datetime; });

      var hasChanges = newChits.some(function(c) {
        return !existingMap[c.id] || existingMap[c.id] !== c.modified_datetime;
      });

      if (hasChanges) {
        fetchChits();
      }
      // If nothing changed, do nothing — no DOM rebuild
    })
    .catch(function(e) {
      console.warn('[Sync] Smart refresh failed:', e);
    });
}

/**
 * Call displayChits() while preserving scroll position.
 * Saves the scroll position of the chit-list container (or the scrollable
 * parent) before re-rendering, then restores it after.
 */
function _syncDisplayChitsPreserved() {
  // Find the scrollable container — could be chit-list itself or a parent
  var listEl = document.getElementById('chit-list');
  var scrollParent = listEl;
  // For calendar views, the scrollable element is .week-view inside chit-list
  var weekView = listEl ? listEl.querySelector('.week-view') : null;
  if (weekView) scrollParent = weekView;

  var scrollTop = scrollParent ? scrollParent.scrollTop : 0;
  var scrollLeft = scrollParent ? scrollParent.scrollLeft : 0;

  displayChits();

  // Restore scroll position after DOM rebuild
  requestAnimationFrame(function() {
    var restored = document.getElementById('chit-list');
    var restoredScroll = restored;
    var restoredWeek = restored ? restored.querySelector('.week-view') : null;
    if (restoredWeek) restoredScroll = restoredWeek;
    if (restoredScroll) {
      restoredScroll.scrollTop = scrollTop;
      restoredScroll.scrollLeft = scrollLeft;
    }
  });
}

/**
 * Remove a single chit's DOM element(s) without full re-render.
 */
function _syncRemoveChitFromDOM(chitId) {
  var elements = document.querySelectorAll('[data-chit-id="' + chitId + '"]');
  if (elements.length > 0) {
    elements.forEach(function(el) { el.remove(); });
  } else {
    // Element not found by selector — might be in a complex view, fall back to re-render
    displayChits();
  }
}

/**
 * Apply timezone conversion to a single chit (mirrors fetchChits logic).
 */
function _syncApplyTimezone(chit) {
  if (_currentTimezone && typeof getChitDisplayTime === 'function') {
    if (chit.start_datetime) {
      var startResult = getChitDisplayTime(chit, 'start_datetime', _currentTimezone);
      if (startResult) {
        chit.start_datetime_obj = startResult.date;
        if (startResult.warning) chit._tzWarning = true;
      } else {
        chit.start_datetime_obj = new Date(chit.start_datetime);
      }
    }
    if (chit.end_datetime) {
      var endResult = getChitDisplayTime(chit, 'end_datetime', _currentTimezone);
      if (endResult) {
        chit.end_datetime_obj = endResult.date;
        if (endResult.warning) chit._tzWarning = true;
      } else {
        chit.end_datetime_obj = new Date(chit.end_datetime);
      }
    }
    if (chit.due_datetime) {
      var dueResult = getChitDisplayTime(chit, 'due_datetime', _currentTimezone);
      if (dueResult) {
        chit._due_datetime_obj = dueResult.date;
        if (dueResult.warning) chit._tzWarning = true;
      }
    }
  } else {
    if (chit.start_datetime) chit.start_datetime_obj = new Date(chit.start_datetime);
    if (chit.end_datetime) chit.end_datetime_obj = new Date(chit.end_datetime);
  }
}

/**
 * Compare two chit objects to see if anything user-visible changed.
 * Returns true if they're effectively the same (no re-render needed).
 */
function _syncChitUnchanged(existing, updated) {
  // Fast path: compare modified_datetime
  if (existing.modified_datetime !== updated.modified_datetime) return false;
  // Also check fields that can change without bumping modified_datetime
  if (existing.status !== updated.status) return false;
  if (existing.title !== updated.title) return false;
  if (existing.start_datetime !== updated.start_datetime) return false;
  if (existing.end_datetime !== updated.end_datetime) return false;
  if (existing.due_datetime !== updated.due_datetime) return false;
  if (existing.pinned !== updated.pinned) return false;
  if (existing.archived !== updated.archived) return false;
  if (existing.snoozed_until !== updated.snoozed_until) return false;
  return true;
}

/* ── Data loading and display orchestration ──────────────────────────────── */
function fetchChits() {
  var _fetchStart = performance.now();
  console.log('[PERF] fetchChits START at ' + _fetchStart.toFixed(0) + 'ms');

  // If this tab is a follower, don't fetch from the API — ask the leader to fetch and broadcast.
  // Exception: on initial page load (chits.length === 0), always fetch to avoid blank screen.
  if (typeof cwocTabSyncIsLeader === 'function' && !cwocTabSyncIsLeader() && chits.length > 0) {
    console.log('[PERF] fetchChits → FOLLOWER tab, requesting leader broadcast');
    if (typeof cwocTabSyncInvalidate === 'function') cwocTabSyncInvalidate();
    return;
  }

  // Show loading spinner on first load (when chit-list is empty)
  const listEl = document.getElementById("chit-list");
  if (listEl && chits.length === 0) {
    listEl.innerHTML = '<div style="text-align:center;padding:3em;opacity:0.5;font-size:1.2em;">⏳ Loading chits…</div>';
  }

  console.log('[PERF] fetchChits → starting 3 parallel fetches');

  // Fetch owned chits and shared chits in parallel
  Promise.all([
    fetch("/api/chits").then(function(r) {
      console.log('[PERF] /api/chits response received: ' + (performance.now() - _fetchStart).toFixed(0) + 'ms, status=' + r.status);
      if (!r.ok) throw new Error('HTTP error! Status: ' + r.status);
      return r.json().then(function(data) {
        console.log('[PERF] /api/chits JSON parsed: ' + (performance.now() - _fetchStart).toFixed(0) + 'ms, ' + (Array.isArray(data) ? data.length : '?') + ' items');
        return data;
      });
    }),
    fetch("/api/shared-chits").then(function(r) {
      console.log('[PERF] /api/shared-chits response received: ' + (performance.now() - _fetchStart).toFixed(0) + 'ms, status=' + r.status);
      if (!r.ok) {
        console.error('[fetchChits] /api/shared-chits returned', r.status);
        return r.text().then(function(t) { console.error('[fetchChits] shared-chits error:', t); return []; });
      }
      return r.json();
    }).catch(function(err) { console.error('[fetchChits] shared-chits fetch error:', err); return []; }),
    fetch("/api/contacts/birthdays").then(function(r) {
      console.log('[PERF] /api/contacts/birthdays response received: ' + (performance.now() - _fetchStart).toFixed(0) + 'ms, status=' + r.status);
      if (!r.ok) return [];
      return r.json();
    }).catch(function(err) { console.error('[fetchChits] birthdays fetch error:', err); return []; })
  ])
    .then(function(results) {
      console.log('[PERF] All 3 fetches complete: ' + (performance.now() - _fetchStart).toFixed(0) + 'ms');
      var ownedChits = Array.isArray(results[0]) ? results[0] : [];
      var sharedChits = Array.isArray(results[1]) ? results[1] : [];
      var birthdayChits = Array.isArray(results[2]) ? results[2] : [];

      cwocNetSuccess();

      // Mark shared chits with _shared flag and merge into the chits array
      var ownedIds = new Set();
      ownedChits.forEach(function(c) { ownedIds.add(c.id); });

      sharedChits.forEach(function(sc) {
        // Skip duplicates (chit already in owned list)
        if (ownedIds.has(sc.id)) return;
        sc._shared = true; // flag for shared chit identification
        ownedChits.push(sc);
      });

      // Merge birthday/anniversary entries (virtual all-day events)
      birthdayChits.forEach(function(bc) {
        bc._isBirthday = true;
        ownedChits.push(bc);
      });

      chits = ownedChits;
      window._projectChildNotFound = null; // Reset missing-child cache on fresh fetch
      console.log('[PERF] Merge complete, starting timezone conversion for ' + chits.length + ' chits: ' + (performance.now() - _fetchStart).toFixed(0) + 'ms');
      chits.forEach(function(chit) {
        // Apply timezone conversion for display
        if (_currentTimezone && typeof getChitDisplayTime === 'function') {
          // start_datetime
          if (chit.start_datetime) {
            var startResult = getChitDisplayTime(chit, 'start_datetime', _currentTimezone);
            if (startResult) {
              chit.start_datetime_obj = startResult.date;
              if (startResult.warning) chit._tzWarning = true;
            } else {
              chit.start_datetime_obj = new Date(chit.start_datetime);
            }
          }
          // end_datetime
          if (chit.end_datetime) {
            var endResult = getChitDisplayTime(chit, 'end_datetime', _currentTimezone);
            if (endResult) {
              chit.end_datetime_obj = endResult.date;
              if (endResult.warning) chit._tzWarning = true;
            } else {
              chit.end_datetime_obj = new Date(chit.end_datetime);
            }
          }
          // due_datetime — store converted object for display
          if (chit.due_datetime) {
            var dueResult = getChitDisplayTime(chit, 'due_datetime', _currentTimezone);
            if (dueResult) {
              chit._due_datetime_obj = dueResult.date;
              if (dueResult.warning) chit._tzWarning = true;
            }
          }
        } else {
          // Fallback: no timezone resolved yet, use raw dates
          if (chit.start_datetime)
            chit.start_datetime_obj = new Date(chit.start_datetime);
          if (chit.end_datetime)
            chit.end_datetime_obj = new Date(chit.end_datetime);
        }
      });
      console.log('[PERF] Timezone conversion done: ' + (performance.now() - _fetchStart).toFixed(0) + 'ms');

      // Compute _hasIncompletePrereqs flag for prerequisite chain indicator
      _computePrerequisiteFlags(chits);
      console.log('[PERF] Prereq flags done: ' + (performance.now() - _fetchStart).toFixed(0) + 'ms');

      console.debug("Fetched chits:", chits.length, "(including", sharedChits.length, "shared)");
      if (!currentWeekStart) currentWeekStart = getWeekStart(new Date());
      updateDateRange();
      _populateProjectFilter();
      // Invalidate email thread cache — fresh data requires recomputation
      if (typeof _emailInvalidateThreadCache === 'function') _emailInvalidateThreadCache();
      // Invalidate email DOM cache — fresh data means cached DOM may be stale
      if (typeof _emailInvalidateDomCache === 'function') _emailInvalidateDomCache();
      console.log('[PERF] Pre-displayChits prep done: ' + (performance.now() - _fetchStart).toFixed(0) + 'ms');
      displayChits();
      console.log('[PERF] displayChits returned: ' + (performance.now() - _fetchStart).toFixed(0) + 'ms');
      restoreSidebarState();
      // Re-check notifications immediately after chits refresh
      if (typeof _globalCheckNotifications === "function") _globalCheckNotifications();
      // Pre-fetch weather for chits with locations (populates cache for all views)
      _prefetchChitWeather(chits);
      // Update email unread badge
      if (typeof _updateEmailBadge === 'function') _updateEmailBadge();
      // Execute weather flash if navigating from weather page
      _executeWeatherFlash();
      // Broadcast chit data to other tabs (leader only)
      if (typeof cwocTabSyncBroadcastChits === 'function') cwocTabSyncBroadcastChits(chits);
      console.log('[PERF] fetchChits TOTAL COMPLETE: ' + (performance.now() - _fetchStart).toFixed(0) + 'ms');
    })
    .catch(function(err) {
      cwocNetFail();
      console.error("Error fetching chits:", err);
      document.getElementById("chit-list").innerHTML =
        '<div class="error-message">' +
        '<h3>Error loading chits</h3>' +
        '<p>' + err.message + '</p>' +
        '<button onclick="fetchChits()">Try Again</button>' +
        '</div>';
      restoreSidebarState();
    });
}

/* ── updateDateRange is in main-calendar.js ──────────────────────────────── */

function displayChits() {
  var _dcPerfStart = performance.now();
  const listContainer = document.getElementById("chit-list");
  if (!listContainer) {
    console.error("Chit list container not found");
    return;
  }

  // Persist current view state to sessionStorage for refresh recovery
  try {
    sessionStorage.setItem('cwoc_refresh_state', JSON.stringify({
      tab: currentTab,
      view: currentView,
      weekStart: currentWeekStart ? currentWeekStart.toISOString() : null,
      sortField: currentSortField,
      sortDir: currentSortDir,
    }));
  } catch (e) { /* ignore */ }

  const searchText = document.getElementById("search")?.value?.toLowerCase() || "";

  // Chits deleted locally (context menu / quick delete) are flagged immediately so the
  // view updates before the server round-trip; undo clears the flag.
  let filteredChits = chits.filter((chit) => {
    if (chit.deleted) return false;
    return chitMatchesSearch(chit, searchText);
  });
  console.log('[PERF] displayChits search filter: ' + (performance.now() - _dcPerfStart).toFixed(1) + 'ms (' + chits.length + ' → ' + filteredChits.length + ' chits)');

  // Apply multi-select filters (status, label, priority)
  filteredChits = _applyMultiSelectFilters(filteredChits);

  // Apply archive/pinned filter
  filteredChits = _applyArchiveFilter(filteredChits);

  // Apply snooze filter — hide snoozed chits unless "show snoozed" is checked
  var _showSnoozedCb = document.getElementById('show-snoozed');
  var _showSnoozed = _showSnoozedCb ? _showSnoozedCb.checked : false;
  if (!_showSnoozed) {
    var _nowMs = Date.now();
    filteredChits = filteredChits.filter(function(c) {
      if (!c.snoozed_until) return true;
      return new Date(c.snoozed_until).getTime() <= _nowMs;
    });
  }

  // Apply show-past-due filter (unchecked = hide past-due items)
  const showPastDue = document.getElementById('show-past-due')?.checked ?? true;
  if (!showPastDue) {
    const now = new Date();
    filteredChits = filteredChits.filter(c => {
      if (!c.due_datetime || c.status === 'Complete' || c.status === 'Rejected') return true;
      var dueDate = c._due_datetime_obj || new Date(c.due_datetime);
      return dueDate >= now;
    });
  }

  // Apply show-complete filter (unchecked = hide complete items)
  const showComplete = document.getElementById('show-complete')?.checked ?? true;
  if (!showComplete) {
    filteredChits = filteredChits.filter(c => c.status !== 'Complete' && c.status !== 'Rejected');
  }

  // Apply show-declined filter (unchecked = hide declined items)
  var _showDeclinedCb = document.getElementById('show-declined');
  if (_showDeclinedCb && !_showDeclinedCb.checked && typeof _isDeclinedByCurrentUser === 'function') {
    filteredChits = filteredChits.filter(function(c) { return !_isDeclinedByCurrentUser(c); });
  }

  // Apply show-habits filter (unchecked = hide habits)
  var _showHabitsCb = document.getElementById('show-habits');
  if (_showHabitsCb && !_showHabitsCb.checked) {
    filteredChits = filteredChits.filter(function(c) { return !c.habit; });
  }

  // Apply show-email filters (hide email chits when unchecked, except in Email view)
  if (currentTab !== 'Email') {
    var _showEmailRecvCb = document.getElementById('show-email-received');
    var _showEmailSentCb = document.getElementById('show-email-sent');
    var showRecv = _showEmailRecvCb ? _showEmailRecvCb.checked : false;
    var showSent = _showEmailSentCb ? _showEmailSentCb.checked : false;
    if (!showRecv || !showSent) {
      filteredChits = filteredChits.filter(function(c) {
        if (!(c.email_message_id || c.email_status)) return true;
        var folder = c.email_folder || '';
        var isSent = (folder === 'sent' || c.email_status === 'sent' || c.email_status === 'draft');
        var isReceived = !isSent;
        if (!showRecv && isReceived) return false;
        if (!showSent && isSent) return false;
        return true;
      });
    }
  }

  // Apply sort
  filteredChits = _applySort(filteredChits);

  // Pinned chits float to top (all views except Calendar)
  if (currentTab !== "Calendar") {
    var pinned = filteredChits.filter(function(c) { return !!c.pinned; });
    var unpinned = filteredChits.filter(function(c) { return !c.pinned; });
    filteredChits = pinned.concat(unpinned);
  }

  // Expand recurring chits for Calendar tab
  if (currentTab === "Calendar") {
    // Exclude chits hidden from calendar (show_on_calendar explicitly false/0)
    filteredChits = filteredChits.filter(function(c) {
      if (c.show_on_calendar === false || c.show_on_calendar === 0) return false;
      return true;
    });

    const rangeStart = new Date(currentWeekStart || new Date());
    rangeStart.setDate(rangeStart.getDate() - 7); // buffer
    const rangeEnd = new Date(rangeStart);
    rangeEnd.setDate(rangeEnd.getDate() + 60); // ~2 months ahead
    let expanded = [];
    filteredChits.forEach(chit => {
      if (chit.recurrence_rule && chit.recurrence_rule.freq) {
        expanded = expanded.concat(expandRecurrence(chit, rangeStart, rangeEnd));
      } else {
        expanded.push(chit);
      }
    });
    filteredChits = expanded;
  }

  // Store expanded chits globally so month drag can find virtual instances
  window._cwocDisplayedChits = filteredChits;

  // Tag the container with the current view for CSS scoping
  listContainer.dataset.view = currentTab.toLowerCase();

  // DOM cache: before any view clears the container, detach email DOM if present
  // This preserves the rendered email list for instant reattach on tab switch back
  if (typeof _emailDomCache !== 'undefined') {
    var existingScrollWrap = listContainer.querySelector('.email-scroll-wrap');
    if (existingScrollWrap) {
      _emailDomCache.scrollTop = existingScrollWrap.scrollTop;
      _emailDomCache.dom = existingScrollWrap;
      existingScrollWrap.remove();
      // Also detach bundle toolbar if present
      var existingBundleToolbar = listContainer.querySelector('.bundle-toolbar');
      if (existingBundleToolbar) {
        _emailDomCache.bundleToolbar = existingBundleToolbar;
        existingBundleToolbar.remove();
      }
    }
    // Cancel any in-progress progressive render when switching away from Email
    if (currentTab !== 'Email' && typeof _emailRenderRafId !== 'undefined' && _emailRenderRafId) {
      cancelAnimationFrame(_emailRenderRafId);
      _emailRenderRafId = null;
    }
  }

  console.log('[PERF] displayChits all filters done: ' + (performance.now() - _dcPerfStart).toFixed(1) + 'ms (' + filteredChits.length + ' chits to render for ' + currentTab + ')');
  var _dcRenderStart = performance.now();

  switch (currentTab) {
    case "Calendar":
      if (currentView === "Week") displayWeekView(filteredChits, { hourStart: _allViewStartHour, hourEnd: _allViewEndHour });
      else if (currentView === "Work") displayWorkView(filteredChits);
      else if (currentView === "Month") displayMonthView(filteredChits);
      else if (currentView === "Itinerary") displayItineraryView(filteredChits);
      else if (currentView === "Day") displayDayView(filteredChits, { hourStart: _allViewStartHour, hourEnd: _allViewEndHour });
      else if (currentView === "Year") displayYearView(filteredChits);
      else if (currentView === "SevenDay") displaySevenDayView(filteredChits, { hourStart: _allViewStartHour, hourEnd: _allViewEndHour });
      else
        listContainer.innerHTML = `<p>${currentView} view not implemented yet.</p>`;
      break;
    case "Checklists":
      displayChecklistView(filteredChits);
      break;
    case "Tasks":
      displayTasksView(filteredChits);
      break;
    case "Notes":
      displayNotesView(filteredChits);
      break;
    case "Notebook":
      displayNotebookView(filteredChits);
      break;
    case "Alarms":
      displayAlarmsView(filteredChits);
      break;
    case "Projects":
      displayProjectsView(filteredChits);
      break;
    case "Indicators":
      displayIndicatorsView();
      return; // Indicators view manages its own rendering
    case "Email":
      displayEmailView(filteredChits);
      break;
    case "Omni":
      displayOmniView(filteredChits);
      break;
    case "Search":
      displaySearchView();
      return; // Search view manages its own rendering; skip post-render steps
    default:
      listContainer.innerHTML = `<p>${currentTab} tab not implemented yet.</p>`;
  }

  // Post-render: apply chit display options (fade past, highlight overdue)
  _applyChitDisplayOptions();
  console.log('[PERF] displayChits render: ' + (performance.now() - _dcRenderStart).toFixed(1) + 'ms | TOTAL: ' + (performance.now() - _dcPerfStart).toFixed(1) + 'ms (tab=' + currentTab + ')');

  // Update tab counts based on currently filtered chits (after search, filters, archive)
  _updateTabCounts(filteredChits);
}

/** Update tab labels with counts of displayed chits per tab. */
function _updateTabCounts(filteredChits) {
  // Remove existing counts if setting is off
  if (!_chitOptions.show_tab_counts) {
    document.querySelectorAll('.tab-count').forEach(el => el.remove());
    return;
  }

  // Deduplicate: only count original chits (skip virtual recurrence instances)
  const unique = filteredChits.filter(c => !c._virtual);

  const counts = {
    Checklists: unique.filter(c => Array.isArray(c.checklist) && c.checklist.some(i => i && i.text && i.text.trim())).length,
    Alarms: unique.filter(c => {
      if (!Array.isArray(c.alerts) || c.alerts.length === 0) return c.alarm || c.notification;
      return c.alerts.length > 0;
    }).length,
    Projects: chits.filter(c => c.is_project_master && !c.deleted && !c.archived).length,
    Tasks: unique.filter(c => c.status || c.due_datetime).length,
    Notes: unique.filter(c => c.note && c.note.trim() !== '').length,
    Notebook: unique.filter(c => (c.note && c.note.trim() !== '') || (Array.isArray(c.checklist) && c.checklist.some(i => i && i.text && i.text.trim()))).length,
    Email: unique.filter(c => c.email_message_id || c.email_status).length,
  };
  document.querySelectorAll('.tab').forEach(tab => {
    const onclick = tab.getAttribute('onclick') || '';
    const match = onclick.match(/filterChits\('(\w+)'\)/);
    if (!match) return;
    const name = match[1];
    // Never show count for Calendar
    if (name === 'Calendar') {
      const existing = tab.querySelector('.tab-count');
      if (existing) existing.remove();
      return;
    }
    const count = counts[name];
    if (count === undefined) return;
    let countSpan = tab.querySelector('.tab-count');
    if (!countSpan) {
      countSpan = document.createElement('span');
      countSpan.className = 'tab-count';
      countSpan.style.cssText = 'font-size:0.75em;opacity:0.6;margin-left:0.2em;';
      tab.appendChild(countSpan);
    }
    countSpan.textContent = `(${count})`;
  });
}

function _applyChitDisplayOptions() {
  const _hlOverdueCb = document.getElementById('highlight-overdue');
  const _hlBlockedCb = document.getElementById('highlight-blocked');
  const anyHighlight = (_hlOverdueCb ? _hlOverdueCb.checked : !!_chitOptions.highlight_overdue_chits)
    || (_hlBlockedCb ? _hlBlockedCb.checked : true);
  if (!_chitOptions.fade_past_chits && !anyHighlight) return;
  const now = new Date();

  // Fade past timed events in calendar
  if (_chitOptions.fade_past_chits && currentTab === 'Calendar') {
    const nowMin = now.getHours() * 60 + now.getMinutes();
    const todayStart = new Date(now.getFullYear(), now.getMonth(), now.getDate());

    document.querySelectorAll('.timed-event, .day-event').forEach(el => {
      const col = el.closest('.day-column') || el.closest('[style*="position:relative"]');
      if (!col) return;
      const isToday = col.classList.contains('today');

      // Determine if this column is a past day by finding its .today sibling
      let isPastDay = false;
      if (!isToday && col.parentElement) {
        const siblings = Array.from(col.parentElement.querySelectorAll('.day-column'));
        const todayIdx = siblings.findIndex(s => s.classList.contains('today'));
        const thisIdx = siblings.indexOf(col);
        if (todayIdx >= 0 && thisIdx >= 0 && thisIdx < todayIdx) isPastDay = true;
        // If no today column visible, check by date data attribute or skip
        if (todayIdx < 0) isPastDay = false; // can't determine, don't fade
      }

      const top = parseInt(el.style.top) || 0;
      const height = parseInt(el.style.height) || 0;
      const endMin = top + height;

      // Only fade if: past day, OR today and event has ended
      if (isPastDay || (isToday && endMin < nowMin)) {
        el.style.opacity = '0.45';
      }
    });

    // Fade past all-day events
    document.querySelectorAll('.all-day-event').forEach(el => {
      const chitId = el.dataset.chitId;
      const chit = chits.find(c => c.id === chitId);
      if (chit) {
        const info = getCalendarDateInfo(chit);
        if (info.hasDate && info.end < now) el.style.opacity = '0.45';
      }
    });

    // Fade past month events
    document.querySelectorAll('.month-event').forEach(el => {
      const dayCell = el.closest('.month-day');
      if (!dayCell || !dayCell.dataset.date) return;
      const cellDate = new Date(dayCell.dataset.date + 'T23:59:59');
      if (cellDate < todayStart) el.style.opacity = '0.45';
    });
  }

  // (Past-chit fading only applies to calendar view — handled above)

  // Highlight overdue and/or blocked chits — single pass handles both + combo
  {
    const overdueColor = (window._cwocSettings && window._cwocSettings.overdue_border_color) || '#b22222';
    const blockedColor = (window._cwocSettings && window._cwocSettings.blocked_border_color) || '#DAA520';
    const highlightOverdue = document.getElementById('highlight-overdue')?.checked ?? !!_chitOptions.highlight_overdue_chits;
    const highlightBlocked = document.getElementById('highlight-blocked')?.checked ?? true;

    if (!highlightOverdue && !highlightBlocked) return;

    document.querySelectorAll('.chit-card[data-chit-id], .timed-event[data-chit-id], .all-day-event[data-chit-id], .month-event[data-chit-id]').forEach(el => {
      const chitId = el.dataset.chitId;
      const chit = chits.find(c => c.id === chitId);
      if (!chit) return;

      const dueTime = chit.due_datetime ? (chit._due_datetime_obj || new Date(chit.due_datetime)) : null;
      const isOverdue = highlightOverdue && dueTime && dueTime < now && chit.status !== 'Complete' && chit.status !== 'Rejected';
      const isBlocked = highlightBlocked && chit.status === 'Blocked';

      if (isOverdue && isBlocked) {
        // Both: alternating dashed border using background-image gradient trick (longer 16px dashes)
        el.style.border = 'none';
        el.style.borderRadius = '4px';
        el.style.outline = 'none';
        el.style.backgroundImage = 'repeating-linear-gradient(90deg, ' + overdueColor + ' 0, ' + overdueColor + ' 16px, ' + blockedColor + ' 16px, ' + blockedColor + ' 32px), ' +
          'repeating-linear-gradient(180deg, ' + overdueColor + ' 0, ' + overdueColor + ' 16px, ' + blockedColor + ' 16px, ' + blockedColor + ' 32px), ' +
          'repeating-linear-gradient(90deg, ' + overdueColor + ' 0, ' + overdueColor + ' 16px, ' + blockedColor + ' 16px, ' + blockedColor + ' 32px), ' +
          'repeating-linear-gradient(180deg, ' + overdueColor + ' 0, ' + overdueColor + ' 16px, ' + blockedColor + ' 16px, ' + blockedColor + ' 32px)';
        el.style.backgroundSize = '100% 3px, 3px 100%, 100% 3px, 3px 100%';
        el.style.backgroundPosition = '0 0, 100% 0, 0 100%, 0 0';
        el.style.backgroundRepeat = 'no-repeat';
        el.style.padding = el.style.padding || '0.5em 0.7em';
        el.style.opacity = '';
      } else if (isOverdue) {
        el.style.border = '3px solid ' + overdueColor;
        el.style.borderRadius = '4px';
        el.style.opacity = '';
      } else if (isBlocked) {
        el.style.border = '3px solid ' + blockedColor;
        el.style.borderRadius = '4px';
      }
    });
  }
}


/* ── Editor Return Single-Chit Refresh ────────────────────────────────────── */
// When returning from the editor after viewing/editing an email, skip the full
// fetchChits() and instead restore the chits snapshot + fetch only the edited chit.

/**
 * Attempt editor return optimization: restore chits from snapshot and fetch
 * only the single edited chit. Returns true if handled, false if full fetch needed.
 */
function _tryEditorReturnRefresh() {
  var chitId = localStorage.getItem('cwoc_editor_return_chit_id');
  var syncOccurred = localStorage.getItem('cwoc_sync_occurred_during_edit');
  var savedScrollTop = localStorage.getItem('cwoc_email_scroll_top');

  // Clean up all keys immediately after reading
  localStorage.removeItem('cwoc_editor_return_chit_id');
  localStorage.removeItem('cwoc_sync_occurred_during_edit');
  localStorage.removeItem('cwoc_email_scroll_top');

  // No editor return signal — do normal fetch
  if (!chitId) {
    // Also clean up any stale snapshot
    try { sessionStorage.removeItem('cwoc_chits_snapshot'); } catch(e) {}
    return false;
  }

  // If a sync event occurred while in the editor, fall back to full fetch
  if (syncOccurred) {
    console.debug('[EditorReturn] Sync occurred during edit — doing full fetchChits()');
    try { sessionStorage.removeItem('cwoc_chits_snapshot'); } catch(e) {}
    fetchChits();
    return true;
  }

  // Try to restore chits from snapshot
  var snapshotRaw = null;
  try { snapshotRaw = sessionStorage.getItem('cwoc_chits_snapshot'); } catch(e) {}
  try { sessionStorage.removeItem('cwoc_chits_snapshot'); } catch(e) {}

  if (!snapshotRaw) {
    console.debug('[EditorReturn] No chits snapshot — doing full fetchChits()');
    fetchChits();
    return true;
  }

  var restoredChits;
  try {
    restoredChits = JSON.parse(snapshotRaw);
  } catch(e) {
    console.warn('[EditorReturn] Failed to parse chits snapshot:', e);
    fetchChits();
    return true;
  }

  if (!Array.isArray(restoredChits) || restoredChits.length === 0) {
    console.debug('[EditorReturn] Empty or invalid snapshot — doing full fetchChits()');
    fetchChits();
    return true;
  }

  // Restore chits array from snapshot
  chits = restoredChits;

  // Apply timezone conversions (same as fetchChits does)
  chits.forEach(function(chit) {
    if (_currentTimezone && typeof getChitDisplayTime === 'function') {
      if (chit.start_datetime) {
        var startResult = getChitDisplayTime(chit, 'start_datetime', _currentTimezone);
        if (startResult) {
          chit.start_datetime_obj = startResult.date;
          if (startResult.warning) chit._tzWarning = true;
        } else {
          chit.start_datetime_obj = new Date(chit.start_datetime);
        }
      }
      if (chit.end_datetime) {
        var endResult = getChitDisplayTime(chit, 'end_datetime', _currentTimezone);
        if (endResult) {
          chit.end_datetime_obj = endResult.date;
          if (endResult.warning) chit._tzWarning = true;
        } else {
          chit.end_datetime_obj = new Date(chit.end_datetime);
        }
      }
      if (chit.due_datetime) {
        var dueResult = getChitDisplayTime(chit, 'due_datetime', _currentTimezone);
        if (dueResult) {
          chit._due_datetime_obj = dueResult.date;
          if (dueResult.warning) chit._tzWarning = true;
        }
      }
    } else {
      if (chit.start_datetime) chit.start_datetime_obj = new Date(chit.start_datetime);
      if (chit.end_datetime) chit.end_datetime_obj = new Date(chit.end_datetime);
    }
  });

  // Compute prerequisite flags
  if (typeof _computePrerequisiteFlags === 'function') _computePrerequisiteFlags(chits);

  console.debug('[EditorReturn] Restored ' + chits.length + ' chits from snapshot, fetching single chit: ' + chitId);

  // Invalidate caches before rendering (data may have changed)
  if (typeof _emailInvalidateThreadCache === 'function') _emailInvalidateThreadCache();
  if (typeof _emailInvalidateDomCache === 'function') _emailInvalidateDomCache();

  // Render immediately with snapshot data (instant perceived load)
  if (!currentWeekStart) currentWeekStart = getWeekStart(new Date());
  updateDateRange();
  displayChits();

  // Now fetch the single edited chit and patch it in
  fetch('/api/chit/' + encodeURIComponent(chitId))
    .then(function(r) {
      if (r.status === 404) {
        // Chit was deleted — remove from array and re-render
        var idx = chits.findIndex(function(c) { return c.id === chitId; });
        if (idx !== -1) {
          chits.splice(idx, 1);
          if (typeof _emailInvalidateThreadCache === 'function') _emailInvalidateThreadCache();
          if (typeof _emailInvalidateDomCache === 'function') _emailInvalidateDomCache();
          displayChits();
        }
        return null;
      }
      if (!r.ok) throw new Error('HTTP ' + r.status);
      return r.json();
    })
    .then(function(updatedChit) {
      if (!updatedChit) return;

      // Apply timezone conversion
      _syncApplyTimezone(updatedChit);

      // Find existing chit in array
      var idx = chits.findIndex(function(c) { return c.id === chitId; });

      if (idx === -1) {
        // New chit (created in editor) — append
        chits.push(updatedChit);
      } else {
        // Existing chit — replace with updated data
        var existing = chits[idx];
        if (existing._shared) updatedChit._shared = true;
        if (existing._isBirthday) updatedChit._isBirthday = true;
        chits[idx] = updatedChit;
      }

      // Recompute prerequisite flags
      if (typeof _computePrerequisiteFlags === 'function') _computePrerequisiteFlags(chits);

      // Invalidate caches and re-render with updated data
      if (typeof _emailInvalidateThreadCache === 'function') _emailInvalidateThreadCache();
      if (typeof _emailInvalidateDomCache === 'function') _emailInvalidateDomCache();
      displayChits();

      // Restore email scroll position after render
      var scrollTopVal = parseInt(savedScrollTop, 10) || 0;
      if (scrollTopVal > 0) {
        requestAnimationFrame(function() {
          var scrollWrap = document.querySelector('.email-scroll-wrap');
          if (scrollWrap) scrollWrap.scrollTop = scrollTopVal;
        });
      }

      // Update email unread badge
      if (typeof _updateEmailBadge === 'function') _updateEmailBadge();
    })
    .catch(function(e) {
      console.warn('[EditorReturn] Single-chit fetch failed, falling back to full fetchChits():', e);
      fetchChits();
    });

  // Restore scroll position for the initial snapshot render too
  var initialScrollTop = parseInt(savedScrollTop, 10) || 0;
  if (initialScrollTop > 0) {
    requestAnimationFrame(function() {
      var scrollWrap = document.querySelector('.email-scroll-wrap');
      if (scrollWrap) scrollWrap.scrollTop = initialScrollTop;
    });
  }

  return true;
}


/* ── DOMContentLoaded — initialization and keyboard event dispatcher ─────── */
document.addEventListener("DOMContentLoaded", function () {
  var _domLoadStart = performance.now();
  console.log('[PERF] DOMContentLoaded START');

  // Initialize the shared sidebar with dashboard-specific callbacks
  // (handles: mobile sidebar, topbar restore, version fetch, tag/people filters, notifications)
  _initDashboardSidebar();

  // Wire FAB (New Chit) — click = create, right-click = Quick Alert
  var fab = document.getElementById('cwoc-fab');
  if (fab) {
    fab.addEventListener('click', function() {
      storePreviousState();
      if (typeof currentTab !== 'undefined' && currentTab === 'Email') {
        window.location.href = '/frontend/html/editor.html?new=email';
      } else {
        window.location.href = '/frontend/html/editor.html';
      }
    });
    fab.addEventListener('contextmenu', function(e) {
      e.preventDefault();
      if (typeof _openQuickAlertModal === 'function') _openQuickAlertModal();
    });
  }

  // Initialize mobile Views button (replaces tab bar on mobile)
  if (typeof initMobileViewsButton === 'function') initMobileViewsButton();

  // Add close button to reference overlay for mobile
  if (typeof initMobileReferenceClose === 'function') initMobileReferenceClose();

  // Restore persisted view mode button highlights
  _restoreViewModeButtons();

  // Always fetch independent alerts — needed for the alarm checker regardless of view mode
  _fetchIndependentAlerts();

  // Default: hide archived chits, show pinned
  const saInit = document.getElementById('show-archived');
  if (saInit) saInit.checked = false;

  // Try to restore previous UI state (from editor return)
  const restored = _restoreUIState();
  if (!restored) {
    // No saved state — will apply default_view from settings once loaded below
    currentTab = "Calendar"; // temporary fallback until settings load
  }
  // Update mobile Views button to reflect restored tab
  if (typeof _updateMobileViewsLabel === 'function') _updateMobileViewsLabel();
  // Ensure clear-filters button reflects restored filter state
  _updateClearFiltersButton();

  // Hide Order on Calendar, show date nav + period
  const orderSection = document.getElementById('section-order');
  if (orderSection) orderSection.style.display = (currentTab === 'Calendar' || currentTab === 'Indicators' || currentTab === 'Email') ? 'none' : '';
  const periodSection = document.getElementById('section-period');
  if (periodSection) periodSection.style.display = (currentTab === 'Calendar') ? '' : 'none';
  const yearWeekContainer = document.getElementById('year-week-container');
  if (yearWeekContainer) yearWeekContainer.style.display = (currentTab === 'Calendar') ? '' : 'none';
  const kanbanSection = document.getElementById('section-kanban');
  if (kanbanSection) kanbanSection.style.display = (currentTab === 'Projects') ? '' : 'none';
  const calOptsRestore = document.getElementById('section-cal-options');
  if (calOptsRestore) calOptsRestore.style.display = (currentTab === 'Calendar' && currentView === 'Month') ? '' : 'none';
  // Initialize the month mode pill toggle
  if (typeof _initMonthModePill === 'function') _initMonthModePill();
  const alarmsSection = document.getElementById('section-alarms-mode');
  if (alarmsSection) alarmsSection.style.display = (currentTab === 'Alarms') ? '' : 'none';
  const tasksSection = document.getElementById('section-tasks-mode');
  if (tasksSection) tasksSection.style.display = (currentTab === 'Tasks') ? '' : 'none';
  // Sync tasks mode button highlighting to match restored _tasksViewMode
  if (currentTab === 'Tasks' && typeof _tasksViewMode !== 'undefined' && _tasksViewMode !== 'tasks') {
    var _tmBtns = ['tasks', 'habits', 'assigned', 'timeline'];
    _tmBtns.forEach(function(m) {
      var btn = document.getElementById('tasks-mode-' + m);
      if (btn) { btn.style.background = (m === _tasksViewMode) ? 'ivory' : ''; btn.style.color = (m === _tasksViewMode) ? '#3b1f0a' : ''; }
    });
  }
  // Show timeline controls if in timeline mode on load
  var _tlCtrlInit = document.getElementById('section-timeline-controls');
  if (_tlCtrlInit) _tlCtrlInit.style.display = (currentTab === 'Tasks' && typeof _tasksViewMode !== 'undefined' && _tasksViewMode === 'timeline') ? '' : 'none';
  const indSection = document.getElementById('section-indicators');
  if (indSection) indSection.style.display = (currentTab === 'Indicators') ? '' : 'none';
  if (currentTab === 'Indicators') {
    var filtersInit = document.getElementById('section-filters');
    if (filtersInit) filtersInit.style.display = 'none';
  }
  // Show email sidebar controls if restored tab is Email
  if (typeof _updateEmailSidebarVisibility === 'function') {
    _updateEmailSidebarVisibility(currentTab);
  }

  _renderSavedSearches();
  _updateSortUI();
  loadSavedLocations().then(function () {
    // Pre-load weather for default location into cache
    var defaultLoc = getDefaultLocation();
    if (defaultLoc && defaultLoc.address) {
      var cacheKey = 'cwoc_weather_cache_' + defaultLoc.address.toLowerCase().trim();
      // Fetch in background — don't block UI
      _fetchWeatherForCache(defaultLoc.address, cacheKey);
    }
  });

  // ESC in sidebar tag search box blurs it and clears search
  const tagSearchInput = document.getElementById('tag-filter-search');
  if (tagSearchInput) {
    tagSearchInput.addEventListener('keydown', (e) => {
      if (e.key === 'Escape') { e.stopPropagation(); tagSearchInput.blur(); tagSearchInput.value = ''; _filterTagCheckboxes(); }
    });
  }

  // Pre-load week start day setting before rendering calendar
  console.log('[PERF] DOMContentLoaded pre-settings: ' + (performance.now() - _domLoadStart).toFixed(0) + 'ms');
  getCachedSettings().then(s => {
    console.log('[PERF] getCachedSettings resolved: ' + (performance.now() - _domLoadStart).toFixed(0) + 'ms');
    if (s.week_start_day !== undefined) _weekStartDay = parseInt(s.week_start_day) || 0;
    if (s.work_start_hour !== undefined) _workStartHour = parseInt(s.work_start_hour) || 8;
    if (s.work_end_hour !== undefined) _workEndHour = parseInt(s.work_end_hour) || 17;
    if (s.work_days) _workDays = s.work_days.split(',').map(Number);
    if (s.enabled_periods) _enabledPeriods = s.enabled_periods.split(',');
    if (s.custom_days_count) _customDaysCount = parseInt(s.custom_days_count) || 7;
    if (s.all_view_start_hour !== undefined) _allViewStartHour = parseInt(s.all_view_start_hour) || 0;
    if (s.all_view_end_hour !== undefined) _allViewEndHour = parseInt(s.all_view_end_hour) || 24;
    if (s.day_scroll_to_hour !== undefined) _dayScrollToHour = parseInt(s.day_scroll_to_hour) || 5;
    if (s.chit_options) _chitOptions = { ..._chitOptions, ...s.chit_options };
    // Load border color settings for overdue/blocked highlighting
    window._cwocSettings = window._cwocSettings || {};
    if (s.overdue_border_color) window._cwocSettings.overdue_border_color = s.overdue_border_color;
    if (s.blocked_border_color) window._cwocSettings.blocked_border_color = s.blocked_border_color;
    window._cwocSettings.show_map_thumbnails = s.show_map_thumbnails !== '0';
    // Initialize smart link registry with user preferences
    if (typeof initSmartLinkRegistry === 'function') {
        var sacRaw = s.smart_actions_config;
        var sac = null;
        if (sacRaw) {
            try { sac = (typeof sacRaw === 'string') ? JSON.parse(sacRaw) : sacRaw; } catch (e) { console.error('[SmartLinks] Bad config JSON:', e); }
        }
        initSmartLinkRegistry(sac || {});
    }
    // Initialize show-declined checkbox from saved setting
    var _hdCb = document.getElementById('show-declined');
    if (_hdCb && s.hide_declined === '1') _hdCb.checked = false;
    // Initialize highlight checkboxes from chit_options
    var _hlOverdue = document.getElementById('highlight-overdue');
    if (_hlOverdue) _hlOverdue.checked = !!_chitOptions.highlight_overdue_chits;
    var _hlBlocked = document.getElementById('highlight-blocked');
    if (_hlBlocked) _hlBlocked.checked = (_chitOptions.highlight_blocked_chits !== false);
    // Load default filters per tab
    const df = s.default_filters;
    if (df && typeof df === 'object' && !Array.isArray(df)) {
      _defaultFilters = df;
    }
    // Load custom view filters per tab
    if (s.custom_view_filters) {
      try {
        var cvf = typeof s.custom_view_filters === 'string' ? JSON.parse(s.custom_view_filters) : s.custom_view_filters;
        if (cvf && typeof cvf === 'object') _customViewFilters = cvf;
      } catch (e) { console.error('[CustomFilters] Failed to parse:', e); }
    }
    // Apply custom view/tab order
    _applyViewOrder(s.view_order);

    // Apply user's default view preference (only on fresh site entry, not editor return)
    if (!restored && s.default_view) {
      if (s.default_view === 'Last Viewed') {
        // Use the last viewed tab from localStorage, fall back to Calendar
        var lastTab = null;
        try { lastTab = localStorage.getItem('cwoc_last_viewed_tab'); } catch (e) { /* ignore */ }
        currentTab = lastTab || 'Calendar';
      } else {
        currentTab = s.default_view;
      }
      // Update tab highlight for the new default
      document.querySelectorAll('.tab').forEach(function(t) { t.classList.remove('active'); });
      if (currentTab === 'Omni') {
        _omniViewActive = true;
      } else {
        var defTab = document.querySelector(".tab[onclick=\"filterChits('" + currentTab + "')\"]");
        if (defTab) defTab.classList.add('active');
      }
      if (typeof _updateFavicon === 'function') _updateFavicon(currentTab);
      if (typeof _updateMobileViewsLabel === 'function') _updateMobileViewsLabel();
    }

    // Now fetch chits and render with correct settings
    _applyEnabledPeriods();

    // Re-align currentWeekStart to the correct week start day now that settings are loaded
    if (currentWeekStart && (currentView === 'Week' || currentView === 'Work')) {
      currentWeekStart = getWeekStart(currentWeekStart);
    }
    // Check for weather page nav intent BEFORE fetching — overrides view/date state
    _checkWeatherNavIntent();
    // Check for jump-tab intent (from quick alert "Create & View" on other pages)
    try {
      var jumpTab = localStorage.getItem('cwoc_jump_tab');
      if (jumpTab) {
        localStorage.removeItem('cwoc_jump_tab');
        currentTab = jumpTab;
        if (jumpTab === 'Alarms') {
          var jumpMode = localStorage.getItem('cwoc_jump_alarms_mode');
          localStorage.removeItem('cwoc_jump_alarms_mode');
          if (jumpMode === 'independent' && typeof _alarmsViewMode !== 'undefined') {
            _alarmsViewMode = 'independent';
            var toggle = document.getElementById('alerts-view-toggle');
            if (toggle) toggle.value = 'independent';
          }
        }
      }
    } catch(e) {}

    // Check for ?tab= URL parameter (used by ntfy click URLs and deep links)
    try {
      var urlParams = new URLSearchParams(window.location.search);
      var urlTab = urlParams.get('tab');
      if (urlTab) {
        currentTab = urlTab;
        if (urlTab === 'Alarms') {
          var urlView = urlParams.get('view');
          if (urlView === 'independent' && typeof _alarmsViewMode !== 'undefined') {
            _alarmsViewMode = 'independent';
            var toggle = document.getElementById('alerts-view-toggle');
            if (toggle) toggle.value = 'independent';
          }
        }
        // Handle email sub-filter from URL (e.g., ?tab=Email&sub=scheduled)
        if (urlTab === 'Email') {
          var urlSub = urlParams.get('sub');
          if (urlSub && typeof _emailSubFilter !== 'undefined') {
            _emailSubFilter = urlSub;
          }
        }
        // Update tab highlight
        document.querySelectorAll('.tab').forEach(function(t) { t.classList.remove('active'); });
        if (currentTab === 'Omni') {
          _omniViewActive = true;
        } else {
          var activeTab = document.querySelector(".tab[onclick=\"filterChits('" + currentTab + "')\"]");
          if (activeTab) activeTab.classList.add('active');
        }
        // Convert ?tab= to hash URL and clean query string
        _updateUrlHash();
        history.replaceState(null, '', window.location.pathname + window.location.hash);
        // Update favicon for URL-specified tab
        if (typeof _updateFavicon === 'function') _updateFavicon(currentTab);
      }
    } catch(e) {}

    // Check for #tab/mode hash routing (bookmarks, pinned apps)
    try {
      var hashState = _parseUrlHash();
      if (hashState) {
        currentTab = hashState.tab;
        // Apply mode if specified
        if (hashState.mode) {
          if (hashState.tab === 'Calendar') {
            var calModeMap = { 'itinerary': 'Itinerary', 'day': 'Day', 'week': 'Week', 'work': 'Work', 'sevenday': 'SevenDay', 'month': 'Month', 'year': 'Year' };
            var calMode = calModeMap[hashState.mode];
            if (calMode && typeof currentView !== 'undefined') {
              currentView = calMode;
              var periodSel = document.getElementById('period-select');
              if (periodSel) periodSel.value = calMode;
            }
          } else if (hashState.tab === 'Tasks' && typeof _tasksViewMode !== 'undefined') {
            _tasksViewMode = hashState.mode;
            localStorage.setItem('cwoc_tasksViewMode', hashState.mode);
          } else if (hashState.tab === 'Alarms' && typeof _alarmsViewMode !== 'undefined') {
            _alarmsViewMode = hashState.mode;
            localStorage.setItem('cwoc_alarmsViewMode', hashState.mode);
          } else if (hashState.tab === 'Projects' && typeof _projectsViewMode !== 'undefined') {
            _projectsViewMode = hashState.mode;
            localStorage.setItem('cwoc_projectsViewMode', hashState.mode);
          }
        }
        // Update tab highlight
        document.querySelectorAll('.tab').forEach(function(t) { t.classList.remove('active'); });
        if (currentTab === 'Omni') {
          _omniViewActive = true;
        } else {
          var activeTab = document.querySelector(".tab[onclick=\"filterChits('" + currentTab + "')\"]");
          if (activeTab) activeTab.classList.add('active');
        }
        // Update favicon for hash-specified tab
        if (typeof _updateFavicon === 'function') _updateFavicon(currentTab);
      }
    } catch(e) {}

    // If no hash is set yet, set one from the current tab
    if (!window.location.hash || window.location.hash === '#') {
      _updateUrlHash();
    }

    // Listen for hash changes (browser back/forward, manual URL edits)
    window.addEventListener('hashchange', function() {
      var hashState = _parseUrlHash();
      if (!hashState) return;
      if (hashState.tab !== currentTab) {
        filterChits(hashState.tab);
      }
      if (hashState.mode) {
        if (hashState.tab === 'Calendar') {
          var calModeMap = { 'itinerary': 'Itinerary', 'day': 'Day', 'week': 'Week', 'work': 'Work', 'sevenday': 'SevenDay', 'month': 'Month', 'year': 'Year' };
          var calMode = calModeMap[hashState.mode];
          if (calMode && currentView !== calMode) {
            currentView = calMode;
            var periodSel = document.getElementById('period-select');
            if (periodSel) periodSel.value = calMode;
            updateDateRange();
            displayChits();
          }
        } else if (hashState.tab === 'Tasks' && typeof _setTasksMode === 'function') {
          if (_tasksViewMode !== hashState.mode) _setTasksMode(hashState.mode);
        } else if (hashState.tab === 'Alarms' && typeof _setAlarmsMode === 'function') {
          if (_alarmsViewMode !== hashState.mode) _setAlarmsMode(hashState.mode);
        } else if (hashState.tab === 'Projects' && typeof _setProjectsMode === 'function') {
          if (_projectsViewMode !== hashState.mode) _setProjectsMode(hashState.mode);
        }
      }
    });

    // Resolve the user's current timezone before fetching chits
    console.log('[PERF] Starting timezone resolution: ' + (performance.now() - _domLoadStart).toFixed(0) + 'ms');
    if (typeof getCurrentTimezone === 'function') {
      getCurrentTimezone().then(function(tz) {
        _currentTimezone = tz;
        console.log('[PERF] Timezone resolved (' + tz + '): ' + (performance.now() - _domLoadStart).toFixed(0) + 'ms');
        return _waitForSortPrefs();
      }).then(function() {
        console.log('[PERF] Sort prefs loaded, calling fetchChits: ' + (performance.now() - _domLoadStart).toFixed(0) + 'ms');
        _applySortPrefForCurrentTab();
        if (!_tryEditorReturnRefresh()) fetchChits();
      }).catch(function() {
        _currentTimezone = Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC';
        console.log('[PERF] Timezone fallback, calling fetchChits: ' + (performance.now() - _domLoadStart).toFixed(0) + 'ms');
        _applySortPrefForCurrentTab();
        if (!_tryEditorReturnRefresh()) fetchChits();
      });
    } else {
      _waitForSortPrefs().then(function() {
        _applySortPrefForCurrentTab();
        if (!_tryEditorReturnRefresh()) fetchChits();
      });
    }
    updateDateRange();

    // Pre-fetch indicator object IDs for visual indicator split (indicators vs custom data)
    fetch('/api/custom-objects/zone/indicators_zone').then(function(r) {
      if (!r.ok) return [];
      return r.json();
    }).then(function(objects) {
      if (Array.isArray(objects) && objects.length > 0) {
        window._indicatorObjectIds = new Set(objects.map(function(o) { return o.id; }));
      }
    }).catch(function() { /* non-critical — fallback shows ❤️ for all health_data */ });
    // Check for pending delete-undo from editor
    _checkPendingDeleteUndo();
    // Prefetch weather for all saved locations (async, non-blocking)
    if (typeof prefetchSavedLocationWeather === 'function') prefetchSavedLocationWeather();

    // Schedule weather refresh every 4 hours on the hour (midnight, 4am, 8am, noon, 4pm, 8pm)
    (function _scheduleWeatherRefresh() {
      var now = new Date();
      var nextHour = Math.ceil(now.getHours() / 4) * 4;
      if (nextHour === now.getHours() && now.getMinutes() === 0) nextHour += 4;
      if (nextHour >= 24) nextHour = 0;
      var next = new Date(now);
      next.setHours(nextHour, 0, 0, 0);
      if (next <= now) next.setDate(next.getDate() + 1);
      var msUntilNext = next.getTime() - now.getTime();
      console.debug('Weather refresh scheduled in ' + Math.round(msUntilNext / 60000) + ' min');
      setTimeout(function _doWeatherRefresh() {
        console.debug('Weather refresh triggered');
        _invalidateSettingsCache();
        window._weatherForecastCache = {};
        try { localStorage.removeItem('cwoc_weather_forecast_cache'); } catch(e) {}
        if (typeof prefetchSavedLocationWeather === 'function') prefetchSavedLocationWeather();
        if (typeof _prefetchChitWeather === 'function') _prefetchChitWeather(chits);
        // Schedule next in 4 hours
        setTimeout(_doWeatherRefresh, 4 * 60 * 60 * 1000);
      }, msUntilNext);
    })();
  }).catch(() => {
    // Settings failed to load — still resolve timezone before fetching chits
    if (typeof getCurrentTimezone === 'function') {
      getCurrentTimezone().then(function(tz) {
        _currentTimezone = tz;
        if (!_tryEditorReturnRefresh()) fetchChits();
      }).catch(function() {
        _currentTimezone = Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC';
        if (!_tryEditorReturnRefresh()) fetchChits();
      });
    } else {
      _currentTimezone = Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC';
      if (!_tryEditorReturnRefresh()) fetchChits();
    }
    updateDateRange();
  });
  restoreSidebarState();
  _checkTabOverflow();
  _startGlobalAlertSystem();

  // ── Omni View trigger click handler ────────────────────────────────────
  var omniTrigger = document.getElementById('omni-trigger');
  if (omniTrigger) {
    omniTrigger.addEventListener('click', function() {
      _omniViewActive = true;
      currentTab = 'Omni';
      // Persist last viewed tab for "Last Viewed" default view setting
      try { localStorage.setItem('cwoc_last_viewed_tab', 'Omni'); } catch (e) { /* ignore */ }
      // Remove .active from all C CAPTN tabs — Omni View has no tab highlight
      document.querySelectorAll('.tab').forEach(function(t) { t.classList.remove('active'); });
      // Hide email sidebar controls (they only show on Email tab)
      if (typeof _updateEmailSidebarVisibility === 'function') _updateEmailSidebarVisibility('Omni');
      // Update favicon to the general CWOC icon for Omni View
      _updateFavicon('Omni');
      displayChits();
    });
  }

  // ── Delegated click handler for chit title links ──────────────────────
  // Ensures storePreviousState() is called before navigating to the editor
  // via any <a> link inside a chit card header (single-click on title).
  // Cmd/Ctrl+click opens in a new tab.
  (function() {
    var chitList = document.getElementById('chit-list');
    if (!chitList) return;
    chitList.addEventListener('click', function(e) {
      var link = e.target.closest('a[href*="/editor"]');
      if (!link) return;
      e.preventDefault();
      if (e.metaKey || e.ctrlKey) {
        window.open(link.getAttribute('href'), '_blank');
      } else {
        if (typeof storePreviousState === 'function') storePreviousState();
        window.location.href = link.getAttribute('href');
      }
    });

    // Cmd/Ctrl+dblclick on any chit card → open in new tab
    chitList.addEventListener('dblclick', function(e) {
      if (!e.metaKey && !e.ctrlKey) return;
      var card = e.target.closest('[data-chit-id]');
      if (!card) return;
      var chitId = card.dataset.chitId;
      if (!chitId) return;
      e.preventDefault();
      e.stopPropagation();
      window.open('/editor?id=' + chitId, '_blank');
    }, true); // capture phase to intercept before individual handlers
  })();

  // ── Mobile swipe on calendar to navigate periods ──────────────────────
  (function() {
    var chitList = document.getElementById('chit-list');
    if (!chitList) return;
    var _swStartX = 0, _swStartY = 0;
    var SWIPE_MIN = 60;
    var EDGE_ZONE = 30;
    var _swiping = false;

    chitList.addEventListener('touchstart', function(e) {
      var t = e.touches[0];
      _swStartX = t.clientX;
      _swStartY = t.clientY;
    }, { passive: true });

    chitList.addEventListener('touchend', function(e) {
      if (_swiping) return;
      var t = e.changedTouches[0];
      var dx = t.clientX - _swStartX;
      var dy = Math.abs(t.clientY - _swStartY);
      if (Math.abs(dx) < SWIPE_MIN || dy > Math.abs(dx)) return;
      if (_swStartX < EDGE_ZONE) return;
      var sidebar = document.getElementById('sidebar');
      if (sidebar && sidebar.classList.contains('active')) return;
      if (currentTab !== 'Calendar') return;

      _swiping = true;
      var goNext = dx < 0;

      // Find the inner scrollable content (not the headers/time labels)
      var inner = chitList.querySelector('.week-view') || chitList.querySelector('.day-view') || chitList.querySelector('.month-view') || chitList.firstElementChild;
      if (!inner) { _swiping = false; if (goNext) nextPeriod(); else previousPeriod(); return; }

      // Save current scroll position
      var savedScroll = inner.scrollTop || 0;

      // Slide-out animation on the inner content only
      var slideDir = goNext ? '-100%' : '100%';
      inner.style.transition = 'transform 0.2s ease-out';
      inner.style.transform = 'translateX(' + slideDir + ')';

      setTimeout(function() {
        inner.style.transition = 'none';
        inner.style.transform = '';

        if (goNext) { nextPeriod(); } else { previousPeriod(); }

        // Restore scroll and slide-in after render
        requestAnimationFrame(function() {
          var newInner = chitList.querySelector('.week-view') || chitList.querySelector('.day-view') || chitList.querySelector('.month-view') || chitList.firstElementChild;
          if (newInner) {
            newInner.scrollTop = savedScroll;
            newInner.style.transition = 'none';
            newInner.style.transform = 'translateX(' + (goNext ? '100%' : '-100%') + ')';
            requestAnimationFrame(function() {
              newInner.style.transition = 'transform 0.25s ease-out';
              newInner.style.transform = 'translateX(0)';
              setTimeout(function() {
                newInner.style.transition = '';
                newInner.style.transform = '';
                _swiping = false;
              }, 260);
            });
          } else {
            _swiping = false;
          }
        });
      }, 200);
    }, { passive: true });
  })();

  // ── Mobile swipe on header bar to cycle through views ──────────────────
  (function() {
    var headerEl = document.querySelector('.header');
    if (!headerEl) return;
    var _tbSwStartX = 0, _tbSwStartY = 0;
    var _tbSwiping = false;
    var _tbSwipeStarted = false;
    var SWIPE_MIN = 60;

    var _tabOrder = ['Calendar', 'Checklists', 'Alarms', 'Projects', 'Tasks', 'Notes', 'Email', 'Indicators', 'Search'];

    headerEl.addEventListener('touchstart', function(e) {
      var t = e.touches[0];
      _tbSwStartX = t.clientX;
      _tbSwStartY = t.clientY;
      _tbSwipeStarted = true;
    }, { passive: true });

    // Listen on document for touchend so swipe completes even if finger leaves header
    document.addEventListener('touchend', function(e) {
      if (!_tbSwipeStarted || _tbSwiping) { _tbSwipeStarted = false; return; }
      _tbSwipeStarted = false;
      var t = e.changedTouches[0];
      var dx = t.clientX - _tbSwStartX;
      var dy = Math.abs(t.clientY - _tbSwStartY);
      if (Math.abs(dx) < SWIPE_MIN || dy > Math.abs(dx)) return;

      // Don't swipe if sidebar is open
      var sidebar = document.getElementById('sidebar');
      if (sidebar && sidebar.classList.contains('active')) return;

      _tbSwiping = true;
      var goNext = dx < 0;
      var curIdx = _tabOrder.indexOf(currentTab);
      if (curIdx < 0) curIdx = 0;
      var newIdx = goNext ? curIdx + 1 : curIdx - 1;
      if (newIdx < 0) newIdx = _tabOrder.length - 1;
      if (newIdx >= _tabOrder.length) newIdx = 0;

      filterChits(_tabOrder[newIdx]);
      setTimeout(function() { _tbSwiping = false; }, 300);
    }, { passive: true });
  })();

  // ── Mobile swipe on calendar content to navigate periods ──────────────────
  (function() {
    var chitList = document.getElementById('chit-list');
    if (!chitList) return;
    var _calSwStartX = 0, _calSwStartY = 0;
    var _calSwTracking = false;
    var _calSwThrottled = false;
    var CAL_SWIPE_MIN = 60;

    chitList.addEventListener('touchstart', function(e) {
      // Only activate on Calendar tab, mobile viewport
      if (currentTab !== 'Calendar') return;
      if (window.innerWidth > 768) return;
      // Don't interfere with active drag operations
      if (window._touchDragActive) return;
      var t = e.touches[0];
      _calSwStartX = t.clientX;
      _calSwStartY = t.clientY;
      _calSwTracking = true;
    }, { passive: true });

    chitList.addEventListener('touchend', function(e) {
      if (!_calSwTracking || _calSwThrottled) { _calSwTracking = false; return; }
      _calSwTracking = false;
      if (currentTab !== 'Calendar') return;
      if (window.innerWidth > 768) return;
      if (window._touchDragActive) return;

      var t = e.changedTouches[0];
      var dx = t.clientX - _calSwStartX;
      var dy = Math.abs(t.clientY - _calSwStartY);
      // Must be a clear horizontal swipe
      if (Math.abs(dx) < CAL_SWIPE_MIN || dy > Math.abs(dx)) return;

      // Don't navigate if sidebar is open
      var sidebar = document.getElementById('sidebar');
      if (sidebar && sidebar.classList.contains('active')) return;

      _calSwThrottled = true;
      if (dx < 0) {
        nextPeriod();
      } else {
        previousPeriod();
      }
      setTimeout(function() { _calSwThrottled = false; }, 300);
    }, { passive: true });
  })();

  const now = new Date();
  const oneHourLater = new Date(now.getTime() + 60 * 60 * 1000);
  const startDateTime = document.getElementById("start_datetime");
  const startTime = document.getElementById("start_time");
  const endDateTime = document.getElementById("end_datetime");
  const endTime = document.getElementById("end_time");

  if (startDateTime) startDateTime.value = formatDate(now);
  if (startTime) startTime.value = formatTime(now);
  if (endDateTime) endDateTime.value = formatDate(now);
  if (endTime) endTime.value = formatTime(oneHourLater);

  flatpickr("#start_datetime", { dateFormat: "Y-M-d" });
  flatpickr("#start_time", {
    enableTime: true,
    noCalendar: true,
    dateFormat: "H:i",
    time_24hr: true,
    minuteIncrement: 1,
    onChange: function (selectedDates, dateStr, instance) {
      const startTime = new Date(`1970-01-01T${dateStr}:00`);
      const endTime = new Date(startTime.getTime() + 60 * 60 * 1000);
      const endTimeInput = document.getElementById("end_time");
      if (
        !endTimeInput._flatpickr.selectedDates.length &&
        !document.getElementById("all_day").checked
      ) {
        endTimeInput._flatpickr.setDate(formatTime(endTime));
      }
    },
  });
  flatpickr("#end_datetime", { dateFormat: "Y-M-d" });
  flatpickr("#end_time", {
    enableTime: true,
    noCalendar: true,
    dateFormat: "H:i",
    time_24hr: true,
    minuteIncrement: 1,
  });
  flatpickr("#due_datetime", { dateFormat: "Y-M-d" });
  flatpickr("#due_time", {
    enableTime: true,
    noCalendar: true,
    dateFormat: "H:i",
    time_24hr: true,
    minuteIncrement: 1,
  });

  // ── Debounced resize listener for breakpoint-crossing re-renders ──────────
  _lastBreakpointCategory = _getBreakpointCategory();
  window.addEventListener("resize", _onDebouncedResize);

  // ── Keyboard shortcuts (hotkey state machine) ────────────────────────────
  document.addEventListener("keydown", (e) => {
    const el = document.activeElement;
    const tag = el?.tagName?.toLowerCase();
    const inputType = el?.type?.toLowerCase();
    const isTextInput = (tag === "input" && inputType !== "checkbox" && inputType !== "radio")
      || tag === "textarea" || tag === "select"
      || el?.isContentEditable;
    if (isTextInput) return;
    if (e.ctrlKey || e.metaKey || e.altKey) return;

    const key = e.key;
    const keyLower = key.toLowerCase();

    // ── ESC: exit any submenu or close reference ──
    // Shift+ESC: clear all values in the active filter panel
    if (key === "Escape") {
      // Calculator popover — close before any other ESC action
      if (typeof cwocIsCalculatorOpen === 'function' && cwocIsCalculatorOpen()) {
        cwocCloseCalculator();
        return;
      }

      if (e.shiftKey && (_hotkeyMode === 'FILTER_STATUS' || _hotkeyMode === 'FILTER_LABEL' || _hotkeyMode === 'FILTER_PRIORITY' || _hotkeyMode === 'FILTER_PEOPLE')) {
        if (_hotkeyMode === 'FILTER_PEOPLE') {
          if (window._sidebarPeopleSelection) window._sidebarPeopleSelection.length = 0;
          if (window._cachedPeopleContacts) _renderPeopleFilterPanel(window._cachedPeopleContacts);
          onFilterChange();
          _exitHotkeyMode();
          return;
        }
        const containerId = _hotkeyMode === 'FILTER_STATUS' ? 'status-multi'
          : _hotkeyMode === 'FILTER_LABEL' ? 'label-multi' : 'priority-multi';
        document.querySelectorAll(`#${containerId} input[type="checkbox"]`).forEach(cb => { cb.checked = false; });
        onFilterChange();
        _exitHotkeyMode();
        return;
      }
      if (e.shiftKey && _hotkeyMode === 'FILTER') {
        // Clear ALL filters
        document.querySelectorAll('#status-multi input[type="checkbox"]').forEach(cb => { cb.checked = false; });
        document.querySelectorAll('#label-multi input[type="checkbox"]').forEach(cb => { cb.checked = false; });
        document.querySelectorAll('#priority-multi input[type="checkbox"]').forEach(cb => { cb.checked = false; });
        cwocClearTagFilter();
        const sp = document.getElementById('show-pinned'); if (sp) sp.checked = true;
        const sa = document.getElementById('show-archived'); if (sa) sa.checked = true;
        const su = document.getElementById('show-unmarked'); if (su) su.checked = true;
        const search = document.getElementById('search'); if (search) search.value = '';
        onFilterChange();
        _exitHotkeyMode();
        return;
      }
      if (e.shiftKey && _hotkeyMode === 'ORDER') {
        currentSortField = null;
        const sel = document.getElementById('sort-select'); if (sel) sel.value = '';
        _updateSortUI();
        displayChits();
        _exitHotkeyMode();
        // Persist cleared sort preference for this tab
        if (typeof saveSortPreference === 'function') {
          saveSortPreference(currentTab, '', 'asc');
        }
        return;
      }
      if (document.getElementById('reference-overlay')?.classList.contains('active')) {
        _closeReference();
        return;
      }
      if (document.getElementById('clock-modal-overlay')) {
        _closeClockModal();
        return;
      }
      if (document.getElementById('weather-modal-overlay')) {
        // First Escape: blur the dropdown/input if focused; second Escape: close modal
        var weatherDropdown = document.getElementById('weather-modal-loc-dropdown');
        var weatherInput = document.getElementById('weather-modal-manual-input');
        if (weatherDropdown && document.activeElement === weatherDropdown) {
          weatherDropdown.blur();
          return;
        }
        if (weatherInput && document.activeElement === weatherInput) {
          weatherInput.blur();
          return;
        }
        _closeWeatherModal();
        return;
      }
      if (document.getElementById('cwoc-quick-alert-overlay')) {
        _closeQuickAlertModal();
        return;
      }
      if (_hotkeyMode) {
        _exitHotkeyMode();
        return;
      }
      return;
    }

    // ── Reference overlay toggle (R) / Help page (Shift+R) ──
    if (keyLower === 'r' && !_hotkeyMode) {
      e.preventDefault();
      if (e.shiftKey) {
        openHelpPage();
      } else {
        _toggleReference();
      }
      return;
    }

    // Close reference if open and any other key pressed
    if (document.getElementById('reference-overlay')?.classList.contains('active')) {
      _closeReference();
    }

    // ── NAVIGATE submenu (after 'V') ──
    if (_hotkeyMode === 'NAVIGATE') {
      e.preventDefault();
      var num = parseInt(key);
      if (num >= 1 && num <= _navTargets.length) {
        _pickNav(_navTargets[num - 1]);
      } else if (key === '0' && _navTargets.length >= 10) {
        _pickNav(_navTargets[9]);
      } else if (keyLower === 'b') {
        _pickNav('/frontend/html/badges.html');
      }
      return;
    }

    // ── PERIOD submenu (after '.') ──
    if (_hotkeyMode === 'PERIOD') {
      const periodMap = { i: 'Itinerary', d: 'Day', w: 'Week', k: 'Work', x: 'SevenDay', m: 'Month', y: 'Year' };
      if (periodMap[keyLower]) {
        e.preventDefault();
        _pickPeriod(periodMap[keyLower]);
      }
      return;
    }

    // ── MODE submenu (after 'M') ──
    if (_hotkeyMode === 'MODE') {
      e.preventDefault();
      if (window._modeKeyMap && window._modeKeyMap[keyLower]) {
        window._modeKeyMap[keyLower]();
      }
      return;
    }

    // ── FILTER submenu (after 'F') ──
    if (_hotkeyMode === 'FILTER') {
      e.preventDefault();
      // Backspace/Delete: clear ALL filters
      if (key === 'Backspace' || key === 'Delete') {
        _clearAllFilters();
        _exitHotkeyMode();
        return;
      }
      if (keyLower === 's') {
        _enterFilterSub('status');
      } else if (keyLower === 't') {
        _enterFilterSub('label');
      } else if (keyLower === 'p') {
        _enterFilterSub('priority');
      } else if (keyLower === 'a') {
        _toggleFilterArchived();
      } else if (keyLower === 'i') {
        _toggleFilterPinned();
      } else if (keyLower === 'd') {
        _filterFocusSearch();
      } else if (keyLower === 'e') {
        _enterFilterSub('people');
      }
      return;
    }

    // ── Inside a multi-select filter (number keys toggle, Enter/letter confirms) ──
    if (_hotkeyMode === 'FILTER_STATUS' || _hotkeyMode === 'FILTER_LABEL' || _hotkeyMode === 'FILTER_PRIORITY') {
      // Skip if tag search box is focused (let user type)
      if (_hotkeyMode === 'FILTER_LABEL' && document.activeElement?.closest('#panel-label-options')) return;

      const containerId = _hotkeyMode === 'FILTER_STATUS' ? 'status-multi'
        : _hotkeyMode === 'FILTER_LABEL' ? 'label-multi' : 'priority-multi';
      const panelId = _hotkeyMode === 'FILTER_STATUS' ? 'panel-status-options'
        : _hotkeyMode === 'FILTER_LABEL' ? 'panel-label-options' : 'panel-priority-options';
      const boxes = document.querySelectorAll(`#${containerId} input[type="checkbox"]`);

      // Backspace/Delete: clear this filter
      if (key === 'Backspace' || key === 'Delete') {
        e.preventDefault();
        if (_hotkeyMode === 'FILTER_LABEL') {
          // Clear tag selection — reset to "Any Tag" via shared function
          cwocClearTagFilter();
          _syncSidebarTagCheckboxes(document.getElementById('label-multi'), _cachedTagObjects);
          onFilterChange();
          _buildTagFilterPanel();
        } else {
          boxes.forEach(cb => { cb.checked = false; });
          const anyCb = document.querySelector(`#${containerId} input[data-any="true"]`);
          if (anyCb) anyCb.checked = true;
          onFilterChange();
          const panelOptions = document.querySelectorAll(`#${panelId} .hotkey-panel-option`);
          panelOptions.forEach(opt => opt.classList.remove('selected'));
        }
        return;
      }

      if (key === 'Enter') {
        e.preventDefault();
        onFilterChange();
        _exitHotkeyMode();
        return;
      }

      // Number keys toggle (1-9)
      const num = parseInt(key);
      if (num >= 1 && num <= 9) {
        e.preventDefault();
        if (_hotkeyMode === 'FILTER_LABEL') {
          // Use the visible tag panel list items
          const panelItems = document.querySelectorAll('#panel-label-options .cwoc-sidebar-filter-list .hotkey-panel-option');
          if (num <= panelItems.length) {
            panelItems[num - 1].click();
          }
        } else {
          if (num <= boxes.length) {
            const cb = boxes[num - 1];
            cb.checked = !cb.checked;
            // Handle Any toggle
            if (cb.dataset.any) {
              onFilterAnyToggle(cb);
            } else {
              const filterType = cb.dataset.filter;
              if (filterType) onFilterSpecificToggle(filterType);
            }
            onFilterChange();
            const panelOptions = document.querySelectorAll(`#${panelId} .hotkey-panel-option`);
            if (panelOptions[num - 1]) {
              panelOptions[num - 1].classList.toggle('selected', cb.checked);
            }
          }
        }
        return;
      }
      return;
    }

    // ── Inside people filter (number keys toggle, Enter confirms) ──
    if (_hotkeyMode === 'FILTER_PEOPLE') {
      if (document.activeElement?.closest('#panel-people-options')) return;
      if (key === 'Backspace' || key === 'Delete') {
        e.preventDefault();
        if (window._sidebarPeopleSelection) window._sidebarPeopleSelection.length = 0;
        if (window._cachedPeopleContacts) _renderPeopleFilterPanel(window._cachedPeopleContacts);
        onFilterChange();
        return;
      }
      if (key === 'Enter') {
        e.preventDefault();
        onFilterChange();
        _exitHotkeyMode();
        return;
      }
      const num = parseInt(key);
      if (num >= 1 && num <= 9) {
        e.preventDefault();
        const panelItems = document.querySelectorAll('#panel-people-options .cwoc-sidebar-filter-list .hotkey-panel-option');
        if (num <= panelItems.length) {
          panelItems[num - 1].click();
        }
        return;
      }
      return;
    }

    // ── ORDER submenu (after 'S') ──
    if (_hotkeyMode === 'ORDER') {
      e.preventDefault();
      const orderMap = { t: 'title', s: 'start', d: 'due', u: 'updated', c: 'created', x: 'status', m: 'manual', r: 'random', g: 'upcoming' };
      if (orderMap[keyLower]) {
        _pickSort(orderMap[keyLower]);
        return;
      }
      if (key === 'ArrowUp') {
        currentSortDir = 'asc';
        _updateSortUI();
        displayChits();
        return;
      }
      if (key === 'ArrowDown') {
        currentSortDir = 'desc';
        _updateSortUI();
        displayChits();
        return;
      }
      return;
    }

    // ── Top-level hotkeys (shared dispatch) ──
    // Tab switching + action keys (K, S, W, L, R) are handled by shared-hotkeys.js
    if (typeof _cwocDispatchHotkey === 'function' && _cwocDispatchHotkey(e)) {
      return;
    }

    if (keyLower === 'm' && !_hotkeyMode) {
      e.preventDefault();
      if (e.shiftKey) {
        _openModePanel();
      } else {
        if (typeof storePreviousState === 'function') storePreviousState();
        window.location.href = '/maps';
      }
      return;
    }

    // ── D: jump to today in the current calendar period ──
    if (keyLower === 'd' && !e.shiftKey && !_hotkeyMode) {
      if (currentTab !== 'Calendar') {
        console.log('[CalTodayNav] ignored: currentTab=' + currentTab);
        return;
      }
      if (document.querySelector('.cwoc-overlay, .modal-overlay, #clock-modal-overlay, #weather-modal-overlay, #cwoc-quick-alert-overlay')) {
        console.log('[CalTodayNav] ignored: a modal/overlay is open');
        return;
      }
      e.preventDefault();
      console.log('[CalTodayNav] key=D view=' + currentView + ' -> goToToday');
      goToToday();
      return;
    }
    // ── Left/Right arrows: previous/next period in calendar views ──
    if ((key === 'ArrowLeft' || key === 'ArrowRight') && !e.shiftKey && !_hotkeyMode) {
      if (currentTab !== 'Calendar') {
        console.log('[CalArrowNav] ignored: currentTab=' + currentTab);
        return;
      }
      if (document.querySelector('.cwoc-overlay, .modal-overlay, #clock-modal-overlay, #weather-modal-overlay, #cwoc-quick-alert-overlay')) {
        console.log('[CalArrowNav] ignored: a modal/overlay is open');
        return;
      }
      // Only the mobile overlay sidebar blocks arrows — the desktop sidebar is open by default
      var calSidebar = document.getElementById('sidebar');
      if (calSidebar && calSidebar.classList.contains('active')
          && typeof _isMobileOverlay === 'function' && _isMobileOverlay()) {
        console.log('[CalArrowNav] ignored: mobile overlay sidebar is open');
        return;
      }
      e.preventDefault();
      console.log('[CalArrowNav] key=' + key + ' view=' + currentView + ' -> ' + (key === 'ArrowRight' ? 'nextPeriod' : 'previousPeriod'));
      if (key === 'ArrowRight') nextPeriod(); else previousPeriod();
      return;
    }
    if (key === '.') {
      e.preventDefault();
      if (currentTab === 'Calendar') {
        _hotkeyMode = 'PERIOD';
        expandSidebarSection('section-period');
        _showPanel('panel-period');
      }
      return;
    }

    if (keyLower === 'f') {
      e.preventDefault();
      _hotkeyMode = 'FILTER';
      _expandFiltersSection();
      expandSidebarSection('section-filters');
      _showPanel('panel-filter');
      return;
    }

    if (keyLower === 's' && !_hotkeyMode) {
      e.preventDefault();
      _hotkeyMode = 'ORDER';
      expandSidebarSection('section-order');
      _showPanel('panel-order');
      return;
    }
    // 'o' is now handled by tab map → 'Omni' (in shared-hotkeys.js)

    if (keyLower === 'v' && !_hotkeyMode) {
      e.preventDefault();
      _hotkeyMode = 'NAVIGATE';
      _showPanel('panel-navigate');
      return;
    }
  });

  // Fetch version for footer copyright tooltip
  fetch('/api/version').then(function(r) { return r.ok ? r.json() : {}; }).then(function(d) {
    var el = document.getElementById('cwoc-footer-copyright');
    if (el && d.version) el.title = 'Version ' + d.version;
  }).catch(function() {});
});

/* ── Timezone change detection on visibility change ──────────────────────── */
// When the user returns to the tab (e.g., after changing settings on another page,
// or after the device crosses a timezone boundary), re-resolve the current timezone.
// If it differs from the cached _currentTimezone, invalidate settings cache and re-fetch chits.
document.addEventListener('visibilitychange', function() {
  if (document.hidden) return;
  if (typeof getCurrentTimezone !== 'function') return;

  // Invalidate settings cache so getCurrentTimezone() picks up any override changes
  if (typeof _invalidateSettingsCache === 'function') _invalidateSettingsCache();

  getCurrentTimezone().then(function(newTz) {
    if (newTz && newTz !== _currentTimezone) {
      console.debug('[Timezone] Detected timezone change:', _currentTimezone, '→', newTz);
      _currentTimezone = newTz;
      fetchChits();
    }
  }).catch(function(err) {
    console.error('[Timezone] Error re-resolving timezone on visibility change:', err);
  });
});
