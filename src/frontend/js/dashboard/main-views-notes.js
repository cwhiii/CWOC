/**
 * main-views-notes.js — Notes masonry view.
 *
 * Contains:
 *   - displayNotesView (masonry layout with inline editing, drag reorder)
 *
 * Depends on: main-views.js (shared helpers), shared.js (applyNotesLayout,
 *   enableNotesDragReorder, enableDragToReorder), main.js globals
 */


function displayNotesView(chitsToDisplay) {
  const chitList = document.getElementById("chit-list");
  chitList.innerHTML = "";
  const notesView = document.createElement("div");
  notesView.className = "notes-view";
  enableNotesWheelRouting(notesView); // wheel = page scroll, Shift+wheel = scroll card
  const _viSettings = (window._cwocSettings || {}).visual_indicators || {};

  const filteredNotes = [...chitsToDisplay].filter((chit) => chit.note && chit.note.trim() !== "");
  const sortedChits = currentSortField ? filteredNotes : filteredNotes.sort((a, b) => {
      // Pinned items always sort to the top
      if (a.pinned && !b.pinned) return -1;
      if (!a.pinned && b.pinned) return 1;
      const dateA = new Date(
        a.modified_datetime || a.created_datetime || a.start_datetime || 0,
      );
      const dateB = new Date(
        b.modified_datetime || b.created_datetime || b.start_datetime || 0,
      );
      return dateB - dateA;
    });

  if (sortedChits.length === 0) {
    notesView.innerHTML = _emptyState("No notes found.");
  } else {
    sortedChits.forEach((chit) => {
      const chitElement = document.createElement("div");
      chitElement.className = "chit-card";
      chitElement.dataset.chitId = chit.id;
      applyChitColors(chitElement, chitColor(chit));
      if (chit.archived) chitElement.classList.add("archived-chit");
      if (_isDeclinedByCurrentUser(chit)) chitElement.classList.add("declined-chit");

      // Simple title with icons
      const titleRow = document.createElement("div");
      titleRow.style.cssText = "display:flex;align-items:center;gap:0.3em;font-weight:bold;margin-bottom:0.2em;";
      if (chit.pinned) { const i = document.createElement('i'); i.className = 'fas fa-bookmark'; i.title = 'Pinned'; i.style.fontSize = '0.85em'; titleRow.appendChild(i); }
      if (chit.archived) { const i = document.createElement('span'); i.textContent = '📦'; i.title = 'Archived'; titleRow.appendChild(i); }
      if (chit.snoozed_until && new Date(chit.snoozed_until) > new Date()) { const i = document.createElement('span'); i.textContent = '😴'; i.title = 'Snoozed until ' + new Date(chit.snoozed_until).toLocaleString(); titleRow.appendChild(i); }
      // Stealth indicator — visible only to the owner (Requirement 6.5)
      if (chit.stealth) {
        var _notesStealth = typeof getCurrentUser === 'function' ? getCurrentUser() : null;
        if (_notesStealth && chit.owner_id === _notesStealth.user_id) {
          var _nsi = document.createElement('span'); _nsi.textContent = '🥷'; _nsi.title = 'Stealth — hidden from other users'; _nsi.className = 'cwoc-stealth-indicator'; titleRow.appendChild(_nsi);
        }
      }
      // Alert indicators
      if (typeof _getAllIndicators === 'function') {
        const indicators = _getAllIndicators(chit, _viSettings, 'card');
        if (indicators) { const s = document.createElement('span'); s.className = 'alert-indicators'; s.textContent = indicators; titleRow.appendChild(s); }
      }
      // Weather indicator
      if (chit.location && chit.location.trim()) {
        var _nwMode = (_viSettings || {}).weather || 'always';
        if (typeof _shouldShow === 'function' && _shouldShow(_nwMode, 'card')) {
          const wxSpan = document.createElement('span');
          wxSpan.className = 'chit-weather-indicator';

          // Prefer stored weather_data from backend
          var _nwWd = chit.weather_data;
          if (typeof _nwWd === 'string') { try { _nwWd = JSON.parse(_nwWd); } catch (e) { _nwWd = null; } }
          if (_nwWd && _nwWd.weather_code !== undefined && _nwWd.high !== undefined && _nwWd.low !== undefined) {
            var _nwIcon = _getWeatherIcon(_nwWd.weather_code);
            var _nwHighF = _convertTemp(_nwWd.high);
            var _nwLowF = _convertTemp(_nwWd.low);
            var _nwStale = _isWeatherStale(_nwWd.updated_time) ? '⏳' : '';
            var _nwTooltip = _nwHighF + '°/' + _nwLowF + '°';
            var _nwPrecipText = _cwocFormatPrecip(_nwWd.precipitation, _nwWd.weather_code);
            if (_nwPrecipText) _nwTooltip += ' · ' + _nwPrecipText;
            if (_nwStale) _nwTooltip += ' (stale)';
            wxSpan.textContent = _nwStale + _nwIcon;
            wxSpan.title = _nwTooltip;
          } else {
            var _nwKey = 'cwoc_wx_' + chit.location.toLowerCase().trim();
            var _nwCached = null;
            try { _nwCached = JSON.parse(localStorage.getItem(_nwKey)); } catch (e) {}
            if (_nwCached && _nwCached.icon && (Date.now() - _nwCached.ts < 3600000)) {
              wxSpan.textContent = _nwCached.icon;
              wxSpan.title = _nwCached.tooltip;
            } else {
              wxSpan.textContent = '⏳';
              wxSpan.title = 'Loading weather…';
              _queueChitWeatherFetch(chit.location, wxSpan);
            }
          }
          titleRow.appendChild(wxSpan);
        }
      }
      // Map location icon (clickable — opens Maps page centered on location)
      if (chit.location && chit.location.trim()) {
        var _nwS = window._cwocSettings;
        if (!_nwS || (_nwS.show_map_thumbnails !== false && _nwS.show_map_thumbnails !== '0')) {
          var _nwMapIcon = document.createElement('i');
          _nwMapIcon.className = 'fas fa-map-marker-alt chit-location-icon';
          _nwMapIcon.title = chit.location + ' — click to view on map';
          _nwMapIcon.style.cursor = 'pointer';
          _nwMapIcon.addEventListener('click', (function(loc) {
            return function(e) {
              e.stopPropagation();
              e.preventDefault();
              window.location.href = '/maps?focus=chit&address=' + encodeURIComponent(loc);
            };
          })(chit.location));
          titleRow.appendChild(_nwMapIcon);
        }
      }
      const titleSpan = document.createElement('span');
      titleSpan.textContent = chit.title || '(Untitled)';
      titleRow.appendChild(titleSpan);

      // Status / Severity / Priority badges (only if non-blank)
      if (chit.status) {
        var _nStatusSpan = document.createElement('span');
        _nStatusSpan.textContent = chit.status;
        _nStatusSpan.style.cssText = 'font-size:0.75em;opacity:0.85;margin-left:0.4em;font-weight:normal;';
        if (chit.status === 'Blocked') {
          var _nBlockedCol = (window._cwocSettings && window._cwocSettings.blocked_border_color) || '#DAA520';
          _nStatusSpan.style.cssText = 'font-size:0.75em;margin-left:0.4em;font-weight:bold;padding:1px 5px;border-radius:3px;background:' + _nBlockedCol + ';color:' + contrastColorForBg(_nBlockedCol) + ';';
        }
        titleRow.appendChild(_nStatusSpan);
      }
      if (chit.severity) {
        var _nSevSpan = document.createElement('span');
        _nSevSpan.textContent = chit.severity;
        _nSevSpan.style.cssText = 'font-size:0.75em;opacity:0.85;margin-left:0.4em;font-weight:normal;';
        titleRow.appendChild(_nSevSpan);
      }
      if (chit.priority) {
        var _nPriSpan = document.createElement('span');
        _nPriSpan.textContent = chit.priority;
        _nPriSpan.style.cssText = 'font-size:0.75em;opacity:0.85;margin-left:0.4em;font-weight:normal;';
        titleRow.appendChild(_nPriSpan);
      }

      // Owner badge — show only when owner differs from current user
      if (chit.owner_display_name) {
        var _notesUser = typeof getCurrentUser === 'function' ? getCurrentUser() : null;
        if (!_notesUser || chit.owner_display_name !== _notesUser.display_name) {
          var _notesOwner = document.createElement('span');
          _notesOwner.className = 'cwoc-owner-badge';
          _notesOwner.textContent = '👤 ' + chit.owner_display_name;
          _notesOwner.title = 'Owner: ' + chit.owner_display_name;
          titleRow.appendChild(_notesOwner);
        }
      }

      // Assignee display name (Requirement 7.4)
      if (chit.assigned_to_display_name) {
        var _notesAssignee = document.createElement('span');
        _notesAssignee.className = 'cwoc-assignee-badge';
        _notesAssignee.textContent = '📌 ' + chit.assigned_to_display_name;
        _notesAssignee.title = 'Assigned to: ' + chit.assigned_to_display_name;
        titleRow.appendChild(_notesAssignee);
      }

      chitElement.appendChild(titleRow);

      const noteEl = document.createElement("div");
      noteEl.className = "note-content";
      noteEl.style.cssText = "overflow-y:auto;";
      if (typeof marked !== "undefined" && chit.note) {
        noteEl.innerHTML = resolveChitLinks(marked.parse(chit.note, { breaks: true }), chits);
      } else {
        noteEl.style.whiteSpace = "pre-wrap";
        noteEl.textContent = chit.note;
      }
      chitElement.appendChild(noteEl);

      // Double-click: open in editor.
      chitElement.addEventListener("dblclick", () => {
        storePreviousState();
        window.location.href = `/editor?id=${chit.id}`;
      });
      // Single click on note text: edit in place
      noteEl.addEventListener("click", (e) => {
        if (e.shiftKey) return; // shift+click handled on card level
        e.stopPropagation();
        // Prevent inline editing for viewer-role shared chits
        if (_isViewerRole(chit)) return;
        // Toggle in-place editing
        if (noteEl.contentEditable === 'true') return;
        noteEl.contentEditable = 'true';
        noteEl.style.outline = '2px solid #8b4513';
        noteEl.style.borderRadius = '4px';
        noteEl.style.padding = '6px';
        noteEl.style.whiteSpace = 'pre-wrap';
        noteEl.style.maxHeight = 'none';
        noteEl.style.overflow = 'visible';
        noteEl.style.userSelect = 'text';
        chitElement.style.cursor = 'auto';
        chitElement.style.overflow = 'visible';
        chitElement.style.userSelect = 'text';
        chitElement.setAttribute('draggable', 'false');
        noteEl.textContent = chit.note || '';
        noteEl.focus();
        // Re-layout so cards below push down to accommodate expanded height
        var _notesContainer = chitElement.closest('.notes-view');
        if (_notesContainer && typeof applyNotesLayout === 'function') {
          setTimeout(function() { applyNotesLayout(_notesContainer); }, 10);
        }
        const saveEdit = () => {
          noteEl.contentEditable = 'false';
          noteEl.style.outline = '';
          noteEl.style.padding = '';
          noteEl.style.maxHeight = '';
          noteEl.style.overflow = '';
          noteEl.style.userSelect = '';
          chitElement.style.cursor = 'grab';
          chitElement.style.overflow = '';
          chitElement.style.userSelect = '';
          chitElement.removeAttribute('draggable');
          const newNote = noteEl.textContent;
          if (newNote !== chit.note) {
            fetch(`/api/chits/${chit.id}`, {
              method: 'PUT',
              headers: { 'Content-Type': 'application/json' },
              body: JSON.stringify({ ...chit, note: newNote })
            }).then(r => { if (r.ok) { chit.note = newNote; fetchChits(); } });
          } else {
            if (typeof marked !== 'undefined' && chit.note) {
              noteEl.innerHTML = resolveChitLinks(marked.parse(chit.note, { breaks: true }), chits);
            }
          }
          // Re-layout after exiting edit mode (cards snap back)
          if (_notesContainer && typeof applyNotesLayout === 'function') {
            setTimeout(function() { applyNotesLayout(_notesContainer); }, 10);
          }
        };
        noteEl.addEventListener('blur', saveEdit, { once: true });
        noteEl.addEventListener('keydown', (ke) => {
          if (ke.key === 'Escape') { ke.preventDefault(); noteEl.blur(); }
        });
        // Re-layout as user types (card height may change)
        var _relayoutTimer = null;
        var _inputHandler = function() {
          clearTimeout(_relayoutTimer);
          _relayoutTimer = setTimeout(function() {
            if (_notesContainer && typeof applyNotesLayout === 'function') applyNotesLayout(_notesContainer);
          }, 150);
        };
        noteEl.addEventListener('input', _inputHandler);
        noteEl.addEventListener('blur', function() { noteEl.removeEventListener('input', _inputHandler); }, { once: true });
      });
      // Shift+click on card: open quick-edit modal
      chitElement.addEventListener("click", (e) => {
        if (!e.shiftKey) return;
        e.preventDefault();
        if (typeof showQuickEditModal === 'function' && !_isViewerRole(chit)) {
          showQuickEditModal(chit, function () { displayChits(); });
        }
      });
      // Right-click on card: open context menu
      chitElement.addEventListener("contextmenu", (e) => {
        e.preventDefault();
        if (typeof _showChitContextMenu === 'function' && !_isViewerRole(chit)) {
          _showChitContextMenu(e, chit, function () { displayChits(); });
        }
      });
      // Long-press on mobile: open quick-edit modal (same as shift-click on desktop)
      // Uses unified touch gesture: drag to reorder, very long press to quick-edit
      // (enableTouchGesture is attached after all cards are added, via enableNotesDragReorder)
      notesView.appendChild(chitElement);
    });
  }
  chitList.appendChild(notesView);

  // Restore saved column assignments from localStorage
  const savedOrder = getManualOrder('Notes');
  if (Array.isArray(savedOrder) && savedOrder.length > 0 && typeof savedOrder[0] === 'object') {
    // New format: [{id, col}, ...]
    // Check if all are in col 0 (buggy save) — if so, ignore and let auto-distribute
    const allCol0 = savedOrder.every(e => e.col === 0);
    if (!allCol0) {
      const colMap = {};
      savedOrder.forEach(entry => { if (entry.id && entry.col !== undefined) colMap[entry.id] = entry.col; });
      notesView.querySelectorAll('.chit-card').forEach(card => {
        const id = card.dataset.chitId;
        if (id in colMap) card.dataset.col = colMap[id];
      });
    }
  }

  // Apply column-persistent layout — delay to ensure markdown is rendered
  setTimeout(() => {
    applyNotesLayout(notesView);
    // Re-measure after images/markdown finish rendering
    setTimeout(() => applyNotesLayout(notesView), 200);
    // Final safety re-layout in case container width wasn't ready
    setTimeout(() => applyNotesLayout(notesView), 500);
  }, 50);

  // Re-layout on window resize
  const resizeHandler = () => {
    if (currentTab === 'Notes') {
      var nv = document.querySelector('.notes-view');
      if (nv) applyNotesLayout(nv);
    }
  };
  window.removeEventListener('resize', window._notesResizeHandler);
  window._notesResizeHandler = resizeHandler;
  window.addEventListener('resize', resizeHandler);

  // On mobile (single column), use the same drag system as Tasks/Checklists
  // which floats the card under the finger with a placeholder.
  // On desktop, use the masonry-aware notes drag.
  var _notesMobileMode = (window.innerWidth <= 480);
  if (_notesMobileMode) {
    // Build long-press map: open quick-edit modal (same as shift-click on desktop)
    var _notesLpMap = {};
    sortedChits.forEach(function (chit) {
      if (_isViewerRole(chit)) return;
      _notesLpMap[chit.id] = function () {
        if (typeof showQuickEditModal === 'function') {
          showQuickEditModal(chit, function () { displayChits(); });
        }
      };
    });
    enableDragToReorder(notesView, 'Notes', function () { displayChits(); }, _notesLpMap);
  } else {
    enableNotesDragReorder(notesView, 'Notes', () => displayChits());
  }
}
