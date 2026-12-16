/**
 * editor-save.js — Save system: build chit object, save, delete, pin, archive, QR
 *
 * Handles building the chit object from form fields, saving (create/update),
 * save-and-stay, delete with undo toast, pin/archive toggles, QR code display,
 * instance banner for recurrence editing, and save button state management.
 *
 * Depends on: shared.js (generateUniqueId, setSaveButtonUnsaved, setSaveButtonSaved,
 *             showQRModal, syncSend, cwocConfirm, _showDeleteUndoToast),
 *             editor-dates.js (_buildRecurrenceRule, convertMonthFormat, createISODateTimeString),
 *             editor-alerts.js (_alertsToArray, _gatherHealthData),
 *             editor-custom-zones.js (_gatherCustomZoneData)
 * Loaded before: editor-init.js, editor.js
 */

/**
 * Create desktop-targeted notifications for any "on_desktop" notification items.
 * Called after a successful chit save. Fires POST /api/notifications for each
 * untriggered on_desktop notification, then marks them as triggered (they stay
 * on the chit's alerts array with a crossed-out visual state).
 */
async function _createDesktopNotifications(chitId, chitTitle) {
  const desktopNotifs = (window._alertsData.notifications || []).filter(n => n.unit === 'on_desktop' && !n.triggered);
  if (desktopNotifs.length === 0) return;

  for (const n of desktopNotifs) {
    try {
      const resp = await fetch('/api/notifications', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          message: chitTitle || '(Untitled chit)',
          chit_id: chitId,
          delivery_target: 'desktop'
        })
      });
      if (resp.ok) {
        n.triggered = true;
      }
    } catch (e) {
      console.error('[desktop-notif] Failed to create desktop notification:', e);
    }
  }
}

/**
 * Execute any pending project removal (deferred from the "Remove from Project" button).
 * Called after a successful save.
 */
async function _executePendingProjectRemoval() {
  if (!window._pendingProjectRemoval) return;
  var removal = window._pendingProjectRemoval;
  window._pendingProjectRemoval = null;
  try {
    var projRes = await fetch('/api/chit/' + encodeURIComponent(removal.projectId));
    if (!projRes.ok) return;
    var proj = await projRes.json();
    proj.child_chits = (Array.isArray(proj.child_chits) ? proj.child_chits : [])
      .filter(function(id) { return id !== removal.chitId; });
    delete proj.effective_role;
    delete proj.assigned_to_display_name;
    // Re-serialize fields returned as objects by GET
    if (proj.weather_data && typeof proj.weather_data === 'object') proj.weather_data = JSON.stringify(proj.weather_data);
    if (proj.health_data && typeof proj.health_data === 'object') proj.health_data = JSON.stringify(proj.health_data);
    if (proj.email_to && typeof proj.email_to === 'object') proj.email_to = JSON.stringify(proj.email_to);
    if (proj.email_cc && typeof proj.email_cc === 'object') proj.email_cc = JSON.stringify(proj.email_cc);
    if (proj.email_bcc && typeof proj.email_bcc === 'object') proj.email_bcc = JSON.stringify(proj.email_bcc);
    await fetch('/api/chits/' + encodeURIComponent(removal.projectId), {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(proj),
    });
  } catch (e) {
    console.error('[_executePendingProjectRemoval] Error:', e);
  }
}

/**
 * Execute any pending project addition (deferred from the "Add to Project" dropdown).
 * Called after a successful save.
 */
async function _executePendingProjectAddition() {
  if (!window._pendingProjectAddition) return;
  var addition = window._pendingProjectAddition;
  window._pendingProjectAddition = null;
  try {
    // Ensure the child chit has a status (required for project membership)
    var childRes = await fetch('/api/chit/' + encodeURIComponent(addition.chitId));
    if (childRes.ok) {
      var childChit = await childRes.json();
      if (!childChit.status) {
        childChit.status = 'ToDo';
        delete childChit.effective_role;
        delete childChit.assigned_to_display_name;
        if (childChit.weather_data && typeof childChit.weather_data === 'object') childChit.weather_data = JSON.stringify(childChit.weather_data);
        if (childChit.health_data && typeof childChit.health_data === 'object') childChit.health_data = JSON.stringify(childChit.health_data);
        if (childChit.email_to && typeof childChit.email_to === 'object') childChit.email_to = JSON.stringify(childChit.email_to);
        if (childChit.email_cc && typeof childChit.email_cc === 'object') childChit.email_cc = JSON.stringify(childChit.email_cc);
        if (childChit.email_bcc && typeof childChit.email_bcc === 'object') childChit.email_bcc = JSON.stringify(childChit.email_bcc);
        await fetch('/api/chits/' + encodeURIComponent(addition.chitId), {
          method: 'PUT',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify(childChit),
        });
      }
    }

    // Add child to the project's child_chits array
    var projRes = await fetch('/api/chit/' + encodeURIComponent(addition.projectId));
    if (!projRes.ok) throw new Error('Failed to load project');
    var proj = await projRes.json();
    var children = Array.isArray(proj.child_chits) ? proj.child_chits : [];
    if (!children.includes(addition.chitId)) children.push(addition.chitId);
    proj.child_chits = children;
    delete proj.effective_role;
    delete proj.assigned_to_display_name;
    // Re-serialize fields returned as objects by GET
    if (proj.weather_data && typeof proj.weather_data === 'object') proj.weather_data = JSON.stringify(proj.weather_data);
    if (proj.health_data && typeof proj.health_data === 'object') proj.health_data = JSON.stringify(proj.health_data);
    if (proj.email_to && typeof proj.email_to === 'object') proj.email_to = JSON.stringify(proj.email_to);
    if (proj.email_cc && typeof proj.email_cc === 'object') proj.email_cc = JSON.stringify(proj.email_cc);
    if (proj.email_bcc && typeof proj.email_bcc === 'object') proj.email_bcc = JSON.stringify(proj.email_bcc);
    var saveRes = await fetch('/api/chits/' + encodeURIComponent(addition.projectId), {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(proj),
    });
    if (!saveRes.ok) throw new Error('PUT failed: ' + saveRes.status);
  } catch (e) {
    console.error('[_executePendingProjectAddition] Error:', e);
    cwocToast('Failed to add to project.', 'error');
  }
}

/**
 * Get the URL to navigate to when exiting the editor.
 * Uses the 'from' query param if present (e.g. kiosk return), otherwise '/'.
 */
function _getEditorReturnUrl() {
  try {
    var params = new URLSearchParams(window.location.search);
    var from = params.get('from');
    if (from) return from;
  } catch (e) { /* fallback */ }
  return '/';
}

function createISODateTimeString(dateStr, timeStr, isAllDay, isEnd = false) {
  if (!dateStr) return null;
  const formattedDate = convertMonthFormat(dateStr);
  if (!formattedDate || formattedDate === dateStr) {
    console.error("Invalid or missing date string:", dateStr);
    return null;
  }
  let dateTimeStr = `${formattedDate}T00:00:00`;
  if (isAllDay) {
    dateTimeStr = isEnd
      ? `${formattedDate}T23:59:59`
      : `${formattedDate}T00:00:00`;
  } else if (timeStr) {
    dateTimeStr = `${formattedDate}T${timeStr}:00`;
  }
  const localDate = new Date(dateTimeStr);
  if (isNaN(localDate.getTime())) {
    console.error("Invalid date:", dateTimeStr);
    return null;
  }
  return localDate.toISOString();
}

function convertMonthFormat(dateStr) {
  if (!dateStr) return null;
  const months = {
    Jan: "01",
    Feb: "02",
    Mar: "03",
    Apr: "04",
    May: "05",
    Jun: "06",
    Jul: "07",
    Aug: "08",
    Sep: "09",
    Oct: "10",
    Nov: "11",
    Dec: "12",
  };
  return dateStr.replace(
    /(\d{4})-([A-Za-z]{3})-(\d{2})/,
    (match, year, month, day) => `${year}-${months[month]}-${day}`,
  );
}

function setMediaSource(elementId, src) {
  const element = document.getElementById(elementId);
  if (!element) {
    console.error(`Element with ID ${elementId} not found`);
    return;
  }
  if (isValidMediaSource(src)) {
    element.src = src;
  } else {
    console.warn(`Invalid media source for ${elementId}: ${src}`);
    element.removeAttribute("src");
  }
}

function isValidMediaSource(src) {
  if (!src || src.trim() === "" || src === "editor") return false;
  try {
    new URL(src, window.location.origin);
    return true;
  } catch (e) {
    console.error("Invalid media URL:", src, e);
    return false;
  }
}

/**
 * Collect all form values into a chit object.
 * Returns null if validation fails (and shows alert).
 * @param {object} [opts] - Options: { silent: true } suppresses validation toasts
 */
async function buildChitObject(opts) {
  var _silent = opts && opts.silent;
  const chit = {};
  chit.id = window.currentChitId || generateUniqueId();

  const titleInput = document.getElementById("title");
  chit.title = titleInput ? titleInput.value.trim() : "";

  const noteTextarea = document.getElementById("note");
  chit.note = noteTextarea ? noteTextarea.value.trim() : "";

  // Multiple locations: build array from window._chitLocations
  // Also denormalize primary location address to 'location' for backward compatibility
  const locations = (window._chitLocations || []).map(loc => ({
    address: loc.address || '',
    label: loc.label || null,
    lat: loc.lat || null,
    lon: loc.lon || null,
    is_primary: loc.is_primary || false
  }));
  chit.locations = locations.length > 0 ? locations : null;

  // Denormalize primary location address for backward compatibility
  const primaryLoc = locations.find(loc => loc.is_primary);
  chit.location = primaryLoc ? primaryLoc.address : '';

  // Collect people from chips
  chit.people = (typeof _peopleChipData !== 'undefined' && _peopleChipData.length > 0)
    ? _peopleChipData.map(c => c.display_name)
    : [];

  const statusSelect = document.getElementById("status");
  chit.status = statusSelect ? statusSelect.value || null : null;

  const prioritySelect = document.getElementById("priority");
  chit.priority = prioritySelect ? prioritySelect.value || null : null;

  const severitySelect = document.getElementById("severity");
  chit.severity = severitySelect ? severitySelect.value || null : null;

  const repeatEnabled = document.getElementById("repeatEnabled");
  chit.recurrence = repeatEnabled && repeatEnabled.checked ? (document.getElementById('recurrence')?.value || 'DAILY') : null;
  chit.recurrence_rule = _buildRecurrenceRule();
  chit.recurrence_exceptions = window._loadedRecurrenceExceptions || null;

  // Habit fields
  var habitCb = document.getElementById('habitEnabled');
  chit.habit = habitCb ? habitCb.checked : false;
  var habitGoalEl = document.getElementById('habitGoal');
  chit.habit_goal = habitGoalEl ? (parseInt(habitGoalEl.value) || 1) : 1;
  chit.habit_success = window._currentHabitSuccess || 0;
  var showOnCalCb = document.getElementById('showOnCalendar');
  chit.show_on_calendar = showOnCalCb ? showOnCalCb.checked : true;

  // Habit reset period — stored as "N:UNIT" (e.g., "3:DAILY") or null
  var resetEnabledCb = document.getElementById('habitResetEnabled');
  var resetValEl = document.getElementById('habitResetValue');
  var resetUnitEl = document.getElementById('habitResetUnit');
  var resetEnabled = resetEnabledCb ? resetEnabledCb.checked : false;
  var resetVal = resetValEl ? (parseInt(resetValEl.value) || 1) : 1;
  var resetUnit = resetUnitEl ? resetUnitEl.value : '';
  chit.habit_reset_period = (resetEnabled && resetUnit) ? (resetVal + ':' + resetUnit) : null;
  chit.habit_last_action_date = window._currentHabitLastActionDate || null;

  // Habit hide overall % (checkbox is "Show", so unchecked = hide)
  var showOverallCb = document.getElementById('habitHideOverall');
  chit.habit_hide_overall = showOverallCb ? !showOverallCb.checked : false;

  // Perpetual (now a radio option in dateMode)
  var dateMode = document.querySelector('input[name="dateMode"]:checked')?.value || 'none';
  chit.perpetual = (dateMode === 'perpetual');

  const colorInput = document.getElementById("color");
  chit.color = colorInput ? colorInput.value || null : null;

  const pinnedCheckbox = document.getElementById("pinned");
  chit.pinned = pinnedCheckbox ? pinnedCheckbox.value === "true" : false;

  const archivedCheckbox = document.getElementById("archived");
  chit.archived = archivedCheckbox ? archivedCheckbox.value === "true" : false;

  const allDayCheckbox = document.getElementById("allDay");
  const isAllDay = allDayCheckbox ? allDayCheckbox.checked : false;
  chit.all_day = isAllDay;

  // Respect date mode radio — only include active date fields

  const startDateInput = document.getElementById("start_datetime");
  const startTimeInput = document.getElementById("start_time");
  const endDateInput = document.getElementById("end_datetime");
  const endTimeInput = document.getElementById("end_time");
  const dueDateInput = document.getElementById("due_datetime");
  const dueTimeInput = document.getElementById("due_time");

  if (dateMode === 'startend') {
    chit.start_datetime = createISODateTimeString(
      startDateInput ? startDateInput.value : "",
      startTimeInput ? startTimeInput.value : "",
      isAllDay, false,
    );
    chit.end_datetime = createISODateTimeString(
      endDateInput ? endDateInput.value : "",
      endTimeInput ? endTimeInput.value : "",
      isAllDay, true,
    );
    chit.due_datetime = null;
  } else if (dateMode === 'due') {
    chit.due_datetime = createISODateTimeString(
      dueDateInput ? dueDateInput.value : "",
      dueTimeInput ? dueTimeInput.value : "",
      isAllDay, false,
    );
    // For habits in Due mode: "do X times before date Y" = start now, end on due date
    if (chit.habit) {
      var now = new Date();
      chit.start_datetime = now.toISOString();
      chit.end_datetime = chit.due_datetime;
    } else {
      chit.start_datetime = null;
      chit.end_datetime = null;
    }
  } else if (dateMode === 'perpetual') {
    // Perpetual: start now, no end, no due
    var now = new Date();
    chit.start_datetime = now.toISOString();
    chit.end_datetime = null;
    chit.due_datetime = null;
  } else if (dateMode === 'pointintime') {
    // Point in Time: reference timestamp only, no start/end/due
    chit.start_datetime = null;
    chit.end_datetime = null;
    chit.due_datetime = null;
  } else {
    chit.start_datetime = null;
    chit.end_datetime = null;
    chit.due_datetime = null;
  }

  // Point in Time — saved when pointintime mode is active, cleared otherwise
  var pitDateInput = document.getElementById('point_in_time_date');
  var pitTimeBtn = document.getElementById('point_in_time_time');
  var pitDateVal = pitDateInput ? pitDateInput.value : '';
  var pitTimeVal = pitTimeBtn ? (pitTimeBtn.dataset.time || '') : '';
  if (dateMode === 'pointintime' && pitDateVal) {
    chit.point_in_time = createISODateTimeString(pitDateVal, pitTimeVal, false, false);
  } else {
    chit.point_in_time = null;
  }

  // Timezone — anchored chit if set, floating if null
  chit.timezone = (typeof _getTimezoneValue === 'function') ? _getTimezoneValue() : null;
  // Clear timezone when date mode is "none" (no dates = no timezone)
  if (dateMode === 'none') chit.timezone = null;

  // Read tags from the live selection state maintained by renderTags
  chit.tags = Array.isArray(window._currentTagSelection)
    ? [...window._currentTagSelection]
    : [];

  chit.checklist = window.checklist ? window.checklist.getChecklistData() : [];

  // Collect alerts from the live alerts state
  chit.alerts = _alertsToArray();
  // Set alarm/notification flags based on whether any exist or manually set
  chit.alarm = window._alertsData.alarms.length > 0;
  var notifHidden = document.getElementById('notification');
  chit.notification = (window._alertsData.notifications.length > 0) || (notifHidden && notifHidden.value === 'true');

  const projectMasterInput = document.getElementById("isProjectMaster");
  chit.is_project_master = projectMasterInput
    ? projectMasterInput.value === "true"
    : false;

  if (chit.is_project_master && typeof projectState === "object" && projectState.projectChit) {
    chit.child_chits = projectState.projectChit.child_chits || [];
  } else {
    chit.child_chits = window._loadedChildChits || [];
  }

  // Validate: if a date mode is active, require a date + time (or all-day)
  if (dateMode === 'startend') {
    const startDate = startDateInput ? startDateInput.value.trim() : '';
    const startTime = startTimeInput ? startTimeInput.value.trim() : '';
    if (!startDate) {
      if (!_silent) cwocToast('Start date is required when Start & End is selected.', 'error');
      return null;
    }
    if (!isAllDay && !startTime) {
      if (!_silent) cwocToast('Start time is required (or check All Day).', 'error');
      return null;
    }
    if (chit.start_datetime && chit.end_datetime) {
      if (new Date(chit.end_datetime) < new Date(chit.start_datetime)) {
        if (!_silent) cwocToast('End time cannot be before start time.', 'error');
        return null;
      }
    }
  } else if (dateMode === 'due') {
    const dueDate = dueDateInput ? dueDateInput.value.trim() : '';
    const dueTime = dueTimeInput ? dueTimeInput.value.trim() : '';
    if (!dueDate) {
      if (!_silent) cwocToast('Due date is required when Due is selected.', 'error');
      return null;
    }
    if (!isAllDay && !dueTime) {
      if (!_silent) cwocToast('Due time is required (or check All Day).', 'error');
      return null;
    }
  }

  // Title is optional — chits can be saved without one

  // Validate minimum required fields
  if (
    !chit.title &&
    !chit.note &&
    !chit.start_datetime &&
    !chit.due_datetime &&
    !chit.point_in_time &&
    chit.tags.length === 0 &&
    chit.checklist.length === 0 &&
    chit.child_chits.length === 0
  ) {
    if (!_silent) cwocToast("Please provide at least a title, note, date, tag, checklist item, or child chit before saving.", "error");
    return null;
  }

  // Include weather_data in save payload
  chit.weather_data = window._currentChitWeatherData
    ? JSON.stringify(window._currentChitWeatherData)
    : null;

  // Include health_data in save payload (JSON string like weather_data)
  // Merge indicators zone data with custom zone data into a single UUID-keyed object
  var healthObj = _gatherHealthData() || {};
  var customZoneObj = (typeof _gatherCustomZoneData === 'function') ? _gatherCustomZoneData() : {};
  var mergedHealth = Object.assign({}, healthObj, customZoneObj);
  chit.health_data = Object.keys(mergedHealth).length > 0 ? JSON.stringify(mergedHealth) : null;

  // Include sharing data (shares, stealth, assigned_to)
  if (typeof getSharingData === 'function') {
    var sharingData = getSharingData();
    chit.shares = sharingData.shares;
    chit.stealth = sharingData.stealth;
    chit.assigned_to = sharingData.assigned_to;
  }

  // Include email data from the email zone
  if (typeof getEmailData === 'function') {
    var emailData = getEmailData();
    if (emailData) {
      Object.keys(emailData).forEach(function (key) {
        chit[key] = emailData[key];
      });
    }
  }

  // Include nest data (nest_thread_id for email thread association)
  if (typeof getNestData === 'function') {
    var nestData = getNestData();
    if (nestData) {
      chit.nest_thread_id = nestData.nest_thread_id;
    }
  }

  // Include attachments data
  if (typeof getAttachmentsData === 'function') {
    chit.attachments = getAttachmentsData();
  }

  // Per-chit checklist autosave override
  if (typeof _checklistAutosaveChitOverride !== 'undefined' && _checklistAutosaveChitOverride !== null) {
    chit.checklist_autosave = _checklistAutosaveChitOverride;
  } else {
    chit.checklist_autosave = null;
  }

  // Auto-complete checklist flag
  if (typeof _autoCompleteChecklistEnabled !== 'undefined') {
    chit.auto_complete_checklist = _autoCompleteChecklistEnabled ? true : false;
  }

  // Include snoozed_until (preserved from loaded chit, or set via snooze modal)
  chit.snoozed_until = window._currentSnoozedUntil || null;

  // Include prerequisites
  if (typeof getPrerequisitesData === 'function') {
    chit.prerequisites = getPrerequisitesData();
  }

  return chit;
}

/**
 * Show a banner at the top of the editor indicating we're editing a single
 * recurrence instance, not the whole series.
 */
function _showInstanceBanner(dateStr) {
  const existing = document.getElementById('instance-banner');
  if (existing) existing.remove();

  const banner = document.createElement('div');
  banner.id = 'instance-banner';
  banner.style.cssText = 'background:#fff3cd;border:1px solid #ffc107;border-radius:4px;padding:8px 14px;margin:8px 0;font-family:Lora, Georgia, serif;font-size:0.9em;display:flex;align-items:center;gap:8px;';
  banner.innerHTML = `<span style="font-size:1.2em;">✏️🔁</span> <span>Editing instance for <strong>${dateStr}</strong>. Changes will only apply to this date.</span>`;

  const form = document.querySelector('.editor-form') || document.querySelector('.editor-content') || document.body;
  form.insertBefore(banner, form.firstChild);
}

/**
 * Save changes as a recurrence exception for a single instance.
 */
async function _saveInstanceException(dateStr) {
  try {
    const chit = await buildChitObject();
    if (!chit) return;

    const exception = { date: dateStr };
    if (chit.title) exception.title = chit.title;
    if (chit.start_datetime) exception.start_datetime = chit.start_datetime;
    if (chit.end_datetime) exception.end_datetime = chit.end_datetime;
    if (chit.due_datetime) exception.due_datetime = chit.due_datetime;
    if (chit.point_in_time) exception.point_in_time = chit.point_in_time;
    if (chit.note) exception.note = chit.note;
    if (chit.location) exception.location = chit.location;

    const resp = await fetch(`/api/chits/${chit.id}/recurrence-exceptions`, {
      method: 'PATCH',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ exception })
    });

    if (!resp.ok) throw new Error(await resp.text());

    markEditorSaved();
    window.location.href = _getEditorReturnUrl();
  } catch (error) {
    console.error('[_saveInstanceException] Error:', error);
    cwocToast('Failed to save instance changes.', 'error');
  }
}

let _isSaving = false;

/**
 * Show a toast if the chit was just assigned to a different user.
 * Compares the saved assigned_to against the original loaded value.
 */
function _showAssignmentToast(chit) {
  var assignedTo = chit.assigned_to || null;
  var currentUser = (typeof getCurrentUser === 'function') ? getCurrentUser() : null;
  var currentUserId = currentUser ? currentUser.user_id : null;

  // Only toast if assigned to someone else and it's a new assignment
  if (assignedTo && assignedTo !== currentUserId && assignedTo !== window._originalAssignedTo) {
    var name = (typeof _getUserDisplayName === 'function') ? _getUserDisplayName(assignedTo) : 'user';
    cwocToast('📋 ' + name + ' has been notified of their assignment.', 'success');
  }
  // Update the tracked value
  window._originalAssignedTo = assignedTo;
}

async function saveChitData() {
  if (_isSaving) return;
  _isSaving = true;

  if (window._editingInstance) {
    try { return await _saveInstanceException(window._editingInstance); }
    finally { _isSaving = false; }
  }

  try {
    const chit = await buildChitObject();
    if (!chit) return;

    const isNewChit = !(await chitExists(chit.id));
    const method = isNewChit ? "POST" : "PUT";
    const url = isNewChit ? "/api/chits" : `/api/chits/${chit.id}`;

    const response = await fetch(url, {
      method,
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(chit),
    });

    if (!response.ok) {
      const errorText = await response.text();
      throw new Error(`Failed to save chit: ${response.status} - ${errorText}`);
    }

    const updatedChit = await response.json();

    if (
      updatedChit.is_project_master &&
      typeof saveProjectChanges === "function"
    ) {
      await saveProjectChanges();
    }

    // Update pending project addition/removal with the actual saved chit ID
    // (backend generates its own UUID for new chits, so the client-side ID may differ)
    if (window._pendingProjectAddition) {
      window._pendingProjectAddition.chitId = updatedChit.id;
    }
    if (window._pendingProjectRemoval) {
      window._pendingProjectRemoval.chitId = updatedChit.id;
    }

    await _executePendingProjectRemoval();
    await _executePendingProjectAddition();

    window.currentChitId = updatedChit.id;
    markEditorSaved();
    _showAssignmentToast(updatedChit);

    // Create desktop-targeted notifications (removes them from chit alerts)
    await _createDesktopNotifications(updatedChit.id, updatedChit.title);

    if (typeof syncSend === 'function') syncSend('chits_changed', {});
    if (typeof cwocTabSyncInvalidate === 'function') cwocTabSyncInvalidate();
    _editorSavedBeforeLeave = true;
    window.location.href = _getEditorReturnUrl();
  } catch (error) {
    console.error("[saveChitData] Error saving chit:", error);
    cwocToast("Failed to save chit. Check console for details.", "error");
  } finally {
    _isSaving = false;
  }
}

async function chitExists(chitId) {
  try {
    const response = await fetch(`/api/chit/${chitId}`);
    return response.ok;
  } catch {
    return false;
  }
}

function saveChit() {
  saveChitData();
}

/**
 * Save the chit and stay on the editor page (don't navigate away).
 */
async function saveChitAndStay() {
  if (window._editingInstance) {
    try {
      const chit = await buildChitObject();
      if (!chit) return;
      const exception = { date: window._editingInstance };
      if (chit.title) exception.title = chit.title;
      if (chit.start_datetime) exception.start_datetime = chit.start_datetime;
      if (chit.end_datetime) exception.end_datetime = chit.end_datetime;
      if (chit.due_datetime) exception.due_datetime = chit.due_datetime;
      if (chit.point_in_time) exception.point_in_time = chit.point_in_time;
      if (chit.note) exception.note = chit.note;
      if (chit.location) exception.location = chit.location;
      const resp = await fetch(`/api/chits/${chit.id}/recurrence-exceptions`, {
        method: 'PATCH',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ exception })
      });
      if (!resp.ok) throw new Error(await resp.text());
      if (typeof syncSend === 'function') syncSend('chits_changed', {});
      if (typeof cwocTabSyncInvalidate === 'function') cwocTabSyncInvalidate();
      setSaveButtonSaved();
    } catch (error) {
      console.error("[saveChitAndStay] Instance error:", error);
      cwocToast("Failed to save instance changes.", "error");
    }
    return;
  }

  try {
    const chit = await buildChitObject();
    if (!chit) return;

    const isNewChit = !(await chitExists(chit.id));
    const method = isNewChit ? "POST" : "PUT";
    const url = isNewChit ? "/api/chits" : `/api/chits/${chit.id}`;

    const response = await fetch(url, {
      method,
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(chit),
    });

    if (!response.ok) {
      const errorText = await response.text();
      throw new Error(`Failed to save chit: ${response.status} - ${errorText}`);
    }

    const updatedChit = await response.json();
    window.currentChitId = updatedChit.id;

    const newUrl = new URL(window.location.href);
    newUrl.searchParams.set("id", updatedChit.id);
    window.history.replaceState({}, "", newUrl.toString());
    chitId = updatedChit.id;
    window.isNewChit = false;

    if (updatedChit.is_project_master && typeof saveProjectChanges === "function") {
      await saveProjectChanges();
    }

    // Update pending project addition/removal with the actual saved chit ID
    if (window._pendingProjectAddition) {
      window._pendingProjectAddition.chitId = updatedChit.id;
    }
    if (window._pendingProjectRemoval) {
      window._pendingProjectRemoval.chitId = updatedChit.id;
    }

    await _executePendingProjectRemoval();
    await _executePendingProjectAddition();

    // Create desktop-targeted notifications (removes them from chit alerts)
    await _createDesktopNotifications(updatedChit.id, updatedChit.title);

    if (typeof syncSend === 'function') syncSend('chits_changed', {});
    if (typeof cwocTabSyncInvalidate === 'function') cwocTabSyncInvalidate();
    setSaveButtonSaved();
    _showAssignmentToast(updatedChit);
  } catch (error) {
    console.error("[saveChitAndStay] Error:", error);
    cwocToast("Failed to save chit. Check console for details.", "error");
  }
}

function deleteChit() {
  if (!chitId) {
    cwocToast("No chit to delete.", "error");
    return;
  }
  cwocConfirm('This action cannot be undone.', {
    title: 'Delete Chit?',
    confirmLabel: '🗑️ Delete',
    danger: true
  }).then(function (confirmed) {
    if (confirmed) {
      performDeleteChit();
    }
  });
}

function performDeleteChit() {
  var title = document.getElementById("title")?.value || "(Untitled)";
  var deletedId = chitId;
  fetch("/api/chits/" + deletedId, { method: "DELETE" })
    .then(function (response) {
      if (!response.ok) throw new Error("HTTP error! status: " + response.status);
      return response.json();
    })
    .then(function () {
      if (typeof syncSend === 'function') syncSend('chits_changed', {});
      if (typeof cwocTabSyncInvalidate === 'function') cwocTabSyncInvalidate();
      // Store undo info for the dashboard to pick up
      try {
        sessionStorage.setItem('cwoc_pending_undo', JSON.stringify({
          id: deletedId,
          title: title,
          time: Date.now()
        }));
      } catch (e) { /* ignore */ }
      // Exit to the page we came from (kiosk, dashboard, etc.)
      window.location.href = _getEditorReturnUrl();
    })
    .catch(function (err) {
      console.error("Error deleting chit:", err);
      cwocToast("Failed to delete chit. Check console for details.", "error");
    });
}

function setSaveButtonSaved() {
  if (window._cwocSave) window._cwocSave.markSaved();
}

async function cancelOrExit() {
  // If there's text in the checklist input box or active editing, commit it
  if (window.checklist && window.checklist.hasPendingContent()) {
    window.checklist.commitPendingContent();
  }

  // If checklist autosave is active (and full auto-save is NOT handling checklist),
  // force an immediate save before leaving and await it
  if (_isChecklistAutosaveActive() && !(window._autoSave && window._autoSave.isEnabled())
      && window.currentChitId && !window.isNewChit) {
    if (_checklistAutosaveTimer) { clearTimeout(_checklistAutosaveTimer); _checklistAutosaveTimer = null; }
    await _doChecklistAutosave();
  }

  // Auto-save exit handling — takes precedence when auto-save is enabled
  if (window._autoSave && window._autoSave.isEnabled()) {
    _handleAutoSaveExit();
    return;
  }

  if (window._cwocSave) {
    window._cwocSave.cancelOrExit();
  } else {
    _cancelServerTimersForChit();
    window.location.href = _getEditorReturnUrl();
  }
}

/**
 * Handle exit when auto-save is enabled.
 * - If all saved: navigate immediately
 * - If save in progress: wait for completion, then navigate
 * - If changes pending: trigger immediate save, then navigate on success
 * - If immediate save fails: show Discard/Retry modal
 */
async function _handleAutoSaveExit() {
  var autoSave = window._autoSave;
  var state = autoSave.getState();
  var url = _getEditorReturnUrl();

  // All saved — navigate immediately without prompt
  if (state === 'saved') {
    _cancelServerTimersForChit();
    window._cwocSkipBeforeUnload = true;
    window.location.href = url;
    return;
  }

  // Save in progress — wait for it to complete, then navigate
  if (state === 'saving') {
    // Poll until save completes (check every 200ms, timeout after 10s)
    var waited = 0;
    var pollInterval = setInterval(function () {
      waited += 200;
      var currentState = autoSave.getState();
      if (currentState === 'saved') {
        clearInterval(pollInterval);
        _cancelServerTimersForChit();
        window._cwocSkipBeforeUnload = true;
        window.location.href = url;
      } else if (currentState === 'error' || waited >= 10000) {
        clearInterval(pollInterval);
        // Save failed or timed out — show Discard/Retry modal
        _showAutoSaveExitFailModal(url);
      }
    }, 200);
    return;
  }

  // Changes pending (or error state) — trigger immediate save
  try {
    await autoSave.saveImmediately();
    _cancelServerTimersForChit();
    window._cwocSkipBeforeUnload = true;
    window.location.href = url;
  } catch (e) {
    console.error('[cancelOrExit] Auto-save immediate save failed:', e);
    _showAutoSaveExitFailModal(url);
  }
}

/**
 * Show a Discard/Retry modal when auto-save exit fails.
 * Uses cwocConfirm pattern for consistent parchment-themed modals.
 */
async function _showAutoSaveExitFailModal(url) {
  var existing = document.getElementById('cwoc-autosave-exit-modal');
  if (existing) existing.remove();

  var overlay = document.createElement('div');
  overlay.id = 'cwoc-autosave-exit-modal';
  overlay.className = 'modal';
  overlay.style.display = 'flex';
  overlay.innerHTML = '<div class="modal-content">'
    + '<h3>Save Failed</h3>'
    + '<p>Your changes could not be saved. What would you like to do?</p>'
    + '<div style="display:flex;gap:8px;justify-content:flex-end;flex-wrap:wrap;">'
    + '<button class="standard-button" id="cwoc-autosave-retry">🔄 Retry</button>'
    + '<button class="standard-button" id="cwoc-autosave-discard" style="background:#a0522d;color:#fdf5e6;">🗑️ Discard</button>'
    + '</div>'
    + '</div>';
  document.body.appendChild(overlay);

  document.getElementById('cwoc-autosave-retry').onclick = function () {
    overlay.remove();
    // Retry the exit flow
    _handleAutoSaveExit();
  };

  document.getElementById('cwoc-autosave-discard').onclick = function () {
    overlay.remove();
    if (typeof _cancelServerTimersForChit === 'function') _cancelServerTimersForChit();
    if (typeof rollbackAttachmentChanges === 'function') rollbackAttachmentChanges();
    window._cwocSkipBeforeUnload = true;
    window.location.href = url;
  };

  // ESC closes the modal (treated as cancel — stay on page)
  var onKey = function (e) {
    if (e.key === 'Escape') {
      e.stopImmediatePropagation();
      e.preventDefault();
      overlay.remove();
      document.removeEventListener('keydown', onKey, true);
    }
  };
  document.addEventListener('keydown', onKey, true);
}

/**
 * Navigate to a URL with an unsaved-changes check.
 * If there are unsaved changes, shows the CWOC modal with Save/Discard/Cancel.
 * Otherwise navigates directly.
 */
function _navigateWithSaveCheck(url) {
  // Commit any pending checklist content before leaving
  if (window.checklist && window.checklist.hasPendingContent()) {
    window.checklist.commitPendingContent();
  }

  // Force immediate checklist autosave if active
  if (typeof _isChecklistAutosaveActive === 'function' && _isChecklistAutosaveActive() && window.currentChitId && !window.isNewChit) {
    if (_checklistAutosaveTimer) { clearTimeout(_checklistAutosaveTimer); _checklistAutosaveTimer = null; }
    _doChecklistAutosave();
  }

  if (window._cwocSave && window._cwocSave.hasChanges()) {
    cwocUnsavedModal().then(function(result) {
      if (result === 'save') {
        if (typeof saveChitAndStay === 'function') {
          saveChitAndStay().then(function() {
            window._cwocSkipBeforeUnload = true;
            window.location.href = url;
          });
        }
      } else if (result === 'discard') {
        if (typeof _cancelServerTimersForChit === 'function') _cancelServerTimersForChit();
        if (typeof rollbackAttachmentChanges === 'function') rollbackAttachmentChanges();
        window._cwocSkipBeforeUnload = true;
        window.location.href = url;
      }
      // 'cancel' — do nothing, stay on page
    });
  } else {
    window._cwocSkipBeforeUnload = true;
    window.location.href = url;
  }
}

/**
 * Cancel all server-registered timer tasks for the current chit.
 * Called when the user exits the editor without saving, so unsaved
 * timers don't fire Ntfy notifications for abandoned edits.
 */
function _cancelServerTimersForChit() {
  var _chitId = window.currentChitId;
  if (!_chitId) {
    try { _chitId = new URLSearchParams(window.location.search).get('id'); } catch(e) {}
  }
  if (!_chitId) return;

  // Check if there are any running timers to cancel
  if (!window._timerRuntime || typeof window._timerRuntime !== 'object') return;

  Object.keys(window._timerRuntime).forEach(function(k) {
    var rt = window._timerRuntime[k];
    if (rt && rt.running) {
      var idx = parseInt(k);
      // Use sendBeacon for reliability during page unload
      var payload = JSON.stringify({ source_type: 'chit', source_id: _chitId, alert_index: idx });
      if (navigator.sendBeacon) {
        navigator.sendBeacon('/api/timer-state-cancel', payload);
      } else {
        fetch('/api/timer-state', {
          method: 'DELETE', headers: { 'Content-Type': 'application/json' },
          body: payload, keepalive: true
        }).catch(function() {});
      }
    }
  });
}

// Track whether the chit was saved — if not, cancel timers on page unload
var _editorSavedBeforeLeave = false;

window.addEventListener('beforeunload', function(e) {
  if (window._cwocSkipBeforeUnload) return;
  // Commit any pending checklist content and force-save
  if (window.checklist && window.checklist.hasPendingContent()) {
    window.checklist.commitPendingContent();
  }
  // Only use checklist-specific autosave if full auto-save is NOT handling it
  if (typeof _isChecklistAutosaveActive === 'function' && _isChecklistAutosaveActive()
      && !(window._autoSave && window._autoSave.isEnabled())
      && window.currentChitId && !window.isNewChit) {
    if (_checklistAutosaveTimer) { clearTimeout(_checklistAutosaveTimer); _checklistAutosaveTimer = null; }
    _doChecklistAutosave();
  }
  // Prompt the user only if there are non-checklist unsaved changes
  if (window._cwocSave && window._cwocSave.hasChanges()) {
    e.preventDefault();
    e.returnValue = '';
    return '';
  }
  // Clean up server timers if not saved
  if (!_editorSavedBeforeLeave) {
    _cancelServerTimersForChit();
  }
});

function markEditorUnsaved() {
  setSaveButtonUnsaved();
}

function markEditorSaved() {
  setSaveButtonSaved();
}

function togglePinned() {
  const input = document.getElementById("pinned");
  const btn = document.getElementById("pinnedButton");
  if (!input) return;
  const isNowPinned = input.value !== "true";
  input.value = isNowPinned ? "true" : "false";
  if (btn) {
    const icon = btn.querySelector("i");
    if (icon) {
      icon.classList.toggle("fas", isNowPinned);
      icon.classList.toggle("far", !isNowPinned);
    }
    btn.title = isNowPinned ? "Pinned (click to unpin)" : "Not pinned (click to pin)";
  }
  setSaveButtonUnsaved();
}

function toggleHideInCalendar() {
  var cb = document.getElementById("showOnCalendar");
  if (!cb) return;
  var isNowHidden = cb.checked; // currently shown → hide it
  cb.checked = !isNowHidden;
  _updateHideCalendarButton(!isNowHidden);
  setSaveButtonUnsaved();
}

function _updateHideCalendarButton(isHidden) {
  // Update the options menu label
  var label = document.getElementById("optMenuHideCalLabel");
  if (label) label.textContent = isHidden ? "Show in Calendar" : "Hide in Calendar";
  var menuItem = document.getElementById("optMenuHideCalendar");
  if (menuItem) {
    menuItem.classList.toggle("active-option", isHidden);
  }
}

// ── Options quick menu ───────────────────────────────────────────────────────

function _toggleOptionsMenu(event) {
  if (event) event.stopPropagation();
  var menu = document.getElementById("editorOptionsMenu");
  if (!menu) return;
  if (menu.style.display !== "none") {
    _closeOptionsMenu();
    return;
  }
  // Position near the Options button — left-aligned dropdown
  var btn = document.getElementById("editorMoreBtn");
  if (btn) {
    var rect = btn.getBoundingClientRect();
    menu.style.top = (rect.bottom + 4) + "px";
    menu.style.left = rect.left + "px";
    menu.style.right = "auto";
  }
  // Update archive label
  var archiveLabel = document.getElementById("optMenuArchiveLabel");
  var archivedVal = document.getElementById("archived");
  if (archiveLabel && archivedVal) {
    archiveLabel.textContent = archivedVal.value === "true" ? "Unarchive" : "Archive";
  }
  // Update reminder label
  var reminderLabel = document.getElementById("optMenuReminderLabel");
  var notifVal = document.getElementById("notification");
  if (reminderLabel && notifVal) {
    reminderLabel.textContent = notifVal.value === "true" ? "Remove Reminder" : "Mark as Reminder";
  }
  // Update snooze label
  var snoozeLabel = document.getElementById("optMenuSnoozeLabel");
  if (snoozeLabel) {
    var isSnoozed = window._currentSnoozedUntil && new Date(window._currentSnoozedUntil) > new Date();
    snoozeLabel.textContent = isSnoozed ? "Snoozed" : "Snooze";
  }
  // Hide email option if already an email chit
  var emailOpt = document.getElementById("optMenuEmail");
  if (emailOpt) {
    var emailSection = document.getElementById("emailSection");
    var isEmail = emailSection && emailSection.classList.contains('email-active');
    emailOpt.style.display = isEmail ? 'none' : '';
  }
  menu.style.display = "block";
  // Close on outside click
  setTimeout(function() {
    document.addEventListener("click", _closeOptionsMenuOnOutside, true);
  }, 0);
}

function _closeOptionsMenu() {
  var menu = document.getElementById("editorOptionsMenu");
  if (menu) menu.style.display = "none";
  document.removeEventListener("click", _closeOptionsMenuOnOutside, true);
}

function _closeOptionsMenuOnOutside(e) {
  var menu = document.getElementById("editorOptionsMenu");
  if (menu && !menu.contains(e.target) && e.target.id !== "editorMoreBtn" && !e.target.closest('#editorMoreBtn')) {
    _closeOptionsMenu();
  }
}

function _optToggleHideCalendar() {
  toggleHideInCalendar();
  _closeOptionsMenu();
}

function _optNestClick() {
  _closeOptionsMenu();
  if (typeof _nestButtonClick === 'function') _nestButtonClick();
}

function _optAuditLog() {
  _closeOptionsMenu();
  var chitId = new URLSearchParams(window.location.search).get('id') || '';
  if (chitId) {
    _navigateWithSaveCheck('/frontend/html/audit-log.html?entity_type=chit&entity_id=' + encodeURIComponent(chitId));
  }
}

function _optQR() {
  _closeOptionsMenu();
  if (typeof _showQRCode === 'function') _showQRCode();
}

function _optEmail() {
  _closeOptionsMenu();
  if (typeof _activateEmailZone === 'function') _activateEmailZone();
}

function _optPrintChit() {
  _closeOptionsMenu();
  if (typeof _printChit === 'function') _printChit();
}

function _optArchive() {
  _closeOptionsMenu();
  if (typeof toggleArchived === 'function') toggleArchived();
}

function _optToggleReminder() {
  _closeOptionsMenu();
  var hidden = document.getElementById('notification');
  if (!hidden) return;
  var current = (hidden.value === 'true');
  hidden.value = current ? '' : 'true';
  if (typeof setSaveButtonUnsaved === 'function') setSaveButtonUnsaved();
  cwocToast(current ? 'Reminder flag removed' : 'Marked as Reminder', 'success');
}

function _optSnooze() {
  _closeOptionsMenu();
  if (typeof _openSnoozeModal === 'function') _openSnoozeModal();
}

function _optDelete() {
  _closeOptionsMenu();
  if (typeof deleteChit === 'function') deleteChit();
}

function toggleArchived() {
  const input = document.getElementById("archived");
  const btn = document.getElementById("archivedButton");
  if (!input) return;
  const isNowArchived = input.value !== "true";
  input.value = isNowArchived ? "true" : "false";
  if (btn) {
    btn.textContent = isNowArchived ? "📦 Archived" : "📦 Archive";
    btn.classList.toggle("archived-active", isNowArchived);
    btn.title = isNowArchived ? "Archived (click to unarchive)" : "Not archived (click to archive)";
  }
  setSaveButtonUnsaved();
}

function _showQRCode(e) {
  if (!chitId) { cwocToast('Save the chit first to generate a QR code.', 'info'); return; }
  var existing = document.getElementById('cwoc-qr-overlay');
  if (existing) { existing.remove(); return; }

  var isLink = e && e.shiftKey;

  function _showMode(mode) {
    var existing2 = document.getElementById('cwoc-qr-overlay');
    if (existing2) existing2.remove();

    if (mode === 'link') {
      var url = window.location.origin + '/frontend/html/editor.html?id=' + chitId;
      var overlay = showQRModal({ title: '🔗 Link QR Code', data: url, info: url });
      _addModeToggle(overlay, 'link');
    } else {
      var chitData = {
        _cwoc: window._instanceId || 'unknown',
        id: chitId,
        title: document.getElementById('title')?.value || '',
        note: document.getElementById('note')?.value || '',
        status: document.getElementById('status')?.value || '',
        priority: document.getElementById('priority')?.value || '',
        tags: (window._currentTagSelection || []).join(';'),
        due: document.getElementById('due_datetime')?.value || '',
        start: document.getElementById('start_datetime')?.value || '',
        end: document.getElementById('end_datetime')?.value || '',
      };
      var json = JSON.stringify(chitData);
      var overlay = showQRModal({
        title: '📦 Data QR Code',
        data: json,
        ecl: json.length > 500 ? 'L' : 'M',
        info: json.length + ' chars encoded',
      });
      _addModeToggle(overlay, 'data');
    }
  }

  function _addModeToggle(overlay, activeMode) {
    var modal = overlay.querySelector('div > div');
    if (!modal) return;
    var closeBtn = modal.querySelector('button');
    var toggleRow = document.createElement('div');
    toggleRow.style.cssText = 'display:flex;gap:6px;margin-top:8px;justify-content:center;';
    var btnStyle = 'padding:6px 12px;border:1px solid #6b4e31;border-radius:4px;cursor:pointer;font-family:inherit;font-size:0.85em;flex:1;';
    var dataBtn = document.createElement('button');
    dataBtn.style.cssText = btnStyle + (activeMode === 'data' ? 'background:#d4c5a9;font-weight:bold;' : 'background:#fdf5e6;');
    dataBtn.textContent = '📦 Data';
    dataBtn.addEventListener('click', function () { _showMode('data'); });
    var linkBtn = document.createElement('button');
    linkBtn.style.cssText = btnStyle + (activeMode === 'link' ? 'background:#d4c5a9;font-weight:bold;' : 'background:#fdf5e6;');
    linkBtn.textContent = '🔗 Link';
    linkBtn.addEventListener('click', function () { _showMode('link'); });
    toggleRow.appendChild(dataBtn);
    toggleRow.appendChild(linkBtn);
    if (closeBtn) modal.insertBefore(toggleRow, closeBtn);
    else modal.appendChild(toggleRow);
  }

  _showMode(isLink ? 'link' : 'data');

  if (!window._instanceId) {
    fetch('/api/instance-id').then(function (r) { return r.ok ? r.json() : {}; }).then(function (d) {
      window._instanceId = d.instance_id || 'unknown';
    }).catch(function () {});
  }
}
