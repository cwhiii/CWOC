/**
 * editor-tags.js — Tag tree rendering, search, and selection in the editor
 *
 * Handles loading tags from settings, rendering the tag tree with favorites
 * and recents, filtering by search, creating new tags inline, and navigating
 * to the settings page for tag management.
 *
 * Internal state: window._currentTagSelection is an array of Tag_IDs (UUID strings).
 * On load: extracts IDs from [{id, name}] API response (done in editor-init.js).
 * On save: sends the Tag_ID array directly (editor-save.js reads _currentTagSelection).
 * Display: resolves Tag_IDs to names/colors via getTagById() / resolveTagId().
 *
 * Depends on: shared.js (getCachedSettings, setSaveButtonUnsaved, getPastelColor),
 *             shared-tags.js (buildTagTree, renderTagTree, trackRecentTag,
 *                             getRecentTags, createTagInline, isSystemTag,
 *                             getTagById, resolveTagId, getTagIdByName)
 * Loaded before: editor-init.js, editor.js
 */

async function _loadTags() {
  try {
    var tags = await loadAllTags();
    console.log('[editor-tags] _loadTags returned', tags ? tags.length : 0, 'tags');
    return tags;
  } catch (error) {
    console.error("[editor-tags] Error fetching tags:", error);
    return [];
  }
}

/**
 * Render tags from settings into the editor tag zone.
 * Populates the tag tree container and marks active tags.
 * @param {Array} tags - Array of {id, name, color, fontColor, favorite} from settings
 * @param {Array} selectedTags - Array of Tag_IDs (UUID strings) currently on the chit
 */
function _renderTags(tags, selectedTags = []) {
  const treeContainer = document.getElementById("tagTreeContainer");
  const activeContainer = document.getElementById("activeTagsListContainer");
  const activeCount = document.getElementById("activeTagsCount");
  const favContainer = document.getElementById("favTags");
  const recentContainer = document.getElementById("mostRecentTags");

  if (!treeContainer || !activeContainer) {
    console.warn("Tag zone containers not found");
    return;
  }

  if (!tags || tags.length === 0) {
    treeContainer.innerHTML = '<p style="font-size:0.85em;opacity:0.6;">No tags defined. Create tags in Settings.</p>';
    if (activeCount) activeCount.textContent = "0";
    if (favContainer) favContainer.innerHTML = "";
    if (recentContainer) recentContainer.innerHTML = "";
    return;
  }

  // Build nested tree and render — selectedTags is Tag_ID array, onToggle receives Tag_ID
  console.log('[editor-tags] _renderTags called with', tags.length, 'tags,', selectedTags.length, 'selected');
  var tree;
  try {
    tree = buildTagTree(tags);
  } catch (e) {
    console.error('[editor-tags] buildTagTree threw:', e);
    treeContainer.innerHTML = '<p style="color:red;">Error building tag tree. Check console.</p>';
    return;
  }
  console.log('[editor-tags] buildTagTree returned', tree.length, 'root nodes');
  try {
  renderTagTree(treeContainer, tree, selectedTags, (tagId, isNowSelected) => {
    const idx = selectedTags.indexOf(tagId);
    if (isNowSelected && idx === -1) {
      selectedTags.push(tagId);
      trackRecentTag(tagId);
      // Auto-color: if chit color is transparent and this is the first non-system tag, apply tag color
      const colorInput = document.getElementById('color');
      if (colorInput && (!colorInput.value || colorInput.value === 'transparent')) {
        const tagObj = getTagById(tagId) || tags.find(t => (t.id || t.name) === tagId);
        if (tagObj && tagObj.color && !isSystemTag(tagObj.name)) {
          _setColor(tagObj.color, tagObj.name.split('/').pop());
        }
      }
    } else if (!isNowSelected && idx !== -1) {
      selectedTags.splice(idx, 1);
    }
    _renderTags(tags, selectedTags);
    setSaveButtonUnsaved();
  });
  } catch (e) {
    console.error('[editor-tags] renderTagTree threw:', e);
    treeContainer.innerHTML = '<p style="color:red;">Error rendering tag tree: ' + e.message + '</p>';
  }

  // Favorites row — display by name/color, select by Tag_ID (or name fallback)
  if (favContainer) {
    favContainer.innerHTML = "";
    tags.filter(t => t.favorite).forEach(tag => {
      var tagKey = tag.id || tag.name;
      const chip = document.createElement("span");
      chip.style.cssText = `display:inline-block;padding:2px 8px;border-radius:4px;font-size:0.8em;cursor:pointer;margin:1px;background:${tag.color || getPastelColor(tag.name)};color:${tag.fontColor || '#2b1e0f'};${selectedTags.includes(tagKey) ? 'outline:2px solid #8b5a2b;' : ''}`;
      chip.textContent = "";
      const star = document.createElement('span');
      star.textContent = '★';
      star.style.cssText = 'color:#DAA520;text-shadow:0 0 1px #000;margin-right:2px;';
      chip.appendChild(star);
      chip.appendChild(document.createTextNode(tag.name.split('/').pop()));
      chip.title = tag.name;
      chip.addEventListener("click", () => {
        const idx = selectedTags.indexOf(tagKey);
        if (idx === -1) { selectedTags.push(tagKey); trackRecentTag(tagKey); }
        else selectedTags.splice(idx, 1);
        _renderTags(tags, selectedTags);
        setSaveButtonUnsaved();
      });
      favContainer.appendChild(chip);
    });
  }

  // Recent row — recents are stored as Tag_IDs, resolve to display
  if (recentContainer) {
    recentContainer.innerHTML = "";
    const recents = getRecentTags();
    recents.forEach(tagId => {
      const tag = getTagById(tagId) || tags.find(t => (t.id || t.name) === tagId);
      if (!tag) return;
      var tagKey = tag.id || tag.name;
      const chip = document.createElement("span");
      chip.style.cssText = `display:inline-block;padding:2px 8px;border-radius:4px;font-size:0.8em;cursor:pointer;margin:1px;background:${tag.color || getPastelColor(tag.name)};color:${tag.fontColor || '#2b1e0f'};${selectedTags.includes(tagKey) ? 'outline:2px solid #8b5a2b;' : ''}`;
      chip.textContent = tag.name.split('/').pop();
      chip.title = tag.name;
      chip.addEventListener("click", () => {
        const idx = selectedTags.indexOf(tagKey);
        if (idx === -1) { selectedTags.push(tagKey); trackRecentTag(tagKey); }
        else selectedTags.splice(idx, 1);
        _renderTags(tags, selectedTags);
        setSaveButtonUnsaved();
      });
      recentContainer.appendChild(chip);
    });
  }

  // Render active tags panel — resolve Tag_IDs to display names/colors
  activeContainer.innerHTML = "";
  selectedTags.forEach(tagId => {
    const tag = getTagById(tagId) || tags.find(t => (t.id || t.name) === tagId);
    // Fallback for unknown tags or tags created inline (name string during transition)
    var displayName = tag ? tag.name : resolveTagId(tagId);
    // Skip system tags from display
    if (isSystemTag(displayName)) return;
    var tagColor = tag ? (tag.color || getPastelColor(tag.name)) : 'rgba(139,90,43,0.15)';
    var tagFontColor = tag ? (tag.fontColor || '#2b1e0f') : '#2b1e0f';

    const chip = document.createElement("span");
    chip.style.cssText = `display:inline-flex;align-items:center;gap:4px;background:${tagColor};color:${tagFontColor};padding:2px 8px;border-radius:4px;font-size:0.9em;margin:2px;cursor:pointer;`;
    chip.textContent = displayName;
    chip.title = 'Click to edit tag';

    chip.addEventListener("click", (e) => {
      if (e.target.tagName === 'BUTTON') return;
      editTag(e, tagId);
    });

    const removeBtn = document.createElement("button");
    removeBtn.textContent = "✕";
    removeBtn.style.cssText = "background:none;border:none;cursor:pointer;font-size:0.8em;padding:0 0 0 4px;line-height:1;";
    removeBtn.title = 'Remove from chit';
    removeBtn.addEventListener("click", (e) => {
      e.stopPropagation();
      const idx = selectedTags.indexOf(tagId);
      if (idx !== -1) selectedTags.splice(idx, 1);
      _renderTags(tags, selectedTags);
      setSaveButtonUnsaved();
    });

    chip.appendChild(removeBtn);
    activeContainer.appendChild(chip);
  });

  if (activeCount) activeCount.textContent = selectedTags.filter(id => {
    var tag = getTagById(id) || tags.find(t => (t.id || t.name) === id);
    return !tag || !isSystemTag(tag.name);
  }).length;
  window._currentTagSelection = selectedTags;
}

/** Expand or collapse all tag tree nodes */
function toggleAllTags(event, expand) {
  if (event) event.stopPropagation();
  const container = document.getElementById('tagTreeContainer');
  if (!container) return;
  // Toggle all child containers
  container.querySelectorAll('[data-tag-children]').forEach(el => {
    el.style.display = expand ? '' : 'none';
  });
  // Update all toggle arrows
  container.querySelectorAll('[data-tag-toggle]').forEach(el => {
    el.textContent = expand ? '▼' : '▶';
  });
}

var _tagsAllExpanded = true;

function _toggleTagsExpandCollapse(event) {
  if (event) { event.stopPropagation(); event.preventDefault(); }
  _tagsAllExpanded = !_tagsAllExpanded;
  toggleAllTags(null, _tagsAllExpanded);
  _updateTagsExpandCollapseBtn();
}

function _updateTagsExpandCollapseBtn() {
  var btn = document.getElementById('tags-expand-collapse-btn');
  if (!btn) return;
  if (_tagsAllExpanded) {
    btn.innerHTML = '<i class="fas fa-compress-alt"></i><span class="hideWhenNarrow">Collapse</span>';
    btn.title = 'Collapse all tag groups';
  } else {
    btn.innerHTML = '<i class="fas fa-expand-alt"></i><span class="hideWhenNarrow">Expand</span>';
    btn.title = 'Expand all tag groups';
  }
}

/** Create a new tag — open the shared tag modal */
function createTag(event) {
  if (event) event.stopPropagation();
  cwocTagModal.open(null, {
    onSave: function(tagData) {
      // After creation, the tag now has an ID assigned by the backend.
      // Add the new tag's ID to the current selection.
      if (!window._currentTagSelection) window._currentTagSelection = [];
      // tagData should have an id after the modal saves via createTagInline
      var newTagId = tagData.id || null;
      if (!newTagId && tagData.name) {
        // Fallback: look up by name in the registry, or use name directly
        newTagId = getTagIdByName(tagData.name) || tagData.name;
      }
      if (newTagId && window._currentTagSelection.indexOf(newTagId) === -1) {
        window._currentTagSelection.push(newTagId);
        if (typeof trackRecentTag === 'function') trackRecentTag(newTagId);
      }
      // Refresh the tag tree
      _invalidateSettingsCache();
      _loadTags().then(function(tags) { _renderTags(tags, window._currentTagSelection); });
      setSaveButtonUnsaved();
    },
  });
}

/** Edit an existing tag — open the shared tag modal for editing (by Tag_ID) */
function editTag(event, tagId) {
  if (event) event.stopPropagation();
  // Resolve Tag_ID to name for the modal (modal opens by name)
  var tagName = resolveTagId(tagId);
  cwocTagModal.open(tagName, {
    tagId: tagId,
    onMerge: function(sourceId, targetId) {
      // Server already moved saved chits; mirror it in this chit's unsaved selection.
      var sel = window._currentTagSelection || [];
      var idx = sel.indexOf(sourceId);
      if (idx !== -1) {
        sel.splice(idx, 1);
        if (sel.indexOf(targetId) === -1) sel.push(targetId);
      }
      _invalidateSettingsCache();
      _loadTags().then(function(tags) { _renderTags(tags, window._currentTagSelection); });
      setSaveButtonUnsaved();
    },
    onSave: function(tagData, oldName) {
      // Tag was renamed — the ID stays the same, no selection update needed.
      // Just refresh the display.
      _invalidateSettingsCache();
      _loadTags().then(function(tags) { _renderTags(tags, window._currentTagSelection); });
      setSaveButtonUnsaved();
    },
    onDelete: function(deletedTagName) {
      // Remove the tag's ID from selection if present
      if (window._currentTagSelection) {
        var idx = window._currentTagSelection.indexOf(tagId);
        if (idx !== -1) window._currentTagSelection.splice(idx, 1);
      }
      _invalidateSettingsCache();
      _loadTags().then(function(tags) { _renderTags(tags, window._currentTagSelection); });
      setSaveButtonUnsaved();
    },
  });
}

/** Clear the tag search input */
function clearTagSearch(event) {
  if (event) event.stopPropagation();
  const input = document.getElementById('labels');
  if (input) { input.value = ''; _filterTagTree(''); input.focus(); }
}

/** Filter the tag tree in realtime — hides non-matching rows and their parent groups */
function _filterTagTree(query) {
  const container = document.getElementById('tagTreeContainer');
  if (!container) return;
  const q = (query || '').trim().toLowerCase();

  // Each tag row has data-tag-row="fullPath". Child containers have data-tag-children.
  const allRows = container.querySelectorAll('[data-tag-row]');
  const childContainers = container.querySelectorAll('[data-tag-children]');

  if (!q) {
    // No filter — show everything
    allRows.forEach(function(row) { row.style.display = ''; });
    childContainers.forEach(function(cc) { cc.style.display = ''; });
    return;
  }

  // Hide all rows first, then show matches
  allRows.forEach(function(row) { row.style.display = 'none'; });
  childContainers.forEach(function(cc) { cc.style.display = 'none'; });

  // Show rows whose full path matches the query
  allRows.forEach(function(row) {
    var path = (row.dataset.tagRow || '').toLowerCase();
    if (path.includes(q)) {
      row.style.display = '';
      // Also show all ancestor containers so the row is visible
      var parent = row.parentElement;
      while (parent && parent !== container) {
        if (parent.dataset && parent.dataset.tagChildren !== undefined) {
          parent.style.display = '';
        }
        // Show the parent group's header row too
        if (parent.previousElementSibling && parent.previousElementSibling.dataset && parent.previousElementSibling.dataset.tagRow !== undefined) {
          parent.previousElementSibling.style.display = '';
        }
        parent = parent.parentElement;
      }
    }
  });
}

function navigateToSettings() {
  localStorage.setItem('cwoc_settings_return', window.location.href);
  window.location.href = "/frontend/html/settings.html";
}
