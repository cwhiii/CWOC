package com.cwoc.app.ui.screens.editor

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.cwoc.app.data.local.dao.ChitDao
import com.cwoc.app.data.local.entity.ChitEntity
import com.cwoc.app.data.mapper.ChitFormState
import com.cwoc.app.data.mapper.detectChangedFields
import com.cwoc.app.data.mapper.toEntity
import com.cwoc.app.data.mapper.toFormState
import com.cwoc.app.data.remote.CwocApiService
import com.cwoc.app.data.repository.SettingsRepository
import com.cwoc.app.data.sync.ConnectivityMonitor
import com.cwoc.app.data.sync.DirtyTracker
import com.cwoc.app.data.sync.SyncPushEngine
import com.cwoc.app.domain.tags.TagNode
import com.cwoc.app.domain.tags.TagTreeParser
import com.cwoc.app.notification.NotificationScheduler
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.util.UUID
import javax.inject.Inject

/**
 * ViewModel for the Chit Editor screen.
 *
 * Handles both creating new chits and editing existing ones.
 * Accepts a `chitId` via SavedStateHandle:
 *   - null or "new" → creation mode (generates a UUID)
 *   - any other value → edit mode (loads existing entity from Room)
 *
 * Phase 3 additions: conflict banner display and dismiss logic.
 *
 * Validates: Requirements 1.1, 1.2, 1.3, 1.4, 1.5, 2.2, 2.3, 2.4, 3.1, 3.2, 3.3, 3.4
 */
@HiltViewModel
class ChitEditorViewModel @Inject constructor(
    private val chitDao: ChitDao,
    private val contactDao: com.cwoc.app.data.local.dao.ContactDao,
    private val dirtyTracker: DirtyTracker,
    private val syncPushEngine: SyncPushEngine,
    private val connectivityMonitor: ConnectivityMonitor,
    private val apiService: CwocApiService,
    private val settingsRepository: SettingsRepository,
    private val notificationScheduler: NotificationScheduler,
    private val syncEngine: com.cwoc.app.data.sync.SyncEngine,
    val okHttpClient: okhttp3.OkHttpClient,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    companion object {
        const val NEW_CHIT_ID = "new"
    }

    private val chitId: String? = savedStateHandle.get<String>("chitId")
    private val isNew: Boolean = chitId == null || chitId == NEW_CHIT_ID

    // Task 33: Calendar pre-fill params
    private val prefillStart: String? = savedStateHandle.get<String>("start")
    private val prefillEnd: String? = savedStateHandle.get<String>("end")

    /** The original entity loaded from Room (null for new chits). */
    private var originalEntity: ChitEntity? = null

    private val _formState = MutableStateFlow(
        ChitFormState(
            id = if (isNew) UUID.randomUUID().toString() else chitId!!,
            isNew = isNew,
            // Task 33: Pre-fill start/end from calendar navigation
            startDatetime = if (isNew) prefillStart else null,
            endDatetime = if (isNew) prefillEnd else null
        )
    )
    /** Current form state exposed to the UI. */
    val formState: StateFlow<ChitFormState> = _formState.asStateFlow()

    /**
     * Snapshot of the form state at load time (for existing chits) or after a successful save.
     * Used to compute isDirty by comparing against the current formState.
     */
    private val _savedState = MutableStateFlow(
        ChitFormState(
            id = if (isNew) _formState.value.id else chitId!!,
            isNew = isNew
        )
    )

    /**
     * True when the current formState differs from the savedState snapshot.
     * Compares all editable fields (excludes `id` and `isNew` which are identity fields).
     *
     * Validates: Requirements 12.1
     */
    val isDirty: StateFlow<Boolean> = combine(_formState, _savedState) { current, saved ->
        current.title != saved.title ||
            current.note != saved.note ||
            current.startDatetime != saved.startDatetime ||
            current.endDatetime != saved.endDatetime ||
            current.dueDatetime != saved.dueDatetime ||
            current.pointInTime != saved.pointInTime ||
            current.status != saved.status ||
            current.priority != saved.priority ||
            current.severity != saved.severity ||
            current.tags != saved.tags ||
            current.checklist != saved.checklist ||
            current.people != saved.people ||
            current.location != saved.location ||
            current.color != saved.color ||
            current.alerts != saved.alerts ||
            current.recurrence != saved.recurrence ||
            current.recurrenceRule != saved.recurrenceRule ||
            current.recurrenceExceptions != saved.recurrenceExceptions ||
            current.allDay != saved.allDay ||
            current.timezone != saved.timezone ||
            current.availability != saved.availability ||
            current.perpetual != saved.perpetual ||
            current.habit != saved.habit ||
            current.habitGoal != saved.habitGoal ||
            current.habitSuccess != saved.habitSuccess ||
            current.habitResetPeriod != saved.habitResetPeriod ||
            current.habitLastActionDate != saved.habitLastActionDate ||
            current.habitHideOverall != saved.habitHideOverall ||
            current.showOnCalendar != saved.showOnCalendar ||
            current.isProjectMaster != saved.isProjectMaster ||
            current.childChits != saved.childChits ||
            current.assignedTo != saved.assignedTo ||
            current.prerequisites != saved.prerequisites ||
            current.stealth != saved.stealth ||
            current.shares != saved.shares ||
            current.autoCompleteChecklist != saved.autoCompleteChecklist ||
            current.checklistAutosave != saved.checklistAutosave ||
            current.healthData != saved.healthData ||
            current.attachments != saved.attachments ||
            current.nestThreadId != saved.nestThreadId ||
            current.emailFrom != saved.emailFrom ||
            current.emailTo != saved.emailTo ||
            current.emailCc != saved.emailCc ||
            current.emailBcc != saved.emailBcc ||
            current.emailSubject != saved.emailSubject ||
            current.emailBodyText != saved.emailBodyText ||
            current.emailBodyHtml != saved.emailBodyHtml ||
            current.emailStatus != saved.emailStatus ||
            current.emailSendAt != saved.emailSendAt ||
            current.emailRequestReadReceipt != saved.emailRequestReadReceipt
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    /** Controls visibility of the unsaved changes confirmation dialog. */
    private val _showUnsavedDialog = MutableStateFlow(false)
    val showUnsavedDialog: StateFlow<Boolean> = _showUnsavedDialog.asStateFlow()

    private val _isLoading = MutableStateFlow(!isNew)
    /** True while loading an existing chit from Room. */
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _isSaved = MutableStateFlow(false)
    /** Set to true after save or discard to trigger navigation back. */
    val isSaved: StateFlow<Boolean> = _isSaved.asStateFlow()

    // Phase 3 — Conflict banner state
    private val _showConflictBanner = MutableStateFlow(false)
    /** True when the chit has an unviewed conflict that should display a banner. */
    val showConflictBanner: StateFlow<Boolean> = _showConflictBanner.asStateFlow()

    private val _conflictFields = MutableStateFlow<List<String>>(emptyList())
    /** List of field names that had conflicts during the last server merge. */
    val conflictFields: StateFlow<List<String>> = _conflictFields.asStateFlow()

    /**
     * Represents a system user (contact with a username) for assignee dropdowns.
     * Stores both the user ID (for saving) and display name (for UI).
     */
    data class SystemUser(
        val id: String,
        val displayName: String,
        val username: String? = null
    )

    /**
     * Editor settings loaded from SettingsRepository.
     * Contains timeFormat, calendarSnap, defaultTimezone, and customColors
     * needed by the editor zone composables.
     */
    data class EditorSettings(
        val timeFormat: String = "12hour",
        val calendarSnap: Int = 15,
        val defaultTimezone: String = "America/New_York",
        val customColors: List<String> = emptyList(),
        val sharedUsers: List<SystemUser> = emptyList(),
        val savedLocations: List<String> = emptyList(),
        // L6: Default notifications to auto-populate on new chits
        val defaultNotifications: String? = null,
        // 0 = Sunday; orders the repeat day circles like the independent alarms
        val weekStartDay: Int = 0
    )

    private val _editorSettings = MutableStateFlow(EditorSettings())
    /** Settings relevant to the editor zones (time format, snap, timezone, custom colors). */
    val editorSettings: StateFlow<EditorSettings> = _editorSettings.asStateFlow()

    /** Tag tree parsed from SettingsEntity.tags JSON. Used by the TagsPickerSheet. */
    private val _tagTree = MutableStateFlow<List<TagNode>>(emptyList())
    val tagTree: StateFlow<List<TagNode>> = _tagTree.asStateFlow()

    /** Recent tags loaded from settings, displayed in the TagsPickerSheet. */
    private val _recentTags = MutableStateFlow<List<String>>(emptyList())
    val recentTags: StateFlow<List<String>> = _recentTags.asStateFlow()

    /** All active contact display names for the People zone autocomplete. */
    private val _contactNames = MutableStateFlow<List<String>>(emptyList())
    val contactNames: StateFlow<List<String>> = _contactNames.asStateFlow()

    /** Map of contact display name → color hex for chip colorization. */
    private val _contactColors = MutableStateFlow<Map<String, String>>(emptyMap())
    val contactColors: StateFlow<Map<String, String>> = _contactColors.asStateFlow()

    /** Map of contact display name → profile image URL for people chips. */
    private val _contactImages = MutableStateFlow<Map<String, String?>>(emptyMap())
    val contactImages: StateFlow<Map<String, String?>> = _contactImages.asStateFlow()

    /** People zone search query — drives full-field DAO search. */
    private val _peopleSearchQuery = MutableStateFlow("")
    val peopleSearchQuery: StateFlow<String> = _peopleSearchQuery.asStateFlow()

    /**
     * People zone search results from full-field DAO query (searches name, email, phone,
     * address, organization, notes, etc.). Emits display names of matching contacts.
     */
    @OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
    val peopleSearchResults: StateFlow<List<String>> = _peopleSearchQuery
        .debounce(200L)
        .flatMapLatest { query ->
            if (query.length < 2) {
                flowOf(emptyList())
            } else {
                contactDao.searchAll(query).map { contacts ->
                    contacts.mapNotNull { contact ->
                        contact.displayName
                            ?: listOfNotNull(contact.givenName, contact.surname)
                                .joinToString(" ").ifBlank { null }
                    }
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** Update the people search query (called from PeopleZone composable). */
    fun updatePeopleSearchQuery(query: String) {
        _peopleSearchQuery.value = query
    }

    /** Child chit summaries for the Projects zone Kanban view. */
    data class ChildChitSummary(val id: String, val title: String, val status: String?)
    private val _childChitSummaries = MutableStateFlow<List<ChildChitSummary>>(emptyList())
    val childChitSummaries: StateFlow<List<ChildChitSummary>> = _childChitSummaries.asStateFlow()

    /** Chit link suggestions for the Notes zone [[title]] autocomplete. */
    private val _chitLinkSuggestions = MutableStateFlow<List<Pair<String, String>>>(emptyList()) // (id, title)
    val chitLinkSuggestions: StateFlow<List<Pair<String, String>>> = _chitLinkSuggestions.asStateFlow()

    /** Indicator objects from Custom Objects API for the Health Indicators zone. */
    private val _indicatorObjects = MutableStateFlow<List<com.cwoc.app.data.remote.IndicatorObject>>(emptyList())
    val indicatorObjects: StateFlow<List<com.cwoc.app.data.remote.IndicatorObject>> = _indicatorObjects.asStateFlow()

    init {
        if (!isNew) {
            loadExistingChit()
        }
        loadEditorSettings()
        loadTagTree()
        loadRecentTags()
        loadContactNames()
        loadIndicatorObjects()
        loadAvailableChitsForPicker() // Eager async load for instant send-to-chit picker
    }

    /**
     * Loads an existing chit from Room and populates the form state.
     * Also loads conflict state for the conflict banner.
     * Sets savedState snapshot for dirty tracking.
     * Sets isLoading to false when complete.
     */
    private fun loadExistingChit() {
        viewModelScope.launch {
            val entity = chitDao.getById(chitId!!)
            if (entity != null) {
                originalEntity = entity
                val loadedFormState = entity.toFormState()
                _formState.value = loadedFormState
                _savedState.value = loadedFormState

                // Phase 3: Load conflict state for banner display
                _showConflictBanner.value = entity.hasUnviewedConflict
                _conflictFields.value = parseConflictFields(entity.conflictFields)
            }
            _isLoading.value = false
        }
    }

    /**
     * Called after pull-to-refresh synced the local DB. Reloads the chit from Room
     * so server-side changes (e.g. attachments added on the web) appear.
     *
     * - No unsaved edits → full reload of form + saved snapshot.
     * - Unsaved edits → edits are kept; only attachments are taken from the server
     *   when the user hasn't changed them locally (attachments are uploaded straight
     *   to the server, so the server copy is authoritative).
     *
     * @return true if the full chit was reloaded, false if local edits were kept.
     */
    suspend fun reloadAfterRefresh(): Boolean {
        if (isNew) return true
        val entity = chitDao.getById(chitId!!)
        if (entity == null) {
            android.util.Log.e("CWOC_PTR", "Editor reload: chit $chitId not found in Room after sync")
            syncEngine.reportLog("[PTR] editor reload: chit $chitId NOT FOUND in Room after sync", "error")
            return true
        }
        val fresh = entity.toFormState()
        val current = _formState.value
        val saved = _savedState.value
        syncEngine.reportLog(
            "[PTR] editor reload: chit=$chitId roomSyncVersion=${entity.syncVersion} roomModified=${entity.modifiedDatetime} " +
                "roomIsDirty=${entity.isDirty} roomDirtyFields=${entity.dirtyFields} formDirty=${isDirty.value} " +
                "roomAttachments=${entity.attachments?.take(600)} formAttachments=${current.attachments?.take(600)}"
        )
        if (!isDirty.value) {
            originalEntity = entity
            _formState.value = fresh
            _savedState.value = fresh
            _showConflictBanner.value = entity.hasUnviewedConflict
            _conflictFields.value = parseConflictFields(entity.conflictFields)
            android.util.Log.d("CWOC_PTR", "Editor reload: chit $chitId reloaded from Room")
            syncEngine.reportLog("[PTR] editor reload: chit $chitId fully reloaded from Room")
            return true
        }
        if (current.attachments == saved.attachments) {
            _formState.value = current.copy(attachments = fresh.attachments)
            _savedState.value = saved.copy(attachments = fresh.attachments)
        }
        android.util.Log.d("CWOC_PTR", "Editor reload: chit $chitId has unsaved edits — kept them, refreshed attachments only")
        syncEngine.reportLog("[PTR] editor reload: chit $chitId had unsaved edits; kept them, attachments ${if (current.attachments == saved.attachments) "refreshed" else "NOT refreshed (changed locally)"}")
        return false
    }

    /**
     * Loads editor-relevant settings from SettingsRepository.
     * Extracts timeFormat, calendarSnap, defaultTimezone, and customColors.
     */
    private fun loadEditorSettings() {
        viewModelScope.launch {
            val settings = settingsRepository.get()
            if (settings != null) {
                val customColorsList = try {
                    settings.customColors?.let { json ->
                        Gson().fromJson<List<String>>(json, object : TypeToken<List<String>>() {}.type)
                    } ?: emptyList()
                } catch (_: Exception) {
                    emptyList()
                }

                val savedLocationsList = try {
                    settings.savedLocations?.let { json ->
                        val rawList: List<Map<String, Any?>> = Gson().fromJson(json, object : TypeToken<List<Map<String, Any?>>>() {}.type)
                        rawList.mapNotNull { it["name"] as? String }
                    } ?: emptyList()
                } catch (_: Exception) {
                    emptyList()
                }

                _editorSettings.value = EditorSettings(
                    timeFormat = settings.timeFormat ?: "12hour",
                    calendarSnap = settings.calendarSnap?.toIntOrNull() ?: 15,
                    weekStartDay = settings.weekStartDay?.toIntOrNull() ?: 0,
                    defaultTimezone = settings.defaultTimezone ?: "America/New_York",
                    customColors = customColorsList,
                    savedLocations = savedLocationsList,
                    // Load system users from contacts table (users with username)
                    sharedUsers = try {
                        contactDao.getSystemUsers().map { contact ->
                            SystemUser(
                                id = contact.id,
                                displayName = contact.displayName ?: contact.username ?: "(Unknown)",
                                username = contact.username
                            )
                        }
                    } catch (e: Exception) { emptyList() },
                    // L6: Default notifications from settings
                    defaultNotifications = settings.defaultNotifications
                )
            }
        }
    }

    /**
     * Loads the tag tree from SettingsRepository and parses it via TagTreeParser.
     */
    private fun loadTagTree() {
        viewModelScope.launch {
            val settings = settingsRepository.get()
            if (settings != null) {
                _tagTree.value = TagTreeParser.parseTagTree(settings.tags)
            }
        }
    }

    /**
     * Loads recent tags from SettingsRepository.
     * The recentTags field is a JSON array of tag path strings.
     */
    private fun loadRecentTags() {
        viewModelScope.launch {
            val settings = settingsRepository.get()
            if (settings != null && !settings.recentTags.isNullOrBlank()) {
                try {
                    val list: List<String> = Gson().fromJson(
                        settings.recentTags,
                        object : TypeToken<List<String>>() {}.type
                    ) ?: emptyList()
                    _recentTags.value = list.take(5)
                } catch (_: Exception) {
                    _recentTags.value = emptyList()
                }
            }
        }
    }

    /**
     * Tracks a tag as recently used. Moves it to the front of the recent list,
     * caps at 5, and persists to settings (fire-and-forget).
     */
    fun trackRecentTag(tagPath: String) {
        val current = _recentTags.value.toMutableList()
        current.remove(tagPath)
        current.add(0, tagPath)
        val updated = current.take(5)
        _recentTags.value = updated

        // Persist to settings
        viewModelScope.launch {
            val settings = settingsRepository.get() ?: return@launch
            val updatedSettings = settings.copy(recentTags = Gson().toJson(updated))
            settingsRepository.update(updatedSettings)
        }
    }

    /**
     * Loads indicator objects from the Custom Objects API for the Health Indicators zone.
     * Fetches objects assigned to the indicators_zone to get names, units, and value types.
     */
    private fun loadIndicatorObjects() {
        viewModelScope.launch {
            try {
                val response = apiService.getCustomObjectsForZone("indicators_zone")
                if (response.isSuccessful) {
                    _indicatorObjects.value = response.body() ?: emptyList()
                }
            } catch (_: Exception) {
                // Non-critical — zone will show raw UUIDs as fallback
            }
        }
    }

    /**
     * Loads all active contact display names and colors for the People zone.
     */
    private fun loadContactNames() {
        viewModelScope.launch {
            contactDao.getAllActive().collect { contacts ->
                _contactNames.value = contacts.mapNotNull { contact ->
                    contact.displayName
                        ?: listOfNotNull(contact.givenName, contact.surname).joinToString(" ").ifBlank { null }
                }
                // Build color map: display name → color hex
                val colorMap = mutableMapOf<String, String>()
                // Build image map: display name → imageUrl
                val imageMap = mutableMapOf<String, String?>()
                contacts.forEach { contact ->
                    val name = contact.displayName
                        ?: listOfNotNull(contact.givenName, contact.surname).joinToString(" ").ifBlank { null }
                    if (name != null && !contact.color.isNullOrBlank()) {
                        colorMap[name] = contact.color
                    }
                    if (name != null && !contact.imageUrl.isNullOrBlank()) {
                        imageMap[name] = contact.imageUrl
                    }
                }
                _contactColors.value = colorMap
                _contactImages.value = imageMap
            }
        }
    }

    /**
     * Loads child chit summaries (id, title, status) for the Projects zone.
     * Called when formState.childChits changes.
     */
    fun loadChildChitSummaries(childIds: List<String>?) {
        if (childIds.isNullOrEmpty()) {
            _childChitSummaries.value = emptyList()
            return
        }
        viewModelScope.launch {
            val summaries = childIds.mapNotNull { id ->
                chitDao.getById(id)?.let { entity ->
                    ChildChitSummary(
                        id = entity.id,
                        title = entity.title ?: "(untitled)",
                        status = entity.status
                    )
                }
            }
            _childChitSummaries.value = summaries
        }
    }

    /**
     * Updates a child chit's status (for the Projects zone Kanban).
     * Marks the child chit dirty and triggers sync.
     */
    fun updateChildChitStatus(childId: String, newStatus: String) {
        viewModelScope.launch {
            val entity = chitDao.getById(childId) ?: return@launch
            val updated = entity.copy(
                status = newStatus,
                isDirty = true,
                modifiedDatetime = java.time.Instant.now().toString(),
                dirtyFields = "status"
            )
            chitDao.upsert(updated)
            dirtyTracker.markDirty(childId, setOf("status"))
            if (connectivityMonitor.isOnline.value) {
                syncPushEngine.pushAll()
            }
            // Refresh summaries
            loadChildChitSummaries(_formState.value.childChits)
        }
    }

    /** All non-deleted chits (id, title) for the send-to-chit picker, excluding current chit. */
    private val _availableChitsForPicker = MutableStateFlow<List<Pair<String, String>>>(emptyList())
    val availableChitsForPicker: StateFlow<List<Pair<String, String>>> = _availableChitsForPicker.asStateFlow()

    /** Load all chits for the picker (called lazily when Notes zone needs it). */
    fun loadAvailableChitsForPicker() {
        viewModelScope.launch {
            val currentId = _formState.value.id
            val allChits = chitDao.getIdTitleSnapshot()
            _availableChitsForPicker.value = allChits
                .filter { it.id != currentId && !it.title.isNullOrBlank() }
                .sortedBy { it.title?.lowercase() }
                .map { it.id to (it.title ?: "") }
        }
    }

    /**
     * Send notes content to another chit (copy mode — appends to target's note field).
     * Fetches the target chit, appends the current note, saves it, and marks it dirty for sync.
     */
    fun sendNoteToChit(targetChitId: String, mode: String) {
        viewModelScope.launch {
            val currentNote = _formState.value.note
            if (currentNote.isBlank()) return@launch

            val targetEntity = chitDao.getById(targetChitId) ?: return@launch
            val existingNote = targetEntity.note ?: ""
            val updatedNote = if (existingNote.isBlank()) currentNote
                else "$existingNote\n\n$currentNote"

            chitDao.upsert(targetEntity.copy(note = updatedNote, modifiedDatetime = Instant.now().toString()))
            dirtyTracker.markDirty(targetChitId, setOf("note"))
            syncPushEngine.pushSingle(targetChitId)

            // If mode is "move", clear the source note
            if (mode == "move") {
                updateForm(_formState.value.copy(note = ""))
            }
        }
    }

    /**
     * Send checklist items to another chit (move mode — appends items to target's checklist).
     * Fetches the target chit, appends the items, saves it, and marks it dirty for sync.
     */
    fun sendChecklistItemsToChit(targetChitId: String, items: List<com.cwoc.app.domain.checklist.ChecklistItemV2>) {
        viewModelScope.launch {
            if (items.isEmpty()) return@launch

            val targetEntity = chitDao.getById(targetChitId) ?: return@launch

            // Parse existing checklist from target
            val existingChecklist: List<Map<String, Any?>> = try {
                val type = object : TypeToken<List<Map<String, Any?>>>() {}.type
                if (targetEntity.checklist.isNullOrBlank()) emptyList()
                else Gson().fromJson(targetEntity.checklist, type)
            } catch (e: Exception) { emptyList() }

            // Convert items to maps for JSON serialization
            val newItemMaps = items.map { item ->
                mapOf(
                    "id" to UUID.randomUUID().toString(),
                    "text" to item.text,
                    "level" to item.level,
                    "checked" to item.checked,
                    "parent" to item.parent
                )
            }

            val updatedChecklist = existingChecklist + newItemMaps
            val updatedJson = Gson().toJson(updatedChecklist)

            chitDao.upsert(targetEntity.copy(checklist = updatedJson, modifiedDatetime = Instant.now().toString()))
            dirtyTracker.markDirty(targetChitId, setOf("checklist"))
            syncPushEngine.pushSingle(targetChitId)
        }
    }

    /**
     * Searches chit titles for the [[link]] autocomplete in the Notes zone.
     * Returns up to 8 matching chits (excluding the current chit).
     */
    fun searchChitTitles(query: String) {
        if (query.isBlank()) {
            _chitLinkSuggestions.value = emptyList()
            return
        }
        viewModelScope.launch {
            val currentId = _formState.value.id
            val lowerQuery = query.lowercase()
            // Get all non-deleted chits and filter by title
            val allChits = chitDao.getIdTitleSnapshot()
            val matches = allChits
                .filter { it.id != currentId && it.title != null && it.title.lowercase().contains(lowerQuery) }
                .take(8)
                .map { it.id to (it.title ?: "") }
            _chitLinkSuggestions.value = matches
        }
    }

    /**
     * Handles inline tag creation from the TagsPickerSheet.
     * Adds the new tag to the local settings tags JSON list and marks settings dirty.
     * Also refreshes the local tagTree state.
     *
     * Note: The tag is created locally without an ID. The server will assign a UUID
     * when settings are synced. On next sync, the tag will receive its server-assigned ID.
     *
     * Validates: Requirements 4.4
     */
    fun onTagCreated(tagName: String) {
        viewModelScope.launch {
            val settings = settingsRepository.get() ?: return@launch

            // Parse existing tags JSON
            val existingTags: MutableList<Map<String, Any?>> = try {
                settings.tags?.let { json ->
                    Gson().fromJson(json, object : TypeToken<MutableList<Map<String, Any?>>>() {}.type)
                } ?: mutableListOf()
            } catch (_: Exception) {
                mutableListOf()
            }

            // Check if tag already exists (by name, case-insensitive)
            val alreadyExists = existingTags.any {
                (it["name"] as? String)?.equals(tagName, ignoreCase = true) == true
            }
            if (alreadyExists) return@launch

            // Add new tag entry — no ID assigned locally; server will assign UUID on sync
            val newTag = mapOf<String, Any?>(
                "name" to tagName,
                "color" to null,
                "fontColor" to null,
                "favorite" to false
            )
            existingTags.add(newTag)

            // Update settings with new tags JSON
            val updatedSettings = settings.copy(tags = Gson().toJson(existingTags))
            settingsRepository.update(updatedSettings)

            // Refresh the tag tree
            _tagTree.value = TagTreeParser.parseTagTree(updatedSettings.tags)
        }
    }

    /**
     * Dismisses the conflict banner for the current chit.
     *
     * Flow:
     * 1. Hide the banner immediately (optimistic UI)
     * 2. Clear the local conflict flag in Room
     * 3. Attempt to notify the server via POST /api/chit/{id}/dismiss-conflict
     * 4. If the server call fails (network error or non-2xx), that's acceptable —
     *    the server will clear the flag on the next successful sync cycle.
     *
     * Validates: Requirements 1.3, 1.4, 1.5
     */
    fun dismissConflict() {
        val id = chitId ?: return

        viewModelScope.launch {
            // Immediately hide the banner
            _showConflictBanner.value = false
            _conflictFields.value = emptyList()

            // Clear local conflict state in Room
            chitDao.clearConflictFlag(id)

            // Attempt server dismiss (best-effort, fire-and-forget)
            try {
                apiService.dismissConflict(id)
                // Success or failure doesn't affect local state — banner is already hidden
            } catch (_: Exception) {
                // Network failure is fine — server will clear on next sync
            }
        }
    }

    /**
     * Parses the JSON conflict fields string into a list of field names.
     * Returns an empty list if the input is null, blank, or invalid JSON.
     */
    private fun parseConflictFields(json: String?): List<String> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            Gson().fromJson(json, object : TypeToken<List<String>>() {}.type)
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Updates the form state. Called by the UI when any field changes.
     */
    fun updateForm(newState: ChitFormState) {
        _formState.value = newState
    }

    /**
     * Persists the current form state to Room, marks dirty, and optimistically
     * pushes to the server if online.
     *
     * Steps:
     * 1. Detect changed fields via detectChangedFields(originalEntity, currentFormState)
     * 2. Convert form to entity via toEntity(originalEntity, now, createdDatetime)
     * 3. Upsert to Room via chitDao.upsert(entity)
     * 4. Mark dirty via dirtyTracker.markDirty(chitId, changedFields)
     * 5. If online, optimistic push via syncPushEngine.pushSingle(chitId)
     * 6. Update savedState snapshot (so isDirty resets to false)
     * 7. Set isSaved = true to trigger navigation
     */
    fun save() {
        viewModelScope.launch {
            val form = _formState.value
            val now = Instant.now().toString()

            // Detect which fields changed
            val changedFields = detectChangedFields(originalEntity, form)

            // If editing an existing chit with no changes, just navigate back
            if (changedFields.isEmpty() && !isNew) {
                _isSaved.value = true
                return@launch
            }

            // Convert form state to entity for persistence
            val entity = form.toEntity(
                originalEntity = originalEntity,
                modifiedDatetime = now,
                createdDatetime = if (isNew) now else originalEntity?.createdDatetime
            )

            // Persist to Room
            chitDao.upsert(entity)

            // Schedule/reschedule local alarms for this chit
            notificationScheduler.scheduleAlarms(entity)

            // Mark dirty with changed fields
            dirtyTracker.markDirty(entity.id, changedFields)

            // Push immediately (fire-and-forget, non-blocking)
            // Always attempt — if offline, dirty state is preserved for retry
            viewModelScope.launch {
                syncPushEngine.pushSingle(entity.id)
            }

            // Update savedState so isDirty resets to false after save
            _savedState.value = form
            // Update originalEntity so subsequent saves detect changes correctly
            originalEntity = entity

            // Run post-save callbacks (e.g., commit staged attachment deletes)
            _onSaveCallbacks.forEach { callback ->
                try { callback() } catch (_: Exception) { /* best effort */ }
            }

            // Signal navigation back
            _isSaved.value = true
        }
    }

    /**
     * Saves the current form state without exiting the editor (Save & Stay).
     * Same as save() but does not set isSaved=true, so no navigation occurs.
     * Updates the autosave indicator state.
     */
    private val _lastSavedAt = MutableStateFlow<String?>(null)
    /** Timestamp of the last successful save (for autosave indicator). */
    val lastSavedAt: StateFlow<String?> = _lastSavedAt.asStateFlow()

    fun saveAndStay() {
        viewModelScope.launch {
            val form = _formState.value
            val now = Instant.now().toString()

            val changedFields = detectChangedFields(originalEntity, form)

            if (changedFields.isEmpty() && !isNew) {
                _lastSavedAt.value = now
                return@launch
            }

            val entity = form.toEntity(
                originalEntity = originalEntity,
                modifiedDatetime = now,
                createdDatetime = if (isNew) now else originalEntity?.createdDatetime
            )

            chitDao.upsert(entity)
            notificationScheduler.scheduleAlarms(entity)
            dirtyTracker.markDirty(entity.id, changedFields)

            // Push immediately (fire-and-forget, non-blocking)
            viewModelScope.launch {
                syncPushEngine.pushSingle(entity.id)
            }

            _savedState.value = form
            originalEntity = entity
            _lastSavedAt.value = now

            // Run post-save callbacks (e.g., commit staged attachment deletes)
            _onSaveCallbacks.forEach { callback ->
                try { callback() } catch (_: Exception) { /* best effort */ }
            }

            // If this was a new chit, update the form state to reflect it's no longer new
            if (isNew) {
                _formState.value = form.copy(isNew = false)
            }
        }
    }

    /**
     * Deletes the current chit (soft delete) and navigates back.
     */
    fun deleteChit() {
        viewModelScope.launch {
            val id = _formState.value.id
            if (isNew) {
                _isSaved.value = true
                return@launch
            }
            val entity = chitDao.getById(id) ?: return@launch
            val deletedEntity = entity.copy(
                deleted = true,
                modifiedDatetime = Instant.now().toString()
            )
            chitDao.upsert(deletedEntity)
            notificationScheduler.cancelAlarms(id)
            dirtyTracker.markDirty(id, setOf("deleted"))
            if (connectivityMonitor.isOnline.value) {
                viewModelScope.launch {
                    syncPushEngine.pushSingle(id)
                }
            }
            _isSaved.value = true
        }
    }

    /**
     * Duplicates the current chit with a new ID and navigates back.
     * Returns the new chit ID for potential navigation.
     */
    private val _duplicatedChitId = MutableStateFlow<String?>(null)
    val duplicatedChitId: StateFlow<String?> = _duplicatedChitId.asStateFlow()

    fun duplicateChit() {
        viewModelScope.launch {
            val form = _formState.value
            val now = Instant.now().toString()
            val newId = UUID.randomUUID().toString()

            val duplicateForm = form.copy(
                id = newId,
                isNew = true
            )

            val entity = duplicateForm.toEntity(
                originalEntity = null,
                modifiedDatetime = now,
                createdDatetime = now
            )

            chitDao.upsert(entity)
            dirtyTracker.markDirty(newId, detectChangedFields(null, duplicateForm))

            if (connectivityMonitor.isOnline.value) {
                viewModelScope.launch {
                    syncPushEngine.pushSingle(newId)
                }
            }

            _duplicatedChitId.value = newId
            _isSaved.value = true
        }
    }

    /**
     * Sends the current email draft.
     * Flow: save chit → call POST /api/email/send/{chitId} → navigate back.
     * The server handles SMTP delivery and moves the chit to Sent folder.
     */
    fun sendEmail() {
        viewModelScope.launch {
            val form = _formState.value
            val now = Instant.now().toString()

            // Step 1: Save the chit first
            val changedFields = detectChangedFields(originalEntity, form)
            val entity = form.toEntity(
                originalEntity = originalEntity,
                modifiedDatetime = now,
                createdDatetime = if (isNew) now else originalEntity?.createdDatetime
            )
            chitDao.upsert(entity)
            if (changedFields.isNotEmpty() || isNew) {
                dirtyTracker.markDirty(entity.id, changedFields)
            }

            // Step 2: Push to server so the chit is available for sending
            if (connectivityMonitor.isOnline.value) {
                syncPushEngine.pushSingle(entity.id)
            }

            // Step 3: Call the send API
            try {
                if (connectivityMonitor.isOnline.value) {
                    val response = apiService.sendEmail(entity.id)
                    if (response.isSuccessful) {
                        // Update local state to reflect sent status
                        val sentEntity = entity.copy(
                            emailStatus = "sent",
                            modifiedDatetime = Instant.now().toString()
                        )
                        chitDao.upsert(sentEntity)
                    }
                }
            } catch (_: Exception) {
                // If send fails, the chit remains as draft — user can retry
            }

            // Step 4: Navigate back
            _savedState.value = form
            originalEntity = entity
            _isSaved.value = true
        }
    }

    /**
     * Discards the email draft by clearing email status and navigating back.
     * Removes the draft status so the chit reverts to a normal chit.
     */
    fun discardEmailDraft() {
        viewModelScope.launch {
            val form = _formState.value
            val now = Instant.now().toString()

            // Clear email draft fields
            val clearedForm = form.copy(
                emailStatus = null,
                emailFrom = null,
                emailTo = null,
                emailCc = null,
                emailBcc = null,
                emailSubject = null,
                emailBodyText = null,
                emailBodyHtml = null
            )

            val entity = clearedForm.toEntity(
                originalEntity = originalEntity,
                modifiedDatetime = now,
                createdDatetime = if (isNew) now else originalEntity?.createdDatetime
            )

            chitDao.upsert(entity)
            val changedFields = detectChangedFields(originalEntity, clearedForm)
            if (changedFields.isNotEmpty()) {
                dirtyTracker.markDirty(entity.id, changedFields)
            }

            if (connectivityMonitor.isOnline.value) {
                viewModelScope.launch {
                    syncPushEngine.pushSingle(entity.id)
                }
            }

            _savedState.value = clearedForm
            originalEntity = entity
            _isSaved.value = true
        }
    }

    /**
     * Discards changes and navigates back without any DB writes.
     * Runs any registered rollback callbacks (e.g., attachment rollback).
     */
    fun discard() {
        viewModelScope.launch {
            // Run rollback callbacks (e.g., delete pending attachment uploads)
            _onDiscardCallbacks.forEach { callback ->
                try { callback() } catch (_: Exception) { /* best effort */ }
            }
            _isSaved.value = true
        }
    }

    // ─── Attachment removal with Undo (matches web _deleteAttachment) ───────────
    /**
     * An attachment removed from the list but not yet deleted on the server.
     * The editor shows an UndoToast for it; when the countdown expires the
     * server delete runs, Undo puts the entry back.
     */
    data class PendingAttachmentRemoval(
        val key: Long,
        val attachmentId: String,
        val filename: String,
        val index: Int,
        val entry: Map<String, Any?>,
        val serverDelete: suspend () -> Boolean
    )

    private val _pendingAttachmentRemoval = MutableStateFlow<PendingAttachmentRemoval?>(null)
    val pendingAttachmentRemoval: StateFlow<PendingAttachmentRemoval?> = _pendingAttachmentRemoval.asStateFlow()

    /** Outlives the ViewModel so a removal still commits if the editor closes mid-countdown. */
    private val detachedScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    private fun parseAttachmentEntries(json: String?): MutableList<Map<String, Any?>> {
        if (json.isNullOrBlank() || json == "null") return mutableListOf()
        return try {
            Gson().fromJson<MutableList<Map<String, Any?>>>(json, object : TypeToken<MutableList<Map<String, Any?>>>() {}.type)
                ?: mutableListOf()
        } catch (e: Exception) {
            android.util.Log.e("CWOC_ATTACH", "parseAttachmentEntries failed for chit=${_formState.value.id}: ${e.message} json=${json.take(300)}", e)
            mutableListOf()
        }
    }

    private fun attachmentsToJson(list: List<Map<String, Any?>>): String? =
        if (list.isEmpty()) null else Gson().toJson(list)

    /**
     * Removes an attachment from the list and starts the Undo countdown.
     * A removal already counting down is committed first (one toast at a time).
     */
    fun removeAttachmentWithUndo(attachmentId: String, filename: String, serverDelete: suspend () -> Boolean) {
        _pendingAttachmentRemoval.value?.let { commitAttachmentRemoval() }
        val current = _formState.value
        val list = parseAttachmentEntries(current.attachments)
        val index = list.indexOfFirst { it["id"] == attachmentId }
        android.util.Log.d("CWOC_ATTACH", "Remove requested: chit=${current.id} attachment=$attachmentId filename=$filename index=$index listSize=${list.size}")
        if (index < 0) {
            android.util.Log.e("CWOC_ATTACH", "Remove requested for attachment $attachmentId not in list of chit ${current.id}")
            return
        }
        val entry = list.removeAt(index)
        _formState.value = current.copy(attachments = attachmentsToJson(list))
        _pendingAttachmentRemoval.value = PendingAttachmentRemoval(
            key = System.nanoTime(),
            attachmentId = attachmentId,
            filename = filename,
            index = index,
            entry = entry,
            serverDelete = serverDelete
        )
    }

    /** Undo: put the removed attachment back at its original position. */
    fun undoAttachmentRemoval() {
        val pending = _pendingAttachmentRemoval.value ?: return
        _pendingAttachmentRemoval.value = null
        val current = _formState.value
        val list = parseAttachmentEntries(current.attachments)
        list.add(minOf(pending.index, list.size), pending.entry)
        _formState.value = current.copy(attachments = attachmentsToJson(list))
        android.util.Log.d("CWOC_ATTACH", "Remove undone: chit=${current.id} attachment=${pending.attachmentId} restoredAt=${minOf(pending.index, list.size - 1)}")
    }

    /**
     * Countdown expired (or the editor is closing): delete on the server. On success
     * the saved snapshot drops the entry too, since the server already removed it.
     */
    fun commitAttachmentRemoval() {
        val pending = _pendingAttachmentRemoval.value ?: return
        _pendingAttachmentRemoval.value = null
        val chitId = _formState.value.id
        android.util.Log.d("CWOC_ATTACH", "Committing server delete: chit=$chitId attachment=${pending.attachmentId}")
        detachedScope.launch {
            val ok = try {
                pending.serverDelete()
            } catch (e: Exception) {
                android.util.Log.e("CWOC_ATTACH", "Server delete threw: chit=$chitId attachment=${pending.attachmentId}: ${e.message}", e)
                false
            }
            if (ok) {
                val saved = _savedState.value
                val savedList = parseAttachmentEntries(saved.attachments).filter { it["id"] != pending.attachmentId }
                _savedState.value = saved.copy(attachments = attachmentsToJson(savedList))
                android.util.Log.d("CWOC_ATTACH", "Server delete OK: chit=$chitId attachment=${pending.attachmentId}")
                syncEngine.reportLog("[ATTACH] app deleted attachment ${pending.attachmentId} (${pending.filename}) on chit $chitId")
            } else {
                android.util.Log.e("CWOC_ATTACH", "Server delete FAILED: chit=$chitId attachment=${pending.attachmentId}")
                syncEngine.reportLog("[ATTACH] app delete FAILED for attachment ${pending.attachmentId} (${pending.filename}) on chit $chitId", "error")
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    _attachmentDeleteFailed.value = pending.filename
                }
            }
        }
    }

    /** Filename of the last attachment whose server delete failed (editor shows a toast, then clears it). */
    private val _attachmentDeleteFailed = MutableStateFlow<String?>(null)
    val attachmentDeleteFailed: StateFlow<String?> = _attachmentDeleteFailed.asStateFlow()
    fun clearAttachmentDeleteFailed() { _attachmentDeleteFailed.value = null }

    // ─── Attachment lifecycle hooks ─────────────────────────────────────────────
    private val _onSaveCallbacks = mutableListOf<suspend () -> Unit>()
    private val _onDiscardCallbacks = mutableListOf<suspend () -> Unit>()

    /** Register a callback to run after successful save (e.g., commit staged deletes). */
    fun registerOnSaveCallback(callback: suspend () -> Unit) {
        _onSaveCallbacks.add(callback)
    }

    /** Register a callback to run on discard (e.g., rollback pending uploads). */
    fun registerOnDiscardCallback(callback: suspend () -> Unit) {
        _onDiscardCallbacks.add(callback)
    }

    /**
     * Handles back-press from the editor.
     * If the form has unsaved changes, shows the unsaved changes dialog.
     * Otherwise, navigates back immediately.
     *
     * Validates: Requirements 12.2
     */
    fun onBackPressed() {
        if (isDirty.value) {
            _showUnsavedDialog.value = true
        } else {
            _isSaved.value = true
        }
    }

    /**
     * Saves the current form state and then exits the editor.
     * Called when the user chooses "Save" in the unsaved changes dialog.
     *
     * Validates: Requirements 12.3
     */
    fun saveAndExit() {
        _showUnsavedDialog.value = false
        save()
    }

    /**
     * Discards unsaved changes and exits the editor without saving.
     * Called when the user chooses "Discard" in the unsaved changes dialog.
     *
     * Validates: Requirements 12.4
     */
    fun discardAndExit() {
        _showUnsavedDialog.value = false
        viewModelScope.launch {
            // Run rollback callbacks (e.g., delete pending attachment uploads)
            _onDiscardCallbacks.forEach { callback ->
                try { callback() } catch (_: Exception) { /* best effort */ }
            }
            _isSaved.value = true
        }
    }

    /**
     * Dismisses the unsaved changes dialog and returns to the editor.
     * Called when the user chooses "Cancel" in the unsaved changes dialog.
     *
     * Validates: Requirements 12.5
     */
    fun cancelBack() {
        _showUnsavedDialog.value = false
    }
}
