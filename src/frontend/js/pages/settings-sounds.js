/**
 * settings-sounds.js — Settings → General → "🔊 Sounds" section.
 *
 * Sound library list (preview / rename / delete / upload) and the default sound,
 * volume and ramp-up for Alarms, Timers, Reminders & notifications, and Email.
 * Defaults are saved as settings.sound_settings (full object) through the page's
 * normal save (SettingsManager.gatherSettings -> _collectSoundSettings).
 *
 * Depends on: shared-sounds.js (library cache, cwocBuildSoundPicker, cwocSoundPreview,
 *   cwocSoundUpload), shared-utils.js (cwocConfirm, cwocPromptModal, cwocToast),
 *   settings.js (setSaveButtonUnsaved).
 * Templates (settings.html): tmpl-sound-library-row, tmpl-sound-default-row.
 */

var _SOUND_DEFAULT_ROWS = [
  { category: 'alarm',        title: '⏰ Alarms',                   ramp: true },
  { category: 'timer',        title: '⏱ Timers',                    ramp: true },
  { category: 'notification', title: '📢 Reminders & notifications', ramp: false },
  { category: 'email',        title: '✉ Email',                     ramp: false }
];
var _soundDefaultControls = {};   // category -> { picker, volume, ramp }
var _soundSettingsListenerAttached = false;

// ── Helpers ──────────────────────────────────────────────────────────────────

function _soundKindLabel(kind) {
  if (kind === 'builtin') return 'Built-in';
  if (kind === 'ringtone') return '📱 Phone ringtone';
  return 'Uploaded';
}

function _soundFmtSize(bytes) {
  if (!bytes) return '';
  if (bytes < 1024 * 1024) return Math.max(1, Math.round(bytes / 1024)) + ' KB';
  return (bytes / 1048576).toFixed(1) + ' MB';
}

/** Read the server's error detail from a failed fetch response. */
async function _soundResponseDetail(resp) {
  var text = await resp.text();
  try {
    var j = JSON.parse(text);
    if (j && j.detail) return { detail: String(j.detail), body: text };
  } catch (e) { /* not JSON */ }
  return { detail: 'HTTP ' + resp.status, body: text };
}

// ── Library list ─────────────────────────────────────────────────────────────

function _renderSoundLibraryList() {
  var list = document.getElementById('sound-library-list');
  var tmpl = document.getElementById('tmpl-sound-library-row');
  if (!list || !tmpl) return;
  list.innerHTML = '';
  cwocSoundsGetList().forEach(function(sound) {
    var row = tmpl.content.cloneNode(true);
    row.querySelector('.cwoc-sound-lib-name').textContent = sound.name;
    var badge = row.querySelector('.cwoc-sound-kind-badge');
    badge.textContent = _soundKindLabel(sound.kind);
    badge.classList.add('cwoc-sound-kind-' + sound.kind);
    row.querySelector('.cwoc-sound-lib-size').textContent = _soundFmtSize(sound.size_bytes);
    var previewBtn = row.querySelector('[data-act="preview"]');
    var renameBtn = row.querySelector('[data-act="rename"]');
    var deleteBtn = row.querySelector('[data-act="delete"]');
    if (sound.kind === 'ringtone') {
      previewBtn.disabled = true;
      previewBtn.title = 'Phone ringtones only play on the phone';
    } else {
      previewBtn.addEventListener('click', function() {
        cwocSoundPreview('notification', sound.id, {
          volume: 100,
          onState: function(playing) { previewBtn.textContent = playing ? '\u25A0' : '\u25B6'; }
        });
      });
    }
    if (sound.kind === 'builtin') {
      renameBtn.remove();
      deleteBtn.remove();
    } else {
      renameBtn.addEventListener('click', function() { _renameSound(sound); });
      deleteBtn.addEventListener('click', function() { _deleteSound(sound); });
    }
    list.appendChild(row);
  });
}

function _renameSound(sound) {
  cwocPromptModal('Rename sound', 'Sound name', async function(newName) {
    try {
      var resp = await fetch('/api/sounds/' + encodeURIComponent(sound.id), {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ name: newName })
      });
      if (!resp.ok) {
        var err = await _soundResponseDetail(resp);
        console.error('[Sounds] Rename failed: id=' + sound.id + ' status=' + resp.status + ' body=' + err.body);
        cwocToast('Rename failed: ' + err.detail, 'error');
        return;
      }
      await cwocSoundsLoad(true);
      cwocToast('Sound renamed', 'success');
    } catch (e) {
      console.error('[Sounds] Rename error: id=' + sound.id + ':', e.message, e.stack);
      cwocToast('Rename failed: ' + e.message, 'error');
    }
  }, { defaultValue: sound.name, confirmLabel: 'Rename' });
}

async function _deleteSound(sound) {
  var ok = await cwocConfirm('Delete the sound "' + sound.name + '"? Anything using it will play its default sound instead.', {
    title: 'Delete sound', confirmLabel: 'Delete', danger: true
  });
  if (!ok) return;
  try {
    var resp = await fetch('/api/sounds/' + encodeURIComponent(sound.id), { method: 'DELETE' });
    if (!resp.ok) {
      var err = await _soundResponseDetail(resp);
      console.error('[Sounds] Delete failed: id=' + sound.id + ' status=' + resp.status + ' body=' + err.body);
      cwocToast('Delete failed: ' + err.detail, 'error');
      return;
    }
    await cwocSoundsLoad(true);
    cwocToast('Sound deleted', 'success');
  } catch (e) {
    console.error('[Sounds] Delete error: id=' + sound.id + ':', e.message, e.stack);
    cwocToast('Delete failed: ' + e.message, 'error');
  }
}

// ── Default sounds (per category) ────────────────────────────────────────────

function _soundRampSelectValue(select, seconds) {
  seconds = parseInt(seconds, 10) || 0;
  var has = Array.prototype.some.call(select.options, function(o) { return parseInt(o.value, 10) === seconds; });
  if (!has) {
    // A value set on another platform that isn't in the list: keep it selectable
    var extra = document.createElement('option');
    extra.value = String(seconds);
    extra.textContent = seconds + ' s';
    select.appendChild(extra);
  }
  select.value = String(seconds);
}

function _buildSoundDefaultRows(soundSettings) {
  var host = document.getElementById('sound-defaults-list');
  var tmpl = document.getElementById('tmpl-sound-default-row');
  if (!host || !tmpl) return;
  host.innerHTML = '';
  _soundDefaultControls = {};
  _SOUND_DEFAULT_ROWS.forEach(function(def) {
    var cfg = soundSettings[def.category] || {};
    var row = tmpl.content.cloneNode(true);
    row.querySelector('.cwoc-sound-default-title').textContent = def.title;
    var volume = row.querySelector('.cwoc-sound-volume');
    var volumeValue = row.querySelector('.cwoc-sound-volume-value');
    var ramp = row.querySelector('.cwoc-sound-ramp');
    var volPct = (cfg.volume !== undefined) ? cfg.volume : 100;
    volume.value = volPct;
    volumeValue.textContent = volPct + '%';
    if (def.ramp) _soundRampSelectValue(ramp, cfg.ramp_seconds);
    else row.querySelector('.cwoc-sound-ramp-control').remove();

    var picker = cwocBuildSoundPicker({
      category: def.category,
      value: cfg.sound || '',
      includeDefault: false,
      ariaLabel: def.title + ' sound',
      onChange: function() { setSaveButtonUnsaved(); },
      // Preview with what is on screen right now (including unsaved changes)
      getPreviewOptions: function() {
        return { volume: parseInt(volume.value, 10), rampSeconds: def.ramp ? parseInt(ramp.value, 10) : 0 };
      }
    });
    row.querySelector('.cwoc-sound-default-picker').appendChild(picker);
    volume.addEventListener('input', function() {
      volumeValue.textContent = volume.value + '%';
      setSaveButtonUnsaved();
    });
    ramp.addEventListener('change', setSaveButtonUnsaved);
    _soundDefaultControls[def.category] = { picker: picker, volume: volume, ramp: def.ramp ? ramp : null };
    host.appendChild(row);
  });
}

/**
 * If a default points at a sound that no longer exists (deleted), show the
 * server's replacement (the server already reset the saved default).
 */
function _syncSoundDefaultsWithLibrary() {
  var saved = cwocSoundsGetSettings();
  Object.keys(_soundDefaultControls).forEach(function(category) {
    var picker = _soundDefaultControls[category].picker;
    if (!cwocSoundsFind(picker.getValue())) {
      picker.setValue((saved[category] && saved[category].sound) || ('builtin:' + (category === 'email' ? 'notification' : category)));
    }
  });
}

// ── Page hooks (called from settings.js) ─────────────────────────────────────

/** Populate the Sounds section from loaded settings. Called by SettingsManager.updateForm. */
async function _loadSoundSettings(settings) {
  try {
    var lib = await cwocSoundsLoad();
    var hint = document.getElementById('sound-upload-hint');
    if (hint) {
      hint.textContent = 'Allowed: ' + lib.allowedExtensions.join(' ') + ' \u00B7 ' + Math.floor(lib.maxBytes / 1048576) + ' MB max.';
    }
    // Prefer the settings object the page just loaded; fall back to the library's copy
    var soundSettings = (settings && settings.sound_settings && typeof settings.sound_settings === 'object')
      ? settings.sound_settings : cwocSoundsGetSettings();
    _buildSoundDefaultRows(soundSettings);
    _renderSoundLibraryList();
    if (!_soundSettingsListenerAttached) {
      _soundSettingsListenerAttached = true;
      window.addEventListener('cwoc-sounds-updated', function() {
        _renderSoundLibraryList();
        _syncSoundDefaultsWithLibrary();
      });
    }
  } catch (e) {
    console.error('[Sounds] Failed to load sound settings section:', e.message, e.stack);
  }
}

/** The full sound_settings object for the save payload (undefined if the section never loaded). */
function _collectSoundSettings() {
  var categories = Object.keys(_soundDefaultControls);
  if (categories.length === 0) return undefined;
  var result = {};
  categories.forEach(function(category) {
    var c = _soundDefaultControls[category];
    var entry = { sound: c.picker.getValue(), volume: parseInt(c.volume.value, 10) };
    if (c.ramp) entry.ramp_seconds = parseInt(c.ramp.value, 10) || 0;
    result[category] = entry;
  });
  return result;
}
