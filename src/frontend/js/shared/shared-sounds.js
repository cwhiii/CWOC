/**
 * shared-sounds.js — Sound library, sound playback and the shared sound picker.
 *
 * Single source for every sound CWOC plays on web (alarms, timers, reminders /
 * notifications, new email). Contract: documents/specs/sound-library.md.
 *
 * Sections:
 *   1. Constants + library cache (GET /api/sounds, refreshed on sync messages)
 *   2. Resolution (item sound -> category default -> category built-in)
 *   3. Playback (cwocSoundPlay / cwocSoundStop, ramp-up, preview)
 *   4. Upload helper
 *   5. The shared picker (cwocBuildSoundPicker)
 *   6. New-email sound + sync wiring
 *
 * Depends on (looked up at call time, so load order only needs shared-utils.js
 * and shared.js to be present by DOMContentLoaded): cwocPlayAudio, cwocStopAudio,
 * cwocToast, cwocPromptModal, syncOn, getCachedSettings, cwocTabSyncIsLeader.
 * Loaded BEFORE shared-alarms.js.
 */

// ══════════════════════════════════════════════════════════════════════════════
// 1. Constants + library cache
// ══════════════════════════════════════════════════════════════════════════════
var CWOC_SOUND_CATEGORIES = ['alarm', 'timer', 'notification', 'email'];
var CWOC_SOUND_LOOPING_CATEGORIES = ['alarm', 'timer'];
var CWOC_SOUND_UPLOAD_VALUE = '__upload__';
var CWOC_SOUND_PREVIEW_MAX_MS = 30000;

var _CWOC_BUILTIN_SOUNDS = [
  { id: 'builtin:alarm', name: 'Classic Alarm', kind: 'builtin', mime: 'audio/mpeg', url: '/static/sounds/alarm.mp3' },
  { id: 'builtin:timer', name: 'Classic Timer', kind: 'builtin', mime: 'audio/mpeg', url: '/static/sounds/timer.mp3' },
  { id: 'builtin:notification', name: 'Chime', kind: 'builtin', mime: 'audio/wav', url: '/static/sounds/notification.wav' }
];
var _CWOC_CATEGORY_BUILTIN = {
  alarm: 'builtin:alarm',
  timer: 'builtin:timer',
  notification: 'builtin:notification',
  email: 'builtin:notification'
};

/** Normalized defaults — same shape the server returns in `settings`. */
function _cwocSoundDefaultSettings() {
  return {
    alarm: { sound: 'builtin:alarm', volume: 100, ramp_seconds: 0 },
    timer: { sound: 'builtin:timer', volume: 100, ramp_seconds: 0 },
    notification: { sound: 'builtin:notification', volume: 100 },
    email: { sound: 'builtin:notification', volume: 100 }
  };
}

window._cwocSoundLibrary = {
  loaded: false,
  sounds: _CWOC_BUILTIN_SOUNDS.slice(),
  settings: _cwocSoundDefaultSettings(),
  maxBytes: 3145728,
  allowedExtensions: ['.aac', '.flac', '.m4a', '.mp3', '.oga', '.ogg', '.opus', '.wav']
};
var _cwocSoundLoadPromise = null;

/**
 * Load (or reload) the library and normalized sound_settings from the server.
 * Resolves with the library object; on failure keeps the built-in fallback so
 * playback still works.
 * @param {boolean} [force] - refetch even if already loaded
 * @returns {Promise<object>}
 */
function cwocSoundsLoad(force) {
  if (_cwocSoundLoadPromise && !force) return _cwocSoundLoadPromise;
  _cwocSoundLoadPromise = fetch('/api/sounds')
    .then(function(r) {
      if (!r.ok) {
        return r.text().then(function(body) {
          throw new Error('HTTP ' + r.status + ' ' + body);
        });
      }
      return r.json();
    })
    .then(function(data) {
      var lib = window._cwocSoundLibrary;
      lib.sounds = Array.isArray(data.sounds) && data.sounds.length ? data.sounds : _CWOC_BUILTIN_SOUNDS.slice();
      lib.settings = data.settings || _cwocSoundDefaultSettings();
      if (data.max_bytes) lib.maxBytes = data.max_bytes;
      if (Array.isArray(data.allowed_extensions)) lib.allowedExtensions = data.allowed_extensions;
      lib.loaded = true;
      console.log('[Sounds] Library loaded: ' + lib.sounds.length + ' sounds');
      window.dispatchEvent(new CustomEvent('cwoc-sounds-updated'));
      return lib;
    })
    .catch(function(err) {
      console.error('[Sounds] Failed to load sound library (GET /api/sounds):', err.message, err.stack);
      _cwocSoundLoadPromise = null; // allow retry
      return window._cwocSoundLibrary;
    });
  return _cwocSoundLoadPromise;
}

/** Library list (built-ins first). Synchronous; may be the built-in fallback until loaded. */
function cwocSoundsGetList() { return window._cwocSoundLibrary.sounds; }

/** Normalized sound_settings (all four categories). */
function cwocSoundsGetSettings() { return window._cwocSoundLibrary.settings; }

/** Look up a library sound by id, or null. */
function cwocSoundsFind(soundId) {
  if (!soundId) return null;
  var list = window._cwocSoundLibrary.sounds;
  for (var i = 0; i < list.length; i++) { if (list[i].id === soundId) return list[i]; }
  return null;
}

// ══════════════════════════════════════════════════════════════════════════════
// 2. Resolution
// ══════════════════════════════════════════════════════════════════════════════

/** A sound web can play: built-in or upload with a url (ringtones never play on web). */
function _cwocSoundPlayable(soundId) {
  var s = cwocSoundsFind(soundId);
  return (s && s.kind !== 'ringtone' && s.url) ? s : null;
}

/** Settings entry for a category (normalized, with fallbacks). */
function _cwocSoundCategorySettings(category) {
  var all = window._cwocSoundLibrary.settings || {};
  return all[category] || _cwocSoundDefaultSettings()[category] || { sound: 'builtin:notification', volume: 100 };
}

/**
 * Resolve which library sound plays: item sound -> category default -> category built-in.
 * @param {string} category - alarm | timer | notification | email
 * @param {string} [soundId] - the item's sound ("", "default" or missing = use default)
 * @returns {object} library sound object (always playable)
 */
function cwocSoundResolve(category, soundId) {
  var item = (soundId && soundId !== 'default') ? _cwocSoundPlayable(soundId) : null;
  if (item) return item;
  var def = _cwocSoundPlayable(_cwocSoundCategorySettings(category).sound);
  if (def) return def;
  return cwocSoundsFind(_CWOC_CATEGORY_BUILTIN[category] || 'builtin:notification') || _CWOC_BUILTIN_SOUNDS[2];
}

/** Name of the sound the category default resolves to (for "Default (<name>)"). */
function cwocSoundDefaultName(category) {
  return cwocSoundResolve(category, '').name;
}

// ══════════════════════════════════════════════════════════════════════════════
// 3. Playback
// ══════════════════════════════════════════════════════════════════════════════
var _cwocSoundActive = {};      // category (or 'preview') -> handle
var _cwocSoundPreviewHandle = null;

/**
 * Play a sound for a category. Volume (and ramp for alarm/timer) come from the
 * category settings unless overridden in opts (used by Settings previews).
 * Alarm/timer loop until stopped; notification/email play once.
 * @param {string} category
 * @param {string} [soundId] - item sound id; empty = category default
 * @param {object} [opts] - { loop, volume (0-100), rampSeconds, preview }
 * @returns {object} handle { stop(), audio, isPlaying(), onEnd(fn) }
 */
function cwocSoundPlay(category, soundId, opts) {
  opts = opts || {};
  var slot = opts.preview ? 'preview' : category;
  if (_cwocSoundActive[slot]) _cwocSoundActive[slot].stop();

  var handle = {
    category: category, audio: null, stopped: false, loop: false,
    _rampTimer: null, _endCallbacks: [],
    stop: function() { _cwocSoundStopHandle(handle); },
    isPlaying: function() { return !handle.stopped; },
    onEnd: function(fn) { if (handle.stopped) fn(); else handle._endCallbacks.push(fn); }
  };
  _cwocSoundActive[slot] = handle;
  handle._slot = slot;

  var start = function() {
    if (handle.stopped) return;
    var sound = cwocSoundResolve(category, soundId);
    var cs = _cwocSoundCategorySettings(category);
    var looping = CWOC_SOUND_LOOPING_CATEGORIES.indexOf(category) !== -1;
    var loop = (opts.loop !== undefined) ? !!opts.loop : looping;
    var volume = (opts.volume !== undefined ? opts.volume : cs.volume);
    volume = Math.max(0, Math.min(100, parseInt(volume, 10) || 0)) / 100;
    var ramp = looping ? (opts.rampSeconds !== undefined ? opts.rampSeconds : cs.ramp_seconds) : 0;
    ramp = Math.max(0, parseInt(ramp, 10) || 0);
    handle.loop = loop;
    console.log('[Sounds] Play category=' + category + ' requested=' + (soundId || '(default)') + ' resolved=' + sound.id +
      ' volume=' + volume + ' ramp=' + ramp + ' loop=' + loop + ' preview=' + !!opts.preview);
    var audio = new Audio(sound.url);
    handle.audio = audio;
    audio.volume = ramp > 0 ? 0 : volume;
    audio.addEventListener('ended', function() { if (!loop) _cwocSoundStopHandle(handle); });
    audio.addEventListener('error', function() {
      console.error('[Sounds] Audio error for ' + sound.id + ' (' + sound.url + ') category=' + category +
        ' code=' + (audio.error ? audio.error.code : '?') + ' message=' + (audio.error ? audio.error.message : ''));
      _cwocSoundStopHandle(handle);
    });
    if (opts.preview || typeof cwocPlayAudio !== 'function') {
      // Previews are user-initiated: no vibration, plain play()
      audio.loop = loop;
      var p = audio.play();
      if (p && typeof p.catch === 'function') {
        p.catch(function(err) {
          console.error('[Sounds] Preview play() blocked for ' + sound.id + ':', err && err.message, err && err.stack);
          _cwocSoundStopHandle(handle);
        });
      }
    } else {
      cwocPlayAudio(audio, { loop: loop });
    }
    if (ramp > 0) {
      var startedAt = Date.now();
      handle._rampTimer = setInterval(function() {
        var frac = Math.min(1, (Date.now() - startedAt) / (ramp * 1000));
        try { audio.volume = volume * frac; } catch (e) { /* out of range guard */ }
        if (frac >= 1) { clearInterval(handle._rampTimer); handle._rampTimer = null; }
      }, 250);
    }
  };

  if (window._cwocSoundLibrary.loaded) start();
  else cwocSoundsLoad().then(start);
  return handle;
}

function _cwocSoundStopHandle(handle) {
  if (!handle || handle.stopped) return;
  handle.stopped = true;
  if (handle._rampTimer) { clearInterval(handle._rampTimer); handle._rampTimer = null; }
  if (handle.audio) {
    if (typeof cwocStopAudio === 'function') cwocStopAudio(handle.audio);
    else { handle.audio.pause(); }
  }
  if (_cwocSoundActive[handle._slot] === handle) delete _cwocSoundActive[handle._slot];
  var cbs = handle._endCallbacks; handle._endCallbacks = [];
  cbs.forEach(function(fn) { try { fn(); } catch (e) { console.error('[Sounds] onEnd callback failed:', e); } });
}

/** Stop whatever is playing for a category ('alarm', 'timer', ...). */
function cwocSoundStop(category) {
  var h = _cwocSoundActive[category];
  if (h) h.stop();
}

/** Stop every sound (alerts and previews). */
function cwocSoundStopAll() {
  Object.keys(_cwocSoundActive).forEach(function(k) { if (_cwocSoundActive[k]) _cwocSoundActive[k].stop(); });
}

/** After a user gesture: restart any looping alert sound the browser blocked. */
function cwocSoundRetryBlocked() {
  Object.keys(_cwocSoundActive).forEach(function(k) {
    var h = _cwocSoundActive[k];
    if (h && !h.stopped && h.loop && h.audio && h.audio.paused) {
      h.audio.play().catch(function(err) { console.error('[Sounds] Retry play() failed:', err && err.message); });
    }
  });
}

/**
 * Preview a sound. Calling again with the same key (or with no change in
 * playing state) stops it. Loops alarm/timer previews, auto-stops after 30 s.
 * @param {string} category
 * @param {string} soundId - '' = category default
 * @param {object} [opts] - { volume, rampSeconds, onState(playing) }
 * @returns {object|null} the handle, or null when this call stopped the preview
 */
function cwocSoundPreview(category, soundId, opts) {
  opts = opts || {};
  var key = category + '|' + (soundId || '');
  if (_cwocSoundPreviewHandle && !_cwocSoundPreviewHandle.stopped) {
    var sameKey = _cwocSoundPreviewHandle._previewKey === key;
    _cwocSoundPreviewHandle.stop();
    if (sameKey) return null;
  }
  var handle = cwocSoundPlay(category, soundId, {
    preview: true, volume: opts.volume, rampSeconds: opts.rampSeconds
  });
  handle._previewKey = key;
  _cwocSoundPreviewHandle = handle;
  if (opts.onState) opts.onState(true);
  var autoStop = setTimeout(function() { handle.stop(); }, CWOC_SOUND_PREVIEW_MAX_MS);
  handle.onEnd(function() {
    clearTimeout(autoStop);
    if (opts.onState) opts.onState(false);
    window.dispatchEvent(new CustomEvent('cwoc-sound-preview-ended', { detail: { key: key } }));
  });
  return handle;
}

// ══════════════════════════════════════════════════════════════════════════════
// 4. Upload helper
// ══════════════════════════════════════════════════════════════════════════════

function _cwocSoundErrorDetail(resp, bodyText) {
  try {
    var j = JSON.parse(bodyText);
    if (j && j.detail) return typeof j.detail === 'string' ? j.detail : JSON.stringify(j.detail);
  } catch (e) { /* not JSON */ }
  return 'HTTP ' + resp.status;
}

/** Strip the extension for the default sound name. */
function _cwocSoundBaseName(fileName) {
  return (fileName || 'Sound').replace(/\.[^.]+$/, '') || 'Sound';
}

/**
 * POST a file to /api/sounds. Shows toasts for errors. Calls onDone(sound) on success.
 */
async function _cwocSoundUploadFile(file, name, onDone) {
  var form = new FormData();
  form.append('file', file);
  form.append('name', name);
  try {
    var resp = await fetch('/api/sounds', { method: 'POST', body: form });
    var text = await resp.text();
    if (!resp.ok) {
      var detail = _cwocSoundErrorDetail(resp, text);
      console.error('[Sounds] Upload failed: file=' + file.name + ' size=' + file.size + ' status=' + resp.status + ' body=' + text);
      cwocToast('Sound upload failed: ' + detail, 'error');
      return;
    }
    var sound = JSON.parse(text);
    console.log('[Sounds] Uploaded ' + sound.id + ' "' + sound.name + '"');
    await cwocSoundsLoad(true);
    cwocToast('Sound "' + sound.name + '" added', 'success');
    if (onDone) onDone(sound);
  } catch (err) {
    console.error('[Sounds] Upload error: file=' + file.name + ':', err.message, err.stack);
    cwocToast('Sound upload failed: ' + err.message, 'error');
  }
}

/**
 * Pick an audio file, ask for a name, upload it to the library.
 * @param {function} [onDone] - called with the new sound object after upload + library refresh
 */
function cwocSoundUpload(onDone) {
  var lib = window._cwocSoundLibrary;
  var input = document.createElement('input');
  input.type = 'file';
  input.accept = 'audio/*,' + lib.allowedExtensions.join(',');
  input.className = 'cwoc-hidden-file-input';
  input.addEventListener('change', function() {
    var file = input.files && input.files[0];
    input.remove();
    if (!file) return;
    if (file.size > lib.maxBytes) {
      console.error('[Sounds] Upload rejected client-side: file=' + file.name + ' size=' + file.size + ' max=' + lib.maxBytes);
      cwocToast('Sound too large (' + (file.size / 1048576).toFixed(1) + ' MB). Maximum is ' + Math.floor(lib.maxBytes / 1048576) + ' MB.', 'error');
      return;
    }
    cwocPromptModal('Name this sound', 'Sound name', function(name) {
      _cwocSoundUploadFile(file, name, onDone);
    }, { defaultValue: _cwocSoundBaseName(file.name), confirmLabel: 'Upload' });
  });
  document.body.appendChild(input);
  input.click();
}

// ══════════════════════════════════════════════════════════════════════════════
// 5. The shared sound picker
// ══════════════════════════════════════════════════════════════════════════════

/** Text for a library option in the picker. */
function _cwocSoundOptionLabel(sound) {
  if (sound.kind === 'ringtone') return '\uD83D\uDCF1 ' + sound.name + ' (plays on phone)';
  return sound.name;
}

/**
 * Build the shared sound picker: a <select> plus a ▶ preview button.
 * First option "Default (<name>)" (value ""), then the library, then "Upload new…".
 * Re-renders its options whenever the library changes.
 *
 * @param {object} opts
 *   category       - 'alarm' | 'timer' | 'notification' | 'email'
 *   value          - current sound id ('' / missing = default)
 *   onChange(id)   - called with the chosen id ('' for default)
 *   includeDefault - false to omit the "Default" option (Settings defaults pickers)
 *   getPreviewOptions() - optional; returns {volume, rampSeconds} for the preview
 *   ariaLabel      - optional accessible label
 * @returns {HTMLElement} wrapper; has getValue() / setValue(id)
 */
function cwocBuildSoundPicker(opts) {
  opts = opts || {};
  var category = opts.category || 'notification';
  var includeDefault = opts.includeDefault !== false;
  var wrap = document.createElement('div');
  wrap.className = 'cwoc-sound-picker';
  var select = document.createElement('select');
  select.className = 'cwoc-sound-select';
  select.setAttribute('aria-label', opts.ariaLabel || 'Sound');
  var previewBtn = document.createElement('button');
  previewBtn.type = 'button';
  previewBtn.className = 'cwoc-sound-preview-btn';
  previewBtn.title = 'Preview sound';
  previewBtn.textContent = '\u25B6';
  wrap.appendChild(select);
  wrap.appendChild(previewBtn);

  var current = (opts.value && opts.value !== 'default') ? opts.value : '';

  function renderOptions() {
    select.innerHTML = '';
    if (includeDefault) {
      var d = document.createElement('option');
      d.value = '';
      d.textContent = 'Default (' + cwocSoundDefaultName(category) + ')';
      select.appendChild(d);
    }
    cwocSoundsGetList().forEach(function(s) {
      var o = document.createElement('option');
      o.value = s.id;
      o.textContent = _cwocSoundOptionLabel(s);
      select.appendChild(o);
    });
    var up = document.createElement('option');
    up.value = CWOC_SOUND_UPLOAD_VALUE;
    up.textContent = 'Upload new\u2026';
    select.appendChild(up);
    // Unknown (deleted) sound falls back to the first option
    var known = (current === '' && includeDefault) || !!cwocSoundsFind(current);
    select.value = known ? current : (includeDefault ? '' : _cwocSoundCategorySettings(category).sound);
  }
  renderOptions();

  function onLibraryUpdated() {
    if (!wrap.isConnected) {
      // Detached pickers are rebuilt by their owner; only drop the listener once we were attached
      if (wrap._wasConnected) window.removeEventListener('cwoc-sounds-updated', onLibraryUpdated);
      return;
    }
    wrap._wasConnected = true;
    renderOptions();
  }
  window.addEventListener('cwoc-sounds-updated', onLibraryUpdated);
  // Make sure the library is loaded (re-renders via the event above if it was not)
  if (!window._cwocSoundLibrary.loaded) cwocSoundsLoad();

  select.addEventListener('change', function() {
    if (select.value === CWOC_SOUND_UPLOAD_VALUE) {
      select.value = current;
      cwocSoundUpload(function(sound) {
        current = sound.id;
        renderOptions();
        if (opts.onChange) opts.onChange(current);
      });
      return;
    }
    current = select.value;
    if (opts.onChange) opts.onChange(current);
  });

  function setPreviewState(playing) { previewBtn.textContent = playing ? '\u25A0' : '\u25B6'; }
  previewBtn.addEventListener('click', function(e) {
    e.preventDefault();
    e.stopPropagation();
    var po = opts.getPreviewOptions ? opts.getPreviewOptions() : {};
    cwocSoundPreview(category, select.value === CWOC_SOUND_UPLOAD_VALUE ? '' : select.value, {
      volume: po && po.volume, rampSeconds: po && po.rampSeconds, onState: setPreviewState
    });
  });

  wrap.getValue = function() { return current; };
  wrap.setValue = function(id) { current = (id && id !== 'default') ? id : ''; renderOptions(); };
  return wrap;
}

// ══════════════════════════════════════════════════════════════════════════════
// 6. New-email sound + sync wiring
// ══════════════════════════════════════════════════════════════════════════════

/** Parse settings.email_accounts (array or JSON string) into an array. */
function _cwocSoundEmailAccounts(settings) {
  var accts = settings && settings.email_accounts;
  if (typeof accts === 'string') { try { accts = JSON.parse(accts); } catch (e) { accts = []; } }
  return Array.isArray(accts) ? accts : [];
}

/**
 * Play each account's new-mail sound once per sync that brought new mail.
 * @param {object} newByAccount - { "<account id>": count }
 */
async function _cwocSoundOnNewMail(newByAccount) {
  try {
    var settings = await getCachedSettings();
    var accounts = _cwocSoundEmailAccounts(settings);
    var ids = Object.keys(newByAccount || {}).filter(function(id) { return newByAccount[id] > 0; });
    // One sound per account with new mail, played one after another (the 'email' slot holds one sound at a time)
    var queue = ids.map(function(id) {
      var acct = accounts.find(function(a) { return a && a.id === id; });
      console.log('[Sounds] New mail account=' + id + ' count=' + newByAccount[id] + ' sound=' + ((acct && acct.sound) || '(default)'));
      return acct ? (acct.sound || '') : '';
    });
    var playNext = function() {
      if (queue.length === 0) return;
      cwocSoundPlay('email', queue.shift()).onEnd(playNext);
    };
    playNext();
  } catch (err) {
    console.error('[Sounds] New-mail sound failed:', err.message, err.stack);
  }
}

function _cwocSoundIsLeaderTab() {
  return (typeof cwocTabSyncIsLeader !== 'function') || cwocTabSyncIsLeader();
}

/**
 * Play the reminder/notification sound once, in the leader tab only (so several
 * open tabs don't chime together).
 * @param {string} [soundId] - the notification alert's own sound ('' = default)
 */
function cwocPlayNotificationSound(soundId) {
  if (!_cwocSoundIsLeaderTab()) return;
  cwocSoundPlay('notification', soundId || '');
}

/** Register sync handlers. Called once at DOMContentLoaded (syncOn lives in shared.js). */
function _initSoundSync() {
  cwocSoundsLoad();
  if (typeof syncOn !== 'function') {
    console.error('[Sounds] syncOn not available; sound sync disabled');
    return;
  }
  syncOn('sounds_changed', function(msg) {
    console.log('[Sounds] sounds_changed action=' + msg.action + ' id=' + msg.id);
    cwocSoundsLoad(true);
  });
  syncOn('settings_changed', function() {
    if (typeof _invalidateSettingsCache === 'function') _invalidateSettingsCache();
    cwocSoundsLoad(true);
  });
  syncOn('chits_changed', function(msg) {
    if (!msg || msg.source !== 'email_sync' || !msg.new_by_account) return;
    if (!_cwocSoundIsLeaderTab()) return;
    _cwocSoundOnNewMail(msg.new_by_account);
  });
}

if (typeof document !== 'undefined') {
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', _initSoundSync);
  else _initSoundSync();
}
