/* ═══════════════════════════════════════════════════════════════════════════
   CWOC Weather Page — weather.js
   Fetches 16-day forecasts for all saved locations and renders a table.
   ═══════════════════════════════════════════════════════════════════════════ */

// _wxPageIcons — now in shared-utils.js as _cwocWeatherIcons

function _wxPageGetIcon(code) { return _cwocGetWeatherIcon(code); }

// _wxPageC2F — removed, use _convertTemp directly

// _wxPrecipType — now in shared-utils.js as _cwocGetPrecipType

/**
 * Check if weather conditions are extreme.
 * Currently: high temp > 5°C (temps are in Celsius from the API).
 */
function _wxIsExtreme(highC, lowC, weatherCode) {
  if (highC !== null && highC !== undefined && highC > 5) return true;
  return false;
}

// _wxFormatPrecip — now in shared-utils.js as _cwocFormatPrecip (with '—' as emptyVal)

// ── Day-of-week abbreviations ────────────────────────────────────────────────
var _wxDow = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'];

// ── Month abbreviations ──────────────────────────────────────────────────────
var _wxMon = ['Jan','Feb','Mar','Apr','May','Jun','Jul','Aug','Sep','Oct','Nov','Dec'];

/** Format a date string (YYYY-MM-DD) for the header. */
function _wxFormatDate(dateStr) {
  var parts = dateStr.split('-');
  var d = new Date(parseInt(parts[0]), parseInt(parts[1]) - 1, parseInt(parts[2]));
  var dow = _wxDow[d.getDay()];
  var mon = _wxMon[d.getMonth()];
  return { dow: dow, label: mon + ' ' + d.getDate() };
}

/** Check if a date string is today. */
function _wxIsToday(dateStr) {
  var now = new Date();
  var todayStr = now.getFullYear() + '-' +
    String(now.getMonth() + 1).padStart(2, '0') + '-' +
    String(now.getDate()).padStart(2, '0');
  return dateStr === todayStr;
}

// ── Main page logic ──────────────────────────────────────────────────────────

/* ── Shared Sidebar Integration ───────────────────────────────────────────── */

function _initWeatherSidebarShared() {
  _cwocInitSidebar({
    page: 'weather',
    currentPage: 'weather',
    onCreateChit: function() {
      window.location.href = '/frontend/html/editor.html';
    },
    onToday: function() {
      var periodSelect = document.getElementById('period-select');
      if (periodSelect) periodSelect.value = 'all';
      _wxOnFilterChange();
    },
    onPeriodChange: function() { _wxOnFilterChange(); },
    onPreviousPeriod: function() { _wxPrevPeriod(); },
    onNextPeriod: function() { _wxNextPeriod(); },
    onFilterChange: function() { _wxOnFilterChange(); },
    onClearFilters: function() { _wxClearFilters(); },
    onWeatherClick: function() { /* no-op, already on weather */ },
    onMapsClick: function() { window.location.href = '/maps'; },
    onContactsClick: function() { window.location.href = '/frontend/html/people.html'; },
    onSettingsClick: function() {
      localStorage.setItem('cwoc_settings_return', '/frontend/html/weather.html');
      window.location.href = '/frontend/html/settings.html';
    },
    onCalculatorClick: function() { if (typeof cwocToggleCalculator === 'function') cwocToggleCalculator(); },
    onReferenceClick: function() { /* no-op */ },
    onHelpClick: function() { window.location.href = '/frontend/html/help.html'; },
    periodOptions: [
      { value: '1hour', label: '1 Hour' },
      { value: 'Day', label: 'Day' },
      { value: 'Work', label: 'Work Hours' },
      { value: 'Week', label: 'Week', selected: true },
      { value: 'SevenDay', label: 'X Days' },
      { value: 'Month', label: 'Month' },
      { value: 'Year', label: 'Year' },
      { value: 'all', label: 'Forecast Max (16 day)' }
    ]
  });

  // Hide the author-info footer (sidebar has its own branding)
  var authorInfo = document.querySelector('.author-info');
  if (authorInfo) authorInfo.style.display = 'none';

  // Hide sections not relevant to weather page
  var orderSection = document.getElementById('section-order');
  if (orderSection) orderSection.style.display = 'none';

  // Hide tab-specific sections
  var tabSections = ['section-kanban', 'section-alarms-mode', 'section-tasks-mode', 'section-indicators', 'section-cal-options'];
  tabSections.forEach(function(id) {
    var el = document.getElementById(id);
    if (el) el.style.display = 'none';
  });

  // Update date display
  _wxUpdateDateDisplay();
}

/* ── Weather page filter/period stubs ─────────────────────────────────────── */

var _wxCurrentPeriodOffset = 0; // offset from "now" for prev/next navigation
var _wxCustomDaysCount = 7;    // X Days count from user settings (capped at 16)
var _wxAllChits = [];          // all chits, stored for sidebar filter matching

function _wxOnFilterChange() {
  _wxCurrentPeriodOffset = (_wxCurrentPeriodOffset === undefined) ? 0 : _wxCurrentPeriodOffset;
  _wxUpdateDateDisplay();
  _wxApplyDateFilter();
}

function _wxClearFilters() {
  var periodSelect = document.getElementById('period-select');
  if (periodSelect) periodSelect.value = 'all';
  _wxCurrentPeriodOffset = 0;
  _wxUpdateDateDisplay();
  _wxApplyDateFilter();
}

function _wxPrevPeriod() {
  _wxCurrentPeriodOffset--;
  _wxUpdateDateDisplay();
  _wxApplyDateFilter();
}

function _wxNextPeriod() {
  _wxCurrentPeriodOffset++;
  _wxUpdateDateDisplay();
  _wxApplyDateFilter();
}

function _wxApplyDateFilter() {
  var periodSelect = document.getElementById('period-select');
  var period = periodSelect ? periodSelect.value : 'all';

  var allBlocks = document.querySelectorAll('.weather-day-block');
  var allHeaders = document.querySelectorAll('.weather-date-header');

  // Read sidebar filter state
  var statusFilters = [];
  document.querySelectorAll('#status-multi input[data-filter="status"]:checked').forEach(function(cb) {
    if (cb.value) statusFilters.push(cb.value);
  });
  var priorityFilters = [];
  document.querySelectorAll('#priority-multi input[data-filter="priority"]:checked').forEach(function(cb) {
    if (cb.value) priorityFilters.push(cb.value);
  });
  var searchText = '';
  var searchEl = document.getElementById('search');
  if (searchEl) searchText = (searchEl.value || '').toLowerCase().trim();

  var hasTagFilter = (window._sidebarTagSelection && window._sidebarTagSelection.length > 0);
  var hasPeopleFilter = (window._sidebarPeopleSelection && window._sidebarPeopleSelection.length > 0);
  var hasAnyChitFilter = statusFilters.length > 0 || priorityFilters.length > 0 || searchText || hasTagFilter || hasPeopleFilter;

  // Calculate date range for period filter
  var startStr = null, endStr = null;
  if (period !== 'all') {
    var now = new Date();
    var start, end;
    if (period === '1hour') {
      // 1 Hour — show today's forecast (weather is daily, not hourly)
      start = new Date(now.getFullYear(), now.getMonth(), now.getDate());
      end = new Date(start);
    } else if (period === 'Day') {
      start = new Date(now.getFullYear(), now.getMonth(), now.getDate() + _wxCurrentPeriodOffset);
      end = new Date(start);
    } else if (period === 'Work') {
      // Work Hours — same as Day (weather is daily)
      start = new Date(now.getFullYear(), now.getMonth(), now.getDate() + _wxCurrentPeriodOffset);
      end = new Date(start);
    } else if (period === 'Week') {
      var dayOfWeek = now.getDay();
      start = new Date(now.getFullYear(), now.getMonth(), now.getDate() - dayOfWeek + (_wxCurrentPeriodOffset * 7));
      end = new Date(start.getFullYear(), start.getMonth(), start.getDate() + 6);
    } else if (period === 'SevenDay') {
      var xDays = Math.min(_wxCustomDaysCount || 7, 16);
      start = new Date(now.getFullYear(), now.getMonth(), now.getDate() + (_wxCurrentPeriodOffset * xDays));
      end = new Date(start.getFullYear(), start.getMonth(), start.getDate() + xDays - 1);
    } else if (period === 'Month') {
      start = new Date(now.getFullYear(), now.getMonth() + _wxCurrentPeriodOffset, 1);
      end = new Date(start.getFullYear(), start.getMonth() + 1, 0);
    } else if (period === 'Year') {
      start = new Date(now.getFullYear() + _wxCurrentPeriodOffset, 0, 1);
      end = new Date(now.getFullYear() + _wxCurrentPeriodOffset, 11, 31);
    }
    if (start && end) {
      startStr = start.getFullYear() + '-' + String(start.getMonth() + 1).padStart(2, '0') + '-' + String(start.getDate()).padStart(2, '0');
      endStr = end.getFullYear() + '-' + String(end.getMonth() + 1).padStart(2, '0') + '-' + String(end.getDate()).padStart(2, '0');
    }
  }

  // If no chit filters active, just apply date range filter
  if (!hasAnyChitFilter) {
    allBlocks.forEach(function(block) {
      var date = block.getAttribute('data-wx-date');
      if (!date) { block.style.display = 'none'; return; }
      if (!startStr) { block.style.display = ''; return; }
      block.style.display = (date >= startStr && date <= endStr) ? '' : 'none';
    });
  } else {
    // Build a set of dates that have matching chits
    var matchingDates = {};
    for (var i = 0; i < _wxAllChits.length; i++) {
      var chit = _wxAllChits[i];
      if (chit.deleted) continue;
      // Status filter
      if (statusFilters.length > 0 && statusFilters.indexOf(chit.status) === -1) continue;
      // Priority filter
      if (priorityFilters.length > 0 && priorityFilters.indexOf(chit.priority) === -1) continue;
      // Text search
      if (searchText) {
        var haystack = ((chit.title || '') + ' ' + (chit.note || '') + ' ' + (chit.location || '')).toLowerCase();
        if (haystack.indexOf(searchText) === -1) continue;
      }
      // Tag filter
      if (hasTagFilter) {
        if (!cwocChitPassesTagFilter(chit.tags)) continue;
      }
      // People filter
      if (hasPeopleFilter) {
        var chitPeople = chit.people;
        if (typeof chitPeople === 'string') { try { chitPeople = JSON.parse(chitPeople); } catch(e) { chitPeople = []; } }
        if (!Array.isArray(chitPeople)) chitPeople = [];
        var peopleMatch = false;
        for (var pi = 0; pi < window._sidebarPeopleSelection.length; pi++) {
          if (chitPeople.indexOf(window._sidebarPeopleSelection[pi]) !== -1) { peopleMatch = true; break; }
        }
        if (!peopleMatch) continue;
      }
      // This chit passes all filters — record its dates
      var dateFields = ['start_datetime', 'due_datetime', 'created_datetime'];
      for (var df = 0; df < dateFields.length; df++) {
        var val = chit[dateFields[df]];
        if (val && typeof val === 'string') {
          var dateOnly = val.substring(0, 10);
          if (/^\d{4}-\d{2}-\d{2}$/.test(dateOnly)) {
            matchingDates[dateOnly] = true;
          }
        }
      }
    }

    // Show/hide blocks: must pass BOTH date range AND chit filter
    allBlocks.forEach(function(block) {
      var date = block.getAttribute('data-wx-date');
      if (!date) { block.style.display = 'none'; return; }
      var inRange = !startStr || (date >= startStr && date <= endStr);
      var hasMatch = matchingDates[date];
      block.style.display = (inRange && hasMatch) ? '' : 'none';
    });
  }

  // Sync date headers with first row's block visibility
  var firstRow = document.querySelector('.weather-row');
  if (firstRow) {
    var rowBlocks = firstRow.querySelectorAll('.weather-day-block');
    allHeaders.forEach(function(header, idx) {
      if (idx < rowBlocks.length) {
        header.style.display = rowBlocks[idx].style.display;
      }
    });
  }
}

function _wxUpdateDateDisplay() {
  var periodSelect = document.getElementById('period-select');
  var period = periodSelect ? periodSelect.value : 'all';
  var yearEl = document.getElementById('year-display');
  var rangeEl = document.getElementById('week-range');

  if (period === 'all') {
    if (yearEl) yearEl.textContent = '';
    if (rangeEl) rangeEl.textContent = 'Forecast Max (16 day)';
    return;
  }

  // Fixed periods — no prev/next navigation
  if (period === '1hour') {
    if (yearEl) yearEl.textContent = '';
    if (rangeEl) rangeEl.textContent = '1 Hour';
    return;
  }

  // Calculate date range based on period and offset
  var now = new Date();
  var start, end;
  var months = ['Jan','Feb','Mar','Apr','May','Jun','Jul','Aug','Sep','Oct','Nov','Dec'];

  if (period === 'Day' || period === 'Work') {
    var d = new Date(now);
    d.setDate(d.getDate() + _wxCurrentPeriodOffset);
    start = d; end = d;
  } else if (period === 'Week') {
    var dayOfWeek = now.getDay();
    start = new Date(now.getFullYear(), now.getMonth(), now.getDate() - dayOfWeek + (_wxCurrentPeriodOffset * 7));
    end = new Date(start.getFullYear(), start.getMonth(), start.getDate() + 6);
  } else if (period === 'SevenDay') {
    var xDays = Math.min(_wxCustomDaysCount || 7, 16);
    start = new Date(now.getFullYear(), now.getMonth(), now.getDate() + (_wxCurrentPeriodOffset * xDays));
    end = new Date(start.getFullYear(), start.getMonth(), start.getDate() + xDays - 1);
  } else if (period === 'Month') {
    start = new Date(now.getFullYear(), now.getMonth() + _wxCurrentPeriodOffset, 1);
    end = new Date(start.getFullYear(), start.getMonth() + 1, 0);
  } else if (period === 'Year') {
    start = new Date(now.getFullYear() + _wxCurrentPeriodOffset, 0, 1);
    end = new Date(now.getFullYear() + _wxCurrentPeriodOffset, 11, 31);
  }

  if (!start) return;

  if (yearEl) yearEl.textContent = start.getFullYear();
  if (rangeEl) {
    if (period === 'Day' || period === 'Work') {
      rangeEl.textContent = months[start.getMonth()] + ' ' + start.getDate();
    } else if (period === 'Year') {
      rangeEl.textContent = start.getFullYear().toString();
    } else {
      var startStr = months[start.getMonth()] + ' ' + start.getDate();
      var endStr = months[end.getMonth()] + ' ' + end.getDate();
      rangeEl.textContent = startStr + ' — ' + endStr;
    }
  }
}

(async function _initWeatherPage() {
  var container = document.getElementById('weather-content');
  if (!container) return;

  // On mobile, build a compact toolbar and hide the desktop header
  var isMobile = window.innerWidth <= 768;
  if (isMobile) {
    var header = document.querySelector('.header-and-buttons');
    if (header) header.style.display = 'none';

    var toolbar = document.createElement('div');
    toolbar.id = 'weather-mobile-toolbar';
    toolbar.className = 'maps-mobile-toolbar'; // reuse maps toolbar styling

    // Logo
    var logoLink = document.createElement('a');
    logoLink.href = '/';
    logoLink.className = 'maps-mobile-logo';
    var logoImg = document.createElement('img');
    logoImg.src = '/static/images/cwod_logo-favicon.png';
    logoImg.alt = 'Home';
    logoLink.appendChild(logoImg);
    toolbar.appendChild(logoLink);

    // Sidebar hamburger
    var sidebarBtn = document.createElement('button');
    sidebarBtn.className = 'maps-mobile-sidebar-btn';
    sidebarBtn.title = 'Toggle sidebar';
    sidebarBtn.innerHTML = '<i class="fa-solid fa-bars"></i>';
    sidebarBtn.addEventListener('click', function() {
      if (typeof toggleSidebar === 'function') toggleSidebar();
    });
    toolbar.appendChild(sidebarBtn);

    // Title
    var title = document.createElement('span');
    title.style.cssText = 'flex:1;text-align:center;font-family:Lora,Georgia,serif;font-size:16px;font-weight:bold;color:#4a2c2a;';
    title.textContent = '🌤️ Weather';
    toolbar.appendChild(title);

    // Profile button
    if (header) {
      var profileMenu = header.querySelector('.cwoc-profile-menu');
      if (profileMenu) toolbar.appendChild(profileMenu);
    }

    var panel = document.querySelector('.settings-panel');
    if (panel) panel.insertBefore(toolbar, panel.firstChild);
  }

  // Initialize shared sidebar (navigation-only mode for weather page)
  _initWeatherSidebarShared();

  // Initialize mobile sidebar overlay (adds Hide Sidebar button, backdrop, swipe)
  if (typeof initMobileSidebar === 'function') initMobileSidebar();

  // Load saved locations
  var locations = [];
  try {
    locations = await loadSavedLocations();
  } catch (e) {
    console.error('Failed to load saved locations:', e);
    container.innerHTML = '<div class="weather-empty">Could not load settings.</div>';
    return;
  }

  if (!locations || locations.length === 0) {
    container.innerHTML =
      '<div class="weather-empty">' +
        'No saved locations configured.<br>' +
        'Add locations in <a href="/frontend/html/settings.html">⚙️ Settings</a>.' +
      '</div>';
    return;
  }

  // Flag the default location BEFORE reordering (falls back to the first saved
  // location if none is marked). Only the default location shows weather on every day.
  _wxMarkDefaultLocation(locations);
  // Apply saved row order if available
  var savedOrder = _wxGetSavedRowOrder();
  if (savedOrder && savedOrder.length > 0) {
    locations.sort(function (a, b) {
      var aIdx = savedOrder.indexOf(a.label || '');
      var bIdx = savedOrder.indexOf(b.label || '');
      if (aIdx < 0) aIdx = 9999;
      if (bIdx < 0) bIdx = 9999;
      return aIdx - bIdx;
    });
  }

  // Load week start day from settings
  var weekStartDay = 0;
  try {
    var settings = await getCachedSettings();
    weekStartDay = parseInt(settings.week_start_day) || 0;
    _wxCustomDaysCount = Math.min(parseInt(settings.custom_days_count) || 7, 16);
  } catch (e) { /* default to Sunday */ }

  // Fetch forecasts for all locations in parallel
  var results = await Promise.all(locations.map(function (loc) {
    return _wxFetchForecast(loc);
  }));

  // Fetch all chits to find events at each location
  var chitsByLocDate = {};
  var allChits = [];
  try {
    var chitResp = await fetch('/api/chits');
    if (chitResp.ok) {
      allChits = await chitResp.json();
      _wxAllChits = allChits;
      chitsByLocDate = _wxBuildLocDateMap(allChits, locations);
    }
  } catch (e) {
    console.error('Weather page: failed to load chits for event highlighting', e);
  }

  // Render the table
  _wxRenderTable(container, locations, results, weekStartDay, chitsByLocDate);

  // Add city rows for chits at non-saved locations
  var dates = null;
  for (var ri = 0; ri < results.length; ri++) {
    if (results[ri].ok && results[ri].daily && results[ri].daily.time) {
      dates = results[ri].daily.time;
      break;
    }
  }
  if (dates && allChits.length > 0) {
    _wxAddCityRows(container, allChits, locations, dates, weekStartDay);
  }
})();

/**
 * Soft-refresh the weather page data without a full page reload.
 * Re-fetches chits and re-renders city rows that depend on chit locations.
 * This handles the case where a new event is added with a location that
 * creates a new city row on the weather page.
 */
async function _wxRefreshData() {
  var container = document.getElementById('weather-content');
  if (!container) return;

  try {
    // Re-fetch chits to pick up new events with locations
    var chitResp = await fetch('/api/chits');
    if (!chitResp.ok) return;
    var allChits = await chitResp.json();
    window._wxAllChits = allChits;

    // Load saved locations
    var locations = await loadSavedLocations();
    if (!locations || locations.length === 0) return;
    _wxMarkDefaultLocation(locations);

    // Apply saved row order
    var savedOrder = _wxGetSavedRowOrder();
    if (savedOrder && savedOrder.length > 0) {
      locations.sort(function (a, b) {
        var aIdx = savedOrder.indexOf(a.label || '');
        var bIdx = savedOrder.indexOf(b.label || '');
        if (aIdx < 0) aIdx = 9999;
        if (bIdx < 0) bIdx = 9999;
        return aIdx - bIdx;
      });
    }

    // Get week start day from settings
    var weekStartDay = 0;
    try {
      var settings = await getCachedSettings();
      weekStartDay = parseInt(settings.week_start_day) || 0;
    } catch (e) { /* default */ }

    // Get dates from existing day blocks (they have data-wx-date)
    var existingBlocks = container.querySelectorAll('.weather-day-block[data-wx-date]');
    var dateSet = {};
    existingBlocks.forEach(function(b) {
      var d = b.getAttribute('data-wx-date');
      if (d) dateSet[d] = true;
    });
    var dates = Object.keys(dateSet).sort();

    // If we have dates, refresh the city rows (chit-based locations)
    if (dates.length > 0 && allChits.length > 0) {
      // Remove existing city rows and re-add with fresh data
      container.querySelectorAll('.weather-city-row').forEach(function(r) { r.remove(); });
      _wxAddCityRows(container, allChits, locations, dates, weekStartDay);
    }
  } catch (e) {
    console.warn('[Weather] Soft refresh failed:', e);
  }
}

/**
 * Set loc._wxDefault on each saved location: true for the one marked is_default,
 * or for the first one if none is marked.
 */
function _wxMarkDefaultLocation(locations) {
  var hasDefault = locations.some(function (l) { return l.is_default === true; });
  locations.forEach(function (l, i) {
    l._wxDefault = hasDefault ? (l.is_default === true) : (i === 0);
  });
}
/**
 * Fetch 16-day forecast for a single location.
 * Uses shared weather cache first, falls back to fresh fetch.
 * Returns { ok: true, daily: {...} } or { ok: false, error: string }.
 */
async function _wxFetchForecast(loc) {
  try {
    var address = loc.address || loc.label || '';
    if (!address) return { ok: false, error: 'No address' };

    // Check shared cache first
    if (typeof getWeatherFromCache === 'function') {
      var cached = getWeatherFromCache(address);
      // Ignore short (e.g. 1-day) cache entries; this page needs the full forecast
      if (cached && cached.daily && cached.daily.time && cached.daily.time.length > 1) {
        return { ok: true, daily: cached.daily };
      }
    }

    // Cache miss — fetch fresh and cache it
    if (typeof fetchAndCacheWeather === 'function') {
      var entry = await fetchAndCacheWeather(address);
      if (entry && entry.daily) {
        return { ok: true, daily: entry.daily };
      }
      return { ok: false, error: 'Weather data unavailable' };
    }

    // Fallback if shared cache functions not available
    var geo = await _geocodeAddress(address);
    var url = 'https://api.open-meteo.com/v1/forecast' +
      '?latitude=' + geo.lat +
      '&longitude=' + geo.lon +
      '&daily=weathercode,temperature_2m_max,temperature_2m_min,precipitation_sum' +
      '&timezone=auto&forecast_days=16';

    var resp = await fetch(url);
    if (!resp.ok) return { ok: false, error: 'Weather API error (' + resp.status + ')' };

    var data = await resp.json();
    if (!data.daily || !data.daily.time) return { ok: false, error: 'Invalid weather response' };

    return { ok: true, daily: data.daily };
  } catch (e) {
    return { ok: false, error: e.message || 'Fetch failed' };
  }
}

/** Get the day-of-week (0=Sun..6=Sat) for a YYYY-MM-DD string. */
function _wxDayOfWeek(dateStr) {
  var parts = dateStr.split('-');
  var d = new Date(parseInt(parts[0]), parseInt(parts[1]) - 1, parseInt(parts[2]));
  return d.getDay();
}

/**
 * Build a map: locationKey → Set of YYYY-MM-DD date strings where chits exist.
 * Matches chit.location against each saved location's address and label (case-insensitive).
 */
function _wxBuildLocDateMap(chits, locations) {
  // Build a lookup: normalized address/label → location index
  var locLookup = {};
  for (var i = 0; i < locations.length; i++) {
    var addr = (locations[i].address || '').toLowerCase().trim();
    var label = (locations[i].label || '').toLowerCase().trim();
    if (addr) locLookup[addr] = i;
    if (label) locLookup[label] = i;
  }

  // result[locIndex] = Set of date strings
  var result = {};

  for (var c = 0; c < chits.length; c++) {
    var chit = chits[c];
    if (chit.deleted) continue;
    var chitLoc = (chit.location || '').toLowerCase().trim();
    if (!chitLoc) continue;

    var locIdx = locLookup[chitLoc];
    if (locIdx === undefined) continue;

    // Extract all dates from this chit
    var datesToAdd = [];
    var fields = ['start_datetime', 'end_datetime', 'due_datetime'];
    for (var f = 0; f < fields.length; f++) {
      var val = chit[fields[f]];
      if (val && typeof val === 'string') {
        var dateOnly = val.substring(0, 10); // YYYY-MM-DD
        if (/^\d{4}-\d{2}-\d{2}$/.test(dateOnly)) {
          datesToAdd.push(dateOnly);
        }
      }
    }

    // If start and end span multiple days, fill in the range
    if (chit.start_datetime && chit.end_datetime) {
      var startD = new Date(chit.start_datetime.substring(0, 10));
      var endD = new Date(chit.end_datetime.substring(0, 10));
      if (!isNaN(startD) && !isNaN(endD)) {
        var cur = new Date(startD);
        while (cur <= endD) {
          var ds = cur.getFullYear() + '-' +
            String(cur.getMonth() + 1).padStart(2, '0') + '-' +
            String(cur.getDate()).padStart(2, '0');
          datesToAdd.push(ds);
          cur.setDate(cur.getDate() + 1);
        }
      }
    }

    if (!result[locIdx]) result[locIdx] = {};
    for (var di = 0; di < datesToAdd.length; di++) {
      result[locIdx][datesToAdd[di]] = true;
    }
  }

  return result;
}

/**
 * Render the full weather forecast table.
 */
function _wxRenderTable(container, locations, results, weekStartDay, chitsByLocDate) {
  // Determine the date list from the first successful result
  var dates = null;
  for (var i = 0; i < results.length; i++) {
    if (results[i].ok && results[i].daily && results[i].daily.time) {
      dates = results[i].daily.time;
      break;
    }
  }

  if (!dates || dates.length === 0) {
    // All failed — show errors
    var html = '';
    for (var j = 0; j < locations.length; j++) {
      var errMsg = results[j].ok ? '' : (results[j].error || 'Unknown error');
      html += '<div class="weather-row-error">' +
        '<div class="weather-row-header"><span class="loc-label">' + _escHtml(locations[j].label || 'Location') + '</span></div>' +
        '<span class="error-msg">⚠️ ' + _escHtml(errMsg) + '</span>' +
      '</div>';
    }
    container.innerHTML = html;
    return;
  }

  // Pre-compute which date indices are week starts (skip index 0 — no separator before the first day)
  var weekStartIndices = {};
  for (var wi = 1; wi < dates.length; wi++) {
    if (_wxDayOfWeek(dates[wi]) === weekStartDay) weekStartIndices[wi] = true;
  }

  // Build date header row — use an invisible row-header for perfect alignment
  var headerHtml = '<div class="weather-date-row">' +
    '<div class="weather-row-header" style="visibility:hidden;border-color:transparent;background:#f5e6cc;padding:0 6px;"></div>';
  for (var d = 0; d < dates.length; d++) {
    var fmt = _wxFormatDate(dates[d]);
    headerHtml += '<div class="weather-date-header">' +
      '<span class="date-dow">' + fmt.dow + '</span>' +
      fmt.label +
    '</div>';
  }
  headerHtml += '</div>';

  // Build location rows
  var rowsHtml = '';
  for (var r = 0; r < locations.length; r++) {
    var loc = locations[r];
    var res = results[r];

    if (!res.ok) {
      // Error row
      rowsHtml += '<div class="weather-row-error" draggable="true" data-wx-idx="' + r + '">' +
        '<div class="weather-row-header">' +
          '<span class="drag-handle">☰</span>' +
          '<span class="loc-label">' + _escHtml(loc.label || 'Location') + '</span>' +
          '<span class="loc-address">' + _escHtml(loc.address || '') + '</span>' +
        '</div>' +
        '<span class="error-msg">⚠️ ' + _escHtml(res.error || 'Weather unavailable') + '</span>' +
      '</div>';
      continue;
    }

    var daily = res.daily;
    rowsHtml += '<div class="weather-row" draggable="true" data-wx-idx="' + r + '">';

    // Row header
    rowsHtml += '<div class="weather-row-header">' +
      '<span class="drag-handle">☰</span>' +
      '<span class="loc-label">' + _escHtml(loc.label || 'Location') + '</span>' +
      '<span class="loc-address">' + _escHtml(loc.address || '') + '</span>' +
    '</div>';

    // Day blocks — mark week-start blocks with a data attribute
    for (var dd = 0; dd < daily.time.length; dd++) {
      var isToday = _wxIsToday(daily.time[dd]);
      var hasEvent = chitsByLocDate && chitsByLocDate[r] && chitsByLocDate[r][daily.time[dd]];
      // Non-default locations only show weather on days with a chit at that location
      if (!loc._wxDefault && !hasEvent) {
        rowsHtml += '<div class="weather-day-block weather-day-empty"' +
          (weekStartIndices[dd] ? ' data-wx-week-start="1"' : '') +
          ' data-wx-date="' + daily.time[dd] + '" style="visibility:hidden;"></div>';
        continue;
      }
      var icon = _wxPageGetIcon(daily.weathercode[dd]);
      var highF = _convertTemp(daily.temperature_2m_max[dd]);
      var lowF = _convertTemp(daily.temperature_2m_min[dd]);
      var precip = daily.precipitation_sum[dd];
      var wCode = daily.weathercode[dd];
      var precipStr = _cwocFormatPrecip(precip, wCode, '—');

      var blockClasses = 'weather-day-block';
      if (isToday) blockClasses += ' today';
      if (hasEvent) blockClasses += ' has-event';
      if (_wxIsExtreme(daily.temperature_2m_max[dd], daily.temperature_2m_min[dd], wCode)) blockClasses += ' wx-extreme';
      var wsAttr = weekStartIndices[dd] ? ' data-wx-week-start="1"' : '';
      var locAddr = _escHtml(loc.address || loc.label || '');

      var lowAlt = _tempAltUnit(daily.temperature_2m_min[dd]);
      var highAlt = _tempAltUnit(daily.temperature_2m_max[dd]);
      var precipAlt = precip > 0 ? _precipAlt(precip) : '';

      var highColor = _getTempBorderColor(daily.temperature_2m_max[dd]);
      var lowColor = _getTempBorderColor(daily.temperature_2m_min[dd]);
      var borderStyle = 'cursor:pointer;border-image:linear-gradient(to top,' + lowColor + ',' + highColor + ') 1';

      rowsHtml += '<div class="' + blockClasses + '"' + wsAttr +
        ' data-wx-date="' + daily.time[dd] + '"' +
        ' data-wx-loc="' + locAddr + '"' +
        ' style="' + borderStyle + '">' +
        '<span class="wx-icon">' + icon + '</span>' +
        '<span class="wx-temps" title="' + lowAlt + ' – ' + highAlt + '">' +
          '<span class="wx-low">' + lowF + '°</span> – ' +
          '<span class="wx-high">' + highF + '°</span>' +
        '</span>' +
        '<span class="wx-precip"' + (precipAlt ? ' title="' + precipAlt + '"' : '') + '>' + precipStr + '</span>' +
      '</div>';
    }

    rowsHtml += '</div>';
  }

  container.innerHTML = '<div class="weather-table">' + headerHtml + rowsHtml + '</div>';

  // Draw full-height week separator lines
  _wxDrawWeekLines(container);

  // Wire up drag-and-drop reordering
  _wxInitDragDrop(container);

  // Wire up day block click → navigate to dashboard Day view
  _wxInitBlockClick(container);

  // Wire up city label tap → show full name on mobile
  _wxInitCityTap(container);
}

// _wxEsc — now using shared _escHtml from shared-utils.js

// ── Day block click → navigate to dashboard Day view ─────────────────────────

function _wxInitBlockClick(container) {
  container.addEventListener('click', function (e) {
    var block = e.target.closest('.weather-day-block');
    if (!block) return;
    var date = block.getAttribute('data-wx-date');
    var loc = block.getAttribute('data-wx-loc');
    if (!date) return;
    // Store nav intent in sessionStorage for the dashboard to pick up
    sessionStorage.setItem('cwoc_wx_nav', JSON.stringify({ date: date, location: loc || '' }));
    window.location.href = '/';
  });
}

// ── City label tap → show full name on mobile ────────────────────────────────

function _wxInitCityTap(container) {
  container.addEventListener('click', function(e) {
    var header = e.target.closest('.weather-row-header');
    if (!header) return;
    // Don't trigger on the invisible date-row placeholder
    if (header.closest('.weather-date-row')) return;
    // Don't trigger on drag handle
    if (e.target.closest('.drag-handle')) return;

    var label = header.querySelector('.loc-label');
    var address = header.querySelector('.loc-address');
    var fullName = (label ? label.textContent : '') + (address && address.textContent ? ' — ' + address.textContent : '');
    if (!fullName.trim()) return;

    // Show a brief toast with the full city name
    var existing = document.getElementById('wx-city-toast');
    if (existing) existing.remove();

    var toast = document.createElement('div');
    toast.id = 'wx-city-toast';
    toast.style.cssText = 'position:fixed;bottom:20px;left:50%;transform:translateX(-50%);background:#fff8e1;border:2px solid #8b5a2b;border-radius:8px;padding:10px 18px;font-family:Lora,Georgia,serif;font-size:15px;color:#2b1e0f;z-index:9999;box-shadow:0 4px 12px rgba(0,0,0,0.25);text-align:center;max-width:80vw;word-break:break-word;';
    toast.textContent = fullName;
    document.body.appendChild(toast);

    setTimeout(function() {
      if (toast.parentNode) toast.remove();
    }, 2500);
  });
}

// ── Week separator lines (absolute-positioned, full table height) ────────────

function _wxDrawWeekLines(container) {
  var table = container.querySelector('.weather-table');
  if (!table) return;

  // Find all week-start day blocks in the first data row
  var firstRow = table.querySelector('.weather-row');
  if (!firstRow) return;

  var wsBlocks = firstRow.querySelectorAll('.weather-day-block[data-wx-week-start]');
  if (!wsBlocks.length) return;

  // Use scrollHeight to span the full content height (including overflow)
  var fullHeight = table.scrollHeight;

  wsBlocks.forEach(function (block) {
    // Calculate block's left position relative to the table by walking offsetParents
    var leftPos = 0;
    var el = block;
    while (el && el !== table) {
      leftPos += el.offsetLeft;
      el = el.offsetParent;
    }
    // Center the line in the 6px gap before this block
    var lineX = leftPos - 3;
    var line = document.createElement('div');
    line.className = 'wx-week-line';
    line.style.left = lineX + 'px';
    line.style.top = '0';
    line.style.height = fullHeight + 'px';
    line.setAttribute('data-wx-line-x', lineX);
    table.appendChild(line);
  });
  _wxInitWeekLineFade(table);
}
/**
 * Hide each week separator once horizontal scrolling carries it to the sticky
 * location column, and show it again when scrolling back.
 */
function _wxUpdateWeekLineFade(table) {
  var header = table.querySelector('.weather-row .weather-row-header');
  var headerWidth = header ? header.offsetWidth : 0;
  var lines = table.querySelectorAll('.wx-week-line');
  for (var i = 0; i < lines.length; i++) {
    var lineX = parseFloat(lines[i].getAttribute('data-wx-line-x'));
    var hidden = (lineX - table.scrollLeft) <= headerWidth;
    lines[i].classList.toggle('wx-week-line-hidden', hidden);
  }
}
function _wxInitWeekLineFade(table) {
  if (!table._wxLineFadeBound) {
    table._wxLineFadeBound = true;
    table.addEventListener('scroll', function () { _wxUpdateWeekLineFade(table); }, { passive: true });
    window.addEventListener('resize', function () { _wxUpdateWeekLineFade(table); });
  }
  _wxUpdateWeekLineFade(table);
}

// ── Drag-and-drop row reordering ─────────────────────────────────────────────

var _wxDragSrcEl = null;

function _wxInitDragDrop(container) {
  var table = container.querySelector('.weather-table');
  if (!table) return;

  var rows = table.querySelectorAll('.weather-row[draggable], .weather-row-error[draggable]');
  rows.forEach(function (row) {
    row.addEventListener('dragstart', _wxOnDragStart);
    row.addEventListener('dragover', _wxOnDragOver);
    row.addEventListener('dragenter', _wxOnDragEnter);
    row.addEventListener('dragleave', _wxOnDragLeave);
    row.addEventListener('drop', _wxOnDrop);
    row.addEventListener('dragend', _wxOnDragEnd);
  });

  // ── Touch drag support (mobile) ──
  _wxInitTouchDrag(table);
}

/** Touch-based drag reordering for mobile. Long-press on row header to start. */
function _wxInitTouchDrag(table) {
  var dragRow = null;
  var longPressTimer = null;
  var startY = 0;
  var startX = 0;
  var isDragging = false;

  table.addEventListener('touchstart', function(e) {
    var header = e.target.closest('.weather-row-header');
    if (!header) return;
    // Don't trigger on the invisible date-row placeholder
    if (header.closest('.weather-date-row')) return;

    var row = header.closest('.weather-row[draggable], .weather-row-error[draggable]');
    if (!row) return;

    startY = e.touches[0].clientY;
    startX = e.touches[0].clientX;

    longPressTimer = setTimeout(function() {
      isDragging = true;
      dragRow = row;
      row.classList.add('wx-dragging');
      row.style.opacity = '0.6';
      // Haptic feedback if available
      if (navigator.vibrate) navigator.vibrate(30);
    }, 500);
  }, { passive: true });

  table.addEventListener('touchmove', function(e) {
    // Cancel long-press if finger moves too much before it fires
    if (longPressTimer && !isDragging) {
      var dx = Math.abs(e.touches[0].clientX - startX);
      var dy = Math.abs(e.touches[0].clientY - startY);
      if (dx > 15 || dy > 15) {
        clearTimeout(longPressTimer);
        longPressTimer = null;
      }
      return;
    }

    if (!isDragging || !dragRow) return;
    e.preventDefault();

    var touchY = e.touches[0].clientY;
    var rows = Array.from(table.querySelectorAll('.weather-row[draggable], .weather-row-error[draggable]'));

    // Highlight the row the touch is over
    for (var i = 0; i < rows.length; i++) {
      var rect = rows[i].getBoundingClientRect();
      if (touchY >= rect.top && touchY <= rect.bottom && rows[i] !== dragRow) {
        rows[i].classList.add('wx-drag-over');
      } else {
        rows[i].classList.remove('wx-drag-over');
      }
    }
  }, { passive: false });

  table.addEventListener('touchend', function() {
    clearTimeout(longPressTimer);
    longPressTimer = null;

    if (!isDragging || !dragRow) {
      isDragging = false;
      return;
    }

    // Find the drop target
    var rows = Array.from(table.querySelectorAll('.weather-row[draggable], .weather-row-error[draggable]'));
    var target = null;
    for (var i = 0; i < rows.length; i++) {
      if (rows[i].classList.contains('wx-drag-over')) {
        target = rows[i];
        rows[i].classList.remove('wx-drag-over');
      }
    }

    if (target && target !== dragRow) {
      var srcIdx = rows.indexOf(dragRow);
      var tgtIdx = rows.indexOf(target);
      if (srcIdx < tgtIdx) {
        table.insertBefore(dragRow, target.nextSibling);
      } else {
        table.insertBefore(dragRow, target);
      }
      _wxSaveRowOrder(table);
    }

    dragRow.classList.remove('wx-dragging');
    dragRow.style.opacity = '';
    dragRow = null;
    isDragging = false;
  }, { passive: true });

  // Cancel on touchcancel
  table.addEventListener('touchcancel', function() {
    clearTimeout(longPressTimer);
    longPressTimer = null;
    if (dragRow) {
      dragRow.classList.remove('wx-dragging');
      dragRow.style.opacity = '';
    }
    dragRow = null;
    isDragging = false;
    var overs = table.querySelectorAll('.wx-drag-over');
    for (var i = 0; i < overs.length; i++) overs[i].classList.remove('wx-drag-over');
  }, { passive: true });
}

function _wxOnDragStart(e) {
  _wxDragSrcEl = this;
  this.classList.add('wx-dragging');
  e.dataTransfer.effectAllowed = 'move';
  e.dataTransfer.setData('text/plain', this.getAttribute('data-wx-idx'));
}

function _wxOnDragOver(e) {
  e.preventDefault();
  e.dataTransfer.dropEffect = 'move';
}

function _wxOnDragEnter(e) {
  e.preventDefault();
  this.classList.add('wx-drag-over');
}

function _wxOnDragLeave() {
  this.classList.remove('wx-drag-over');
}

function _wxOnDrop(e) {
  e.stopPropagation();
  e.preventDefault();
  this.classList.remove('wx-drag-over');

  if (_wxDragSrcEl === this) return;

  // Move the DOM element
  var table = this.parentNode;
  var allRows = Array.from(table.querySelectorAll('.weather-row[draggable], .weather-row-error[draggable]'));
  var srcIdx = allRows.indexOf(_wxDragSrcEl);
  var tgtIdx = allRows.indexOf(this);

  if (srcIdx < 0 || tgtIdx < 0) return;

  if (srcIdx < tgtIdx) {
    table.insertBefore(_wxDragSrcEl, this.nextSibling);
  } else {
    table.insertBefore(_wxDragSrcEl, this);
  }

  // Persist the new order
  _wxSaveRowOrder(table);
}

function _wxOnDragEnd() {
  this.classList.remove('wx-dragging');
  // Clean up any lingering drag-over highlights
  var overs = document.querySelectorAll('.wx-drag-over');
  for (var i = 0; i < overs.length; i++) overs[i].classList.remove('wx-drag-over');
}

/** Save the current row order to localStorage by location label. */
function _wxSaveRowOrder(table) {
  var rows = table.querySelectorAll('.weather-row[draggable], .weather-row-error[draggable]');
  var order = [];
  rows.forEach(function (row) {
    var label = row.querySelector('.loc-label');
    if (label) order.push(label.textContent);
  });
  try {
    localStorage.setItem('cwoc_wx_row_order', JSON.stringify(order));
  } catch (e) { /* ignore */ }
}

/** Get saved row order from localStorage. Returns array of label strings or null. */
function _wxGetSavedRowOrder() {
  try {
    var raw = localStorage.getItem('cwoc_wx_row_order');
    if (raw) return JSON.parse(raw);
  } catch (e) { /* ignore */ }
  return null;
}


// ── City rows for chits at non-saved locations ───────────────────────────────

/**
 * Extract a city name from a full address string.
 * Tries to parse "City, ST" or "City, State" patterns.
 * Falls back to the last comma-separated segment before any zip code.
 */
function _wxExtractCity(address) {
  if (!address) return null;
  var cleaned = address.trim();

  // Try "City, ST ZIP" or "City, ST"
  var m = cleaned.match(/([A-Za-z\s.'-]+),\s*([A-Z]{2})\s*(\d{5})?/);
  if (m) return m[1].trim() + ', ' + m[2];

  // Try last two comma segments (e.g. "123 Main St, Springfield, IL 62704")
  var parts = cleaned.split(',').map(function (s) { return s.trim(); });
  if (parts.length >= 2) {
    var last = parts[parts.length - 1].replace(/\d{5}(-\d{4})?/, '').trim();
    var secondLast = parts[parts.length - 2].trim();
    if (last.length <= 3 && last.length > 0) {
      return secondLast + ', ' + last;
    }
    return secondLast;
  }

  return cleaned;
}

/**
 * Build city groups from chits that have locations NOT matching any saved location.
 * Returns: { cityName: { dates: Set<YYYY-MM-DD>, address: string } }
 */
function _wxBuildCityGroups(chits, savedLocations, forecastDates) {
  // Build a set of saved location addresses/labels for exclusion
  var savedKeys = {};
  for (var i = 0; i < savedLocations.length; i++) {
    var addr = (savedLocations[i].address || '').toLowerCase().trim();
    var label = (savedLocations[i].label || '').toLowerCase().trim();
    if (addr) savedKeys[addr] = true;
    if (label) savedKeys[label] = true;
  }

  // Build a set of forecast dates for range checking
  var dateSet = {};
  for (var d = 0; d < forecastDates.length; d++) {
    dateSet[forecastDates[d]] = true;
  }

  // Group chits by city
  var cities = {}; // cityName → { dates: { dateStr: [chitTitle, ...] }, address: string }

  for (var c = 0; c < chits.length; c++) {
    var chit = chits[c];
    if (chit.deleted) continue;
    var loc = (chit.location || '').trim();
    if (!loc) continue;

    // Skip if this location matches a saved location
    if (savedKeys[loc.toLowerCase()]) continue;

    // Extract dates from this chit
    var chitDates = [];
    var fields = ['start_datetime', 'end_datetime', 'due_datetime'];
    for (var f = 0; f < fields.length; f++) {
      var val = chit[fields[f]];
      if (val && typeof val === 'string') {
        var dateOnly = val.substring(0, 10);
        if (/^\d{4}-\d{2}-\d{2}$/.test(dateOnly) && dateSet[dateOnly]) {
          chitDates.push(dateOnly);
        }
      }
    }

    // Fill multi-day ranges
    if (chit.start_datetime && chit.end_datetime) {
      var startD = new Date(chit.start_datetime.substring(0, 10));
      var endD = new Date(chit.end_datetime.substring(0, 10));
      if (!isNaN(startD) && !isNaN(endD)) {
        var cur = new Date(startD);
        while (cur <= endD) {
          var ds = cur.getFullYear() + '-' +
            String(cur.getMonth() + 1).padStart(2, '0') + '-' +
            String(cur.getDate()).padStart(2, '0');
          if (dateSet[ds]) chitDates.push(ds);
          cur.setDate(cur.getDate() + 1);
        }
      }
    }

    if (chitDates.length === 0) continue;

    var city = _wxExtractCity(loc);
    if (!city) continue;

    // Normalize city key for case-insensitive grouping
    var cityKey = city.toLowerCase();
    var chitTitle = chit.title || '(Untitled)';

    if (!cities[cityKey]) {
      cities[cityKey] = { dates: {}, address: loc, displayName: city };
    }
    // Deduplicate dates for this chit, then add title
    var seenDates = {};
    for (var di = 0; di < chitDates.length; di++) {
      if (seenDates[chitDates[di]]) continue;
      seenDates[chitDates[di]] = true;
      if (!cities[cityKey].dates[chitDates[di]]) {
        cities[cityKey].dates[chitDates[di]] = [];
      }
      if (cities[cityKey].dates[chitDates[di]].indexOf(chitTitle) === -1) {
        cities[cityKey].dates[chitDates[di]].push(chitTitle);
      }
    }
  }

  return cities;
}

/**
 * Add city-based weather rows to the weather table for chits at non-saved locations.
 * Only shows weather blocks on days that have chits in that city.
 */
async function _wxAddCityRows(container, allChits, savedLocations, forecastDates, weekStartDay) {
  var cities = _wxBuildCityGroups(allChits, savedLocations, forecastDates);
  var cityNames = Object.keys(cities);
  if (cityNames.length === 0) return;

  // Pre-compute week start indices
  var weekStartIndices = {};
  for (var wi = 1; wi < forecastDates.length; wi++) {
    if (_wxDayOfWeek(forecastDates[wi]) === weekStartDay) weekStartIndices[wi] = true;
  }

  var table = container.querySelector('.weather-table');
  if (!table) return;

  // Show loading indicator below the table
  var loadingEl = document.createElement('div');
  loadingEl.className = 'weather-loading';
  loadingEl.id = 'wx-city-loading';
  loadingEl.innerHTML = '⏳ Loading weather for ' + cityNames.length + ' additional ' + (cityNames.length === 1 ? 'city' : 'cities') + '…';
  table.parentNode.insertBefore(loadingEl, table.nextSibling);

  // Fetch weather for each city (geocode by city name, not full address)
  for (var ci = 0; ci < cityNames.length; ci++) {
    var cityKey = cityNames[ci];
    var cityData = cities[cityKey];
    var cityName = cityData.displayName || cityKey;

    // Update loading text with progress
    loadingEl.innerHTML = '⏳ Loading weather for city ' + (ci + 1) + ' of ' + cityNames.length + ' (' + _escHtml(cityName) + ')…';

    // Fetch forecast for this city
    var forecast = null;
    try {
      var entry = await fetchAndCacheWeather(cityName);
      if (entry && entry.daily) {
        forecast = entry.daily;
      }
    } catch (e) {
      console.warn('Weather fetch failed for city "' + cityName + '":', e);
    }

    // Build the row HTML
    var rowHtml = '<div class="weather-row weather-city-row" draggable="true" data-wx-idx="city-' + ci + '">';

    // Row header — title on both container and label for reliable hover
    rowHtml += '<div class="weather-row-header weather-city-header" title="' + _escHtml(cityName) + '">' +
      '<span class="drag-handle">☰</span>' +
      '<span class="loc-label" title="' + _escHtml(cityName) + '"><span class="wx-pin-icon">📍 </span>' + _escHtml(cityName) + '</span>' +
      '<span class="loc-address" title="' + _escHtml(cityName) + '" style="font-size:11px;opacity:0.6;">from chits</span>' +
    '</div>';

    // Day blocks — only for dates that have chits in this city
    for (var dd = 0; dd < forecastDates.length; dd++) {
      var dateStr = forecastDates[dd];
      var chitTitles = cityData.dates[dateStr];
      var hasChit = chitTitles && chitTitles.length > 0;

      if (!hasChit || !forecast) {
        // Empty placeholder to maintain alignment
        var wsAttrEmpty = weekStartIndices[dd] ? ' data-wx-week-start="1"' : '';
        rowHtml += '<div class="weather-day-block weather-day-empty"' + wsAttrEmpty + ' data-wx-date="' + dateStr + '" style="visibility:hidden;"></div>';
        continue;
      }

      // Find this date in the forecast data
      var fIdx = forecast.time ? forecast.time.indexOf(dateStr) : -1;
      if (fIdx < 0) {
        var wsAttrMiss = weekStartIndices[dd] ? ' data-wx-week-start="1"' : '';
        rowHtml += '<div class="weather-day-block weather-day-empty"' + wsAttrMiss + ' data-wx-date="' + dateStr + '" style="visibility:hidden;"></div>';
        continue;
      }

      var isToday = _wxIsToday(dateStr);
      var icon = _wxPageGetIcon(forecast.weathercode[fIdx]);
      var highF = _convertTemp(forecast.temperature_2m_max[fIdx]);
      var lowF = _convertTemp(forecast.temperature_2m_min[fIdx]);
      var precip = forecast.precipitation_sum[fIdx];
      var wCode = forecast.weathercode[fIdx];
      var precipStr = _cwocFormatPrecip(precip, wCode, '—');

      var blockClasses = 'weather-day-block has-event';
      if (isToday) blockClasses += ' today';
      if (_wxIsExtreme(forecast.temperature_2m_max[fIdx], forecast.temperature_2m_min[fIdx], wCode)) blockClasses += ' wx-extreme';
      var wsAttr = weekStartIndices[dd] ? ' data-wx-week-start="1"' : '';

      // Tooltip: chit titles that triggered this day
      var tooltip = chitTitles.join('&#10;');
      var lowAltCity = _tempAltUnit(forecast.temperature_2m_min[fIdx]);
      var highAltCity = _tempAltUnit(forecast.temperature_2m_max[fIdx]);
      var precipAltCity = precip > 0 ? _precipAlt(precip) : '';

      var highColorCity = _getTempBorderColor(forecast.temperature_2m_max[fIdx]);
      var lowColorCity = _getTempBorderColor(forecast.temperature_2m_min[fIdx]);
      var borderStyleCity = 'cursor:pointer;border-image:linear-gradient(to top,' + lowColorCity + ',' + highColorCity + ') 1';

      rowHtml += '<div class="' + blockClasses + '"' + wsAttr +
        ' data-wx-date="' + dateStr + '"' +
        ' data-wx-loc="' + _escHtml(cityName) + '"' +
        ' title="' + tooltip + '"' +
        ' style="' + borderStyleCity + '">' +
        '<span class="wx-icon" title="' + tooltip + '">' + icon + '</span>' +
        '<span class="wx-temps" title="' + lowAltCity + ' – ' + highAltCity + '">' +
          '<span class="wx-low">' + lowF + '°</span> – ' +
          '<span class="wx-high">' + highF + '°</span>' +
        '</span>' +
        '<span class="wx-precip"' + (precipAltCity ? ' title="' + precipAltCity + '"' : ' title="' + tooltip + '"') + '>' + precipStr + '</span>' +
      '</div>';
    }

    rowHtml += '</div>';

    // Append to table
    table.insertAdjacentHTML('beforeend', rowHtml);
  }

  // Remove loading indicator
  var loadingDone = document.getElementById('wx-city-loading');
  if (loadingDone) loadingDone.remove();

  // Re-draw week lines to include new rows
  // Remove old lines first
  var oldLines = table.querySelectorAll('.wx-week-line');
  for (var ol = 0; ol < oldLines.length; ol++) oldLines[ol].remove();
  _wxDrawWeekLines(container);

  // Re-wire drag-drop and click handlers for new rows
  _wxInitDragDrop(container);
  _wxInitBlockClick(container);
}
