package com.cwoc.app.ui.screens.omni

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.cwoc.app.data.local.entity.ChitEntity
import com.cwoc.app.data.remote.CwocApiService
import com.cwoc.app.data.repository.ChitRepository
import com.cwoc.app.data.repository.SettingsRepository
import com.cwoc.app.domain.omni.OmniDeduplicationEngine
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import javax.inject.Inject

// ─── Models ─────────────────────────────────────────────────────────────────────

enum class OmniSectionType {
    HST, WEATHER, HST_WEATHER, HST_TEMP_STRIP,
    CHRONO_ANCHORED, REMINDERS, ON_DECK, SOON,
    EMAIL, PINNED_NOTES, PINNED_CHECKLISTS, PINNED_ALL
}

data class OmniSection(
    val type: OmniSectionType,
    val visible: Boolean,
    val order: Int,
    val hideWhenEmpty: Boolean = false
)

/**
 * Data class for an HST (Horizontal Strip Timeline) item.
 * Represents a chit event positioned on the 24-hour timeline.
 */
data class HstItem(
    val chitId: String,
    val title: String,
    val startTime: String,
    val endTime: String?,
    val positionPercent: Float, // 0-100 position on the 24h bar
    val icon: String, // emoji icon based on chit type
    val color: String? = null // chit color for background
)

/**
 * Data class for weather summary shown in the Omni Weather section.
 */
data class OmniWeatherData(
    val locationName: String,
    val currentTemp: Double?,
    val tempHigh: Double?,
    val tempLow: Double?,
    val conditions: String,
    val weatherCode: Int?,
    val hourlyForecast: List<OmniHourlyForecast>
)

/**
 * A single hour's forecast for the weather strip.
 */
data class OmniHourlyForecast(
    val hour: String, // e.g. "2 PM"
    val temp: Double?,
    val weatherCode: Int?
)

/** Everything the section sorting depends on; any change re-sorts. */
private data class OmniInputs(
    val allChits: List<ChitEntity>,
    val windowId: String,
    val sections: List<OmniSection>,
    val datedOnly: Boolean
)
/**
 * Serialization model for persisted layout config (matches server omni_layout JSON).
 */
data class OmniLayoutConfig(
    val id: String,
    val visible: Boolean,
    val position: Int,
    val hideWhenEmpty: Boolean = true
)

// ─── ViewModel ──────────────────────────────────────────────────────────────────

@HiltViewModel
class OmniViewViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val chitRepository: ChitRepository,
    private val settingsRepository: SettingsRepository,
    private val apiService: CwocApiService
) : ViewModel() {

    private val gson = Gson()

    private val _sections = MutableStateFlow(defaultSections())
    val sections: StateFlow<List<OmniSection>> = _sections.asStateFlow()

    private val _chronoAnchored = MutableStateFlow<List<ChitEntity>>(emptyList())
    val chronoAnchored: StateFlow<List<ChitEntity>> = _chronoAnchored.asStateFlow()

    private val _reminders = MutableStateFlow<List<ChitEntity>>(emptyList())
    val reminders: StateFlow<List<ChitEntity>> = _reminders.asStateFlow()

    private val _onDeck = MutableStateFlow<List<ChitEntity>>(emptyList())
    val onDeck: StateFlow<List<ChitEntity>> = _onDeck.asStateFlow()

    private val _soon = MutableStateFlow<List<ChitEntity>>(emptyList())
    val soon: StateFlow<List<ChitEntity>> = _soon.asStateFlow()

    private val _pinnedNotes = MutableStateFlow<List<ChitEntity>>(emptyList())
    val pinnedNotes: StateFlow<List<ChitEntity>> = _pinnedNotes.asStateFlow()

    private val _pinnedChecklists = MutableStateFlow<List<ChitEntity>>(emptyList())
    val pinnedChecklists: StateFlow<List<ChitEntity>> = _pinnedChecklists.asStateFlow()

    // ─── New section state flows (Wave 8) ───────────────────────────────────

    private val _hstItems = MutableStateFlow<List<HstItem>>(emptyList())
    val hstItems: StateFlow<List<HstItem>> = _hstItems.asStateFlow()

    private val _weatherData = MutableStateFlow<OmniWeatherData?>(null)
    val weatherData: StateFlow<OmniWeatherData?> = _weatherData.asStateFlow()

    // All email chits from deduplication (unfiltered). Filtered to inbox
    // and sorted newest-first in [emailChits].
    private val _rawEmailChits = MutableStateFlow<List<ChitEntity>>(emptyList())
    val emailChits: StateFlow<List<ChitEntity>> = _rawEmailChits
        .map { raw -> filterOmniEmails(raw) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    // Overdue tasks (red border) and the timeline window (1 hr / Day / Week / Month / Year)
    private val _lateIds = MutableStateFlow<Set<String>>(emptySet())
    val lateIds: StateFlow<Set<String>> = _lateIds.asStateFlow()
    // On Deck tasks whose Start hasn't arrived yet (shown greyed out)
    private val _notYetIds = MutableStateFlow<Set<String>>(emptySet())
    val notYetIds: StateFlow<Set<String>> = _notYetIds.asStateFlow()
    private val prefs = context.getSharedPreferences("omni_view_prefs", Context.MODE_PRIVATE)
    private val _timelineWindow = MutableStateFlow(
        prefs.getString("timeline_window", OmniDeduplicationEngine.WINDOW_DAY) ?: OmniDeduplicationEngine.WINDOW_DAY
    )
    val timelineWindow: StateFlow<String> = _timelineWindow.asStateFlow()
    // On Deck "Dated" toggle: hide the tasks that have no date
    private val _datedOnly = MutableStateFlow(prefs.getBoolean("ondeck_dated_only", false))
    val datedOnly: StateFlow<Boolean> = _datedOnly.asStateFlow()
    private val _pinnedAll = MutableStateFlow<List<ChitEntity>>(emptyList())
    val pinnedAll: StateFlow<List<ChitEntity>> = _pinnedAll.asStateFlow()

    private val _emailPageSize = MutableStateFlow(3)
    val emailPageSize: StateFlow<Int> = _emailPageSize.asStateFlow()

    // Zero-based page index for email pagination (web: _omniEmailPage)
    private val _emailPage = MutableStateFlow(0)
    val emailPage: StateFlow<Int> = _emailPage.asStateFlow()

    private val _hasEmailConfigured = MutableStateFlow(false)
    val hasEmailConfigured: StateFlow<Boolean> = _hasEmailConfigured.asStateFlow()

    private val _showLayoutDialog = MutableStateFlow(false)
    val showLayoutDialog: StateFlow<Boolean> = _showLayoutDialog.asStateFlow()

    // ─── HST mode and color mode ────────────────────────────────────────────

    private val _hstMode = MutableStateFlow("both") // chits, both, weather, none
    val hstMode: StateFlow<String> = _hstMode.asStateFlow()

    private val _hstClockMode = MutableStateFlow("both") // hst, system, both
    val hstClockMode: StateFlow<String> = _hstClockMode.asStateFlow()

    private val _colorMode = MutableStateFlow("colored") // colored, normalized, mono
    val colorMode: StateFlow<String> = _colorMode.asStateFlow()

    init {
        loadSectionConfig()
        observeChits()
        loadWeatherData()
    }

    // ─── Public actions ─────────────────────────────────────────────────────

    /** Sets how far ahead every section looks and remembers it. */
    fun setTimelineWindow(windowId: String) {
        _timelineWindow.value = windowId
        prefs.edit().putString("timeline_window", windowId).apply()
    }
    fun setDatedOnly(value: Boolean) {
        _datedOnly.value = value
        prefs.edit().putBoolean("ondeck_dated_only", value).apply()
    }
    fun emailNextPage() {
        _emailPage.value = _emailPage.value + 1
    }

    fun emailPreviousPage() {
        _emailPage.value = (_emailPage.value - 1).coerceAtLeast(0)
    }

    /**
     * Unread received (inbox) emails sorted by email date descending, so the Omni view always
     * shows the newest unread emails from any inbox regardless of bundle.
     */
    private fun filterOmniEmails(raw: List<ChitEntity>): List<ChitEntity> {
        return raw.filter { it.emailRead != true && (it.emailFolder.isNullOrBlank() || it.emailFolder == "inbox") }
            .sortedByDescending { emailSortInstant(it.emailDate ?: it.createdDatetime) }
    }

    private fun emailSortInstant(value: String?): Long {
        if (value.isNullOrBlank()) return 0L
        return try {
            java.time.OffsetDateTime.parse(value).toInstant().toEpochMilli()
        } catch (_: Exception) {
            try {
                LocalDateTime.parse(value.substringBefore('Z').substringBefore('+'))
                    .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            } catch (_: Exception) {
                try {
                    LocalDate.parse(value.take(10)).atStartOfDay(ZoneId.systemDefault())
                        .toInstant().toEpochMilli()
                } catch (_: Exception) {
                    0L
                }
            }
        }
    }

    fun cycleHstMode() {
        val modes = listOf("chits", "both", "weather", "none")
        val idx = modes.indexOf(_hstMode.value)
        _hstMode.value = modes[(idx + 1) % modes.size]
    }

    fun openLayoutDialog() {
        _showLayoutDialog.value = true
    }

    fun closeLayoutDialog() {
        _showLayoutDialog.value = false
    }

    /**
     * Save updated layout configuration. Persists to settings and pushes to server.
     */
    fun saveLayout(updatedSections: List<OmniSection>) {
        _sections.value = updatedSections
        _showLayoutDialog.value = false
        viewModelScope.launch {
            try {
                val settings = settingsRepository.get() ?: return@launch
                val layoutConfigs = updatedSections.map { section ->
                    OmniLayoutConfig(
                        id = sectionTypeToId(section.type),
                        visible = section.visible,
                        position = section.order,
                        hideWhenEmpty = section.hideWhenEmpty
                    )
                }
                val layoutJson = gson.toJson(layoutConfigs)
                val updatedSettings = settings.copy(omniLayout = layoutJson)
                settingsRepository.update(updatedSettings)
            } catch (_: Exception) {
                // Silently fail — layout is already applied locally
            }
        }
    }

    /**
     * Loads section configuration from settings omni_layout JSON.
     * Falls back to defaults if not configured or parse fails.
     */
    private fun loadSectionConfig() {
        viewModelScope.launch {
            try {
                val settings = settingsRepository.get()
                if (settings != null) {
                    // Check email configuration
                    _hasEmailConfigured.value = !settings.emailAccounts.isNullOrBlank() &&
                        settings.emailAccounts != "[]" && settings.emailAccounts != "null"

                    // Load email page size
                    settings.omniEmailCount?.toIntOrNull()?.let { count ->
                        _emailPageSize.value = count
                    }

                    // Load HST clock mode
                    settings.omniHstClockMode?.let { mode ->
                        if (mode.isNotBlank() && mode != "null") {
                            _hstClockMode.value = mode
                        }
                    }

                    // Load color mode
                    settings.omniNormalizeColors?.let { mode ->
                        if (mode.isNotBlank() && mode != "null") {
                            _colorMode.value = mode
                        }
                    }

                    // One time after the Omni layout redesign: drop the saved layout so the new default
                    // applies (the server clears it too; this covers a copy already stored on the phone)
                    if (!prefs.getBoolean("omni_layout_reset_2026_12", false)) {
                        prefs.edit().putBoolean("omni_layout_reset_2026_12", true).apply()
                        try {
                            settingsRepository.update(settings.copy(omniLayout = null))
                        } catch (_: Exception) {
                            // Falls back to the default below either way
                        }
                        _sections.value = defaultSections()
                        return@launch
                    }
                    // Parse omni layout
                    val layoutJson = settings.omniLayout
                    // The Settings layout editor saves zones ({fullWidth, leftColumn, rightColumn, unused})
                    if (!layoutJson.isNullOrBlank() && layoutJson.trimStart().startsWith("{")) {
                        val zoned = parseZonedLayout(layoutJson)
                        if (zoned != null) {
                            _sections.value = zoned
                            return@launch
                        }
                    }
                    if (!layoutJson.isNullOrBlank() && layoutJson != "null") {
                        val type = object : TypeToken<List<OmniLayoutConfig>>() {}.type
                        val configs: List<OmniLayoutConfig> = gson.fromJson(layoutJson, type)
                        if (configs.isNotEmpty()) {
                            _sections.value = configs.mapNotNull { config ->
                                val sectionType = idToSectionType(config.id) ?: return@mapNotNull null
                                OmniSection(
                                    type = sectionType,
                                    visible = config.visible,
                                    order = config.position,
                                    // Reminders must always hide when empty (corrects stale saved setting)
                                    hideWhenEmpty = if (sectionType == OmniSectionType.REMINDERS) true else config.hideWhenEmpty
                                )
                            }.sortedBy { it.order }
                            return@launch
                        }
                    }
                }
                _sections.value = defaultSections()
            } catch (_: Exception) {
                _sections.value = defaultSections()
            }
        }
    }

    /**
     * Reads the zone format saved by the Settings layout editor: Full Width, then Left Column,
     * then Right Column sections are shown in that order; Unused sections are hidden.
     * Returns null when the JSON is not in that format.
     */
    private fun parseZonedLayout(json: String): List<OmniSection>? {
        return try {
            val obj = org.json.JSONObject(json)
            if (!obj.has("fullWidth") && !obj.has("leftColumn") && !obj.has("rightColumn")) return null
            val hideWhenEmpty = obj.optJSONObject("hideWhenEmpty")
            val result = mutableListOf<OmniSection>()
            fun add(id: String, visible: Boolean) {
                val type = idToSectionType(id) ?: return
                if (result.any { it.type == type }) return
                result.add(
                    OmniSection(
                        type = type,
                        visible = visible,
                        order = result.size,
                        // Reminders must always hide when empty
                        hideWhenEmpty = if (type == OmniSectionType.REMINDERS) true else (hideWhenEmpty?.optBoolean(id, true) ?: true)
                    )
                )
            }
            listOf("fullWidth", "leftColumn", "rightColumn").forEach { key ->
                val arr = obj.optJSONArray(key) ?: return@forEach
                for (i in 0 until arr.length()) add(arr.getString(i), true)
            }
            obj.optJSONArray("unused")?.let { arr ->
                for (i in 0 until arr.length()) add(arr.getString(i), false)
            }
            // Sections the saved layout does not mention stay available but hidden
            OmniSectionType.values().forEach { type -> add(sectionTypeToId(type), false) }
            result
        } catch (_: Exception) {
            null
        }
    }
    /**
     * Fetches weather data from the server for the Omni Weather section.
     * Uses the first saved location's forecast.
     */
    private fun loadWeatherData() {
        viewModelScope.launch {
            try {
                val response = apiService.getWeatherForecasts()
                if (response.isSuccessful) {
                    val body = response.body()
                    val firstLocation = body?.locations?.firstOrNull()
                    if (firstLocation != null && firstLocation.daily != null) {
                        val daily = firstLocation.daily
                        val todayForecast = if (!daily.time.isNullOrEmpty()) {
                            val todayIdx = 0 // First day is today
                            OmniWeatherData(
                                locationName = firstLocation.label,
                                currentTemp = daily.temperature_2m_max?.getOrNull(todayIdx),
                                tempHigh = daily.temperature_2m_max?.getOrNull(todayIdx),
                                tempLow = daily.temperature_2m_min?.getOrNull(todayIdx),
                                conditions = weatherCodeToCondition(
                                    daily.weathercode?.getOrNull(todayIdx)
                                ),
                                weatherCode = daily.weathercode?.getOrNull(todayIdx),
                                hourlyForecast = buildHourlyForecast(daily, todayIdx)
                            )
                        } else null
                        _weatherData.value = todayForecast
                    }
                }
            } catch (_: Exception) {
                // Weather is optional — don't crash if unavailable
            }
        }
    }

    /**
     * Builds a synthetic hourly forecast from daily data.
     * Since we only have daily data from the forecasts endpoint,
     * we create a 5-hour strip using interpolated temps from today and tomorrow.
     */
    private fun buildHourlyForecast(
        daily: com.cwoc.app.ui.screens.weather.DailyDataDto,
        todayIdx: Int
    ): List<OmniHourlyForecast> {
        val now = LocalDateTime.now()
        val currentHour = now.hour
        val todayHigh = daily.temperature_2m_max?.getOrNull(todayIdx)
        val todayLow = daily.temperature_2m_min?.getOrNull(todayIdx)
        val todayCode = daily.weathercode?.getOrNull(todayIdx)

        if (todayHigh == null && todayLow == null) return emptyList()

        // Generate 5 hours starting from current hour
        return (0 until 5).map { offset ->
            val hour = (currentHour + offset) % 24
            val hourLabel = when {
                hour == 0 -> "12 AM"
                hour < 12 -> "$hour AM"
                hour == 12 -> "12 PM"
                else -> "${hour - 12} PM"
            }
            // Simple interpolation: morning hours lean toward low, afternoon toward high
            val temp = if (todayHigh != null && todayLow != null) {
                val factor = when {
                    hour < 6 -> 0.1
                    hour < 10 -> 0.3
                    hour < 14 -> 0.8
                    hour < 18 -> 1.0
                    hour < 22 -> 0.6
                    else -> 0.2
                }
                todayLow + (todayHigh - todayLow) * factor
            } else todayHigh ?: todayLow

            OmniHourlyForecast(
                hour = hourLabel,
                temp = temp,
                weatherCode = todayCode
            )
        }
    }

    /**
     * Observes all non-deleted chits and runs the deduplication engine
     * (identical logic to web's _omniDeduplicateChits) to assign each chit
     * to exactly one section.
     */
    private fun observeChits() {
        viewModelScope.launch {
            // Recomputed when chits change, the timeline window changes, or the layout changes
            // (pinned chits and Soon depend on which sections are shown)
            combine(
                chitRepository.getAllNonDeletedLight(),
                _timelineWindow,
                _sections,
                _datedOnly
            ) { allChits, windowId, sections, datedOnly -> OmniInputs(allChits, windowId, sections, datedOnly) }.collect { inputs ->
                val allChits = inputs.allChits
                val windowId = inputs.windowId
                val sections = inputs.sections
                val now = Instant.now()
                val zone = ZoneId.systemDefault()
                // Filter out archived and snoozed chits (equivalent to web's filteredChits)
                val activeChits = allChits.filter { chit ->
                    !chit.archived && !isSnoozed(chit, now)
                }
                // Get weekStartDay from settings for habit period calculation
                val weekStartDay = try {
                    settingsRepository.get()?.weekStartDay
                } catch (_: Exception) {
                    null
                }
                val visibleIds = sections.filter { it.visible }.map { sectionTypeToId(it.type) }.toSet()
                // Run the deduplication engine (same rules as the web's _omniDeduplicateChits)
                val deduped = OmniDeduplicationEngine.deduplicate(
                    filteredChits = activeChits,
                    allChits = allChits,
                    weekStartDay = weekStartDay,
                    visible = visibleIds,
                    windowId = windowId,
                    datedOnly = inputs.datedOnly
                )
                _reminders.value = deduped.reminders
                _rawEmailChits.value = deduped.email
                _chronoAnchored.value = deduped.chrono
                _onDeck.value = deduped.onDeck
                _soon.value = deduped.soon
                _pinnedNotes.value = deduped.pinnedNotes
                _pinnedChecklists.value = deduped.pinnedChecklists
                _pinnedAll.value = deduped.pinnedAll
                _lateIds.value = deduped.lateIds
                _notYetIds.value = deduped.notYetIds
                // HST items use their own filter (visual timeline, not a content section)
                _hstItems.value = filterHstItems(activeChits, now, zone)
            }
        }
    }
    /**
     * HST Items: chits with startDatetime today, positioned on the 24-hour timeline.
     * This is a visual overlay, not a content section — it doesn't participate in deduplication.
     */
    private fun filterHstItems(
        chits: List<ChitEntity>,
        now: Instant,
        zone: ZoneId
    ): List<HstItem> {
        val todayStart = LocalDate.now().atStartOfDay(zone).toInstant()
        val todayEnd = todayStart.plus(24, ChronoUnit.HOURS)

        return chits.filter { chit ->
            val startDt = chit.startDatetime ?: return@filter false
            if (chit.allDay) return@filter false
            val startInstant = parseToInstant(startDt) ?: return@filter false
            startInstant.isAfter(todayStart) && startInstant.isBefore(todayEnd)
        }.mapNotNull { chit ->
            val startInstant = parseToInstant(chit.startDatetime!!) ?: return@mapNotNull null
            val startLdt = startInstant.atZone(zone).toLocalDateTime()
            val totalMinutes = startLdt.hour * 60.0 + startLdt.minute
            val pct = (totalMinutes / 1440.0 * 100.0).toFloat().coerceIn(0f, 100f)

            val icon = getChitIcon(chit)

            HstItem(
                chitId = chit.id,
                title = chit.title ?: "Untitled",
                startTime = formatHstTime(startLdt),
                endTime = chit.endDatetime?.let { end ->
                    parseToInstant(end)?.atZone(zone)?.toLocalDateTime()?.let { formatHstTime(it) }
                },
                positionPercent = pct,
                icon = icon,
                color = chit.color
            )
        }.sortedBy { it.positionPercent }
    }

    // ─── Helpers ────────────────────────────────────────────────────────────────

    private fun isSnoozed(chit: ChitEntity, now: Instant): Boolean {
        val snoozedUntil = chit.snoozedUntil ?: return false
        val snoozeInstant = parseToInstant(snoozedUntil) ?: return false
        return now.isBefore(snoozeInstant)
    }

    private fun parseToLocalDate(dateStr: String, zone: ZoneId): LocalDate? {
        return try {
            val ldt = LocalDateTime.parse(dateStr, DateTimeFormatter.ISO_LOCAL_DATE_TIME)
            ldt.toLocalDate()
        } catch (_: Exception) {
            try {
                LocalDate.parse(dateStr, DateTimeFormatter.ISO_LOCAL_DATE)
            } catch (_: Exception) {
                try {
                    val instant = Instant.parse(dateStr)
                    instant.atZone(zone).toLocalDate()
                } catch (_: Exception) {
                    null
                }
            }
        }
    }

    private fun parseToInstant(dateStr: String): Instant? {
        return try {
            Instant.parse(dateStr)
        } catch (_: Exception) {
            try {
                val ldt = LocalDateTime.parse(dateStr, DateTimeFormatter.ISO_LOCAL_DATE_TIME)
                ldt.atZone(ZoneId.systemDefault()).toInstant()
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun formatHstTime(ldt: LocalDateTime): String {
        val hour = ldt.hour
        val minute = ldt.minute
        val amPm = if (hour < 12) "AM" else "PM"
        val displayHour = when {
            hour == 0 -> 12
            hour > 12 -> hour - 12
            else -> hour
        }
        return if (minute == 0) "$displayHour $amPm" else "$displayHour:${minute.toString().padStart(2, '0')} $amPm"
    }

    private fun getChitIcon(chit: ChitEntity): String {
        return when {
            chit.isProjectMaster -> "📁"
            !chit.checklist.isNullOrBlank() && chit.checklist != "[]" -> "☑️"
            chit.alarm == true || chit.notification == true -> "🔔"
            chit.status != null -> "📋"
            !chit.note.isNullOrBlank() -> "📝"
            !chit.emailMessageId.isNullOrBlank() -> "✉️"
            else -> "📌"
        }
    }

    /**
     * Returns the type indicator icon for a pinned chit in the Pinned All section.
     */
    fun getPinnedTypeIcon(chit: ChitEntity): String {
        return when {
            !chit.checklist.isNullOrBlank() && chit.checklist != "[]" && chit.checklist != "null" -> "☑️"
            !chit.note.isNullOrBlank() -> "📝"
            chit.status != null -> "📋"
            chit.isProjectMaster -> "📁"
            !chit.emailMessageId.isNullOrBlank() -> "✉️"
            else -> "📌"
        }
    }

    companion object {
        /**
         * Default section configuration matching the web app's default Omni View layout.
         */
        fun defaultSections(): List<OmniSection> = listOf(
            OmniSection(OmniSectionType.HST, visible = true, order = 0, hideWhenEmpty = true),
            OmniSection(OmniSectionType.WEATHER, visible = true, order = 1, hideWhenEmpty = true),
            OmniSection(OmniSectionType.HST_WEATHER, visible = false, order = 2, hideWhenEmpty = true),
            OmniSection(OmniSectionType.HST_TEMP_STRIP, visible = false, order = 3, hideWhenEmpty = true),
            OmniSection(OmniSectionType.ON_DECK, visible = true, order = 4, hideWhenEmpty = true),
            OmniSection(OmniSectionType.CHRONO_ANCHORED, visible = true, order = 5, hideWhenEmpty = true),
            OmniSection(OmniSectionType.EMAIL, visible = true, order = 6, hideWhenEmpty = true),
            OmniSection(OmniSectionType.REMINDERS, visible = true, order = 7, hideWhenEmpty = true),
            OmniSection(OmniSectionType.PINNED_ALL, visible = true, order = 8, hideWhenEmpty = true),
            OmniSection(OmniSectionType.SOON, visible = false, order = 9, hideWhenEmpty = true),
            OmniSection(OmniSectionType.PINNED_NOTES, visible = false, order = 10, hideWhenEmpty = true),
            OmniSection(OmniSectionType.PINNED_CHECKLISTS, visible = false, order = 11, hideWhenEmpty = true)
        )

        fun sectionTypeToId(type: OmniSectionType): String = when (type) {
            OmniSectionType.HST -> "hst"
            OmniSectionType.WEATHER -> "weather"
            OmniSectionType.HST_WEATHER -> "hst_weather"
            OmniSectionType.HST_TEMP_STRIP -> "hst_temp_strip"
            OmniSectionType.CHRONO_ANCHORED -> "chrono"
            OmniSectionType.REMINDERS -> "reminders"
            OmniSectionType.ON_DECK -> "ondeck"
            OmniSectionType.SOON -> "soon"
            OmniSectionType.EMAIL -> "email"
            OmniSectionType.PINNED_NOTES -> "pinned_notes"
            OmniSectionType.PINNED_CHECKLISTS -> "pinned_checklists"
            OmniSectionType.PINNED_ALL -> "pinned_all"
        }

        fun idToSectionType(id: String): OmniSectionType? = when (id) {
            "hst" -> OmniSectionType.HST
            "weather" -> OmniSectionType.WEATHER
            "hst_weather" -> OmniSectionType.HST_WEATHER
            "hst_temp_strip" -> OmniSectionType.HST_TEMP_STRIP
            "chrono" -> OmniSectionType.CHRONO_ANCHORED
            "reminders" -> OmniSectionType.REMINDERS
            "ondeck", "on_deck" -> OmniSectionType.ON_DECK
            "soon" -> OmniSectionType.SOON
            "email" -> OmniSectionType.EMAIL
            "pinned_notes" -> OmniSectionType.PINNED_NOTES
            "pinned_checklists" -> OmniSectionType.PINNED_CHECKLISTS
            "pinned_all" -> OmniSectionType.PINNED_ALL
            else -> null
        }

        /** Text shown on hover (web) or long-press (app) to explain what a section holds. */
        fun sectionDescription(type: OmniSectionType): String = when (type) {
            OmniSectionType.HST -> "A strip timeline of today: the fill shows the current time, with today's timed events and the weather at their hours."
            OmniSectionType.WEATHER -> "Today's weather summary for your default location."
            OmniSectionType.HST_WEATHER -> "The HST strip timeline and the weather summary together."
            OmniSectionType.HST_TEMP_STRIP -> "The HST strip timeline with a temperature colour strip under it."
            OmniSectionType.CHRONO_ANCHORED -> "Events (chits with Start/End and no Status) happening now or starting inside the Timeline you picked, all-day first. Each leaves when it ends. Repeating events show every occurrence."
            OmniSectionType.REMINDERS -> "Point in Time chits that aren't complete, oldest first. Past ones stay (lit) until completed; upcoming ones inside the Timeline are greyed. A repeating reminder shows only its soonest occurrence."
            OmniSectionType.ON_DECK -> "What you can work on now: habits first, then tasks with a date (soonest first, late ones in red), then tasks with no date. Blocked tasks and tasks with unfinished prerequisites are left out. A task whose Start hasn't arrived yet is shown greyed out (like an upcoming reminder). Use the Undated toggle to show or hide tasks without dates."
            OmniSectionType.SOON -> "Tasks due after today (and habits not due today) inside the Timeline you picked."
            OmniSectionType.EMAIL -> "Your newest unread inbox emails from every account."
            OmniSectionType.PINNED_NOTES -> "Pinned chits with a note that don't appear in another section."
            OmniSectionType.PINNED_CHECKLISTS -> "Pinned chits with a checklist that don't appear in another section."
            OmniSectionType.PINNED_ALL -> "Any pinned chit that doesn't appear in another section, shown as a checklist, a note, or just its title."
        }
        fun sectionDisplayName(type: OmniSectionType): String = when (type) {
            OmniSectionType.HST -> "HST Bar"
            OmniSectionType.WEATHER -> "Weather"
            OmniSectionType.HST_WEATHER -> "HST + Weather"
            OmniSectionType.HST_TEMP_STRIP -> "HST Weather Strip"
            OmniSectionType.CHRONO_ANCHORED -> "Chrono Anchored"
            OmniSectionType.REMINDERS -> "Reminders"
            OmniSectionType.ON_DECK -> "On Deck"
            OmniSectionType.SOON -> "Soon"
            OmniSectionType.EMAIL -> "Email"
            OmniSectionType.PINNED_NOTES -> "Pinned Notes"
            OmniSectionType.PINNED_CHECKLISTS -> "Pinned Checklists"
            OmniSectionType.PINNED_ALL -> "Pinned Chits"
        }
    }

}

/**
 * Maps WMO weather codes to human-readable condition strings.
 */
fun weatherCodeToCondition(code: Int?): String {
    return when (code) {
        0 -> "Clear sky"
        1 -> "Mainly clear"
        2 -> "Partly cloudy"
        3 -> "Overcast"
        45, 48 -> "Foggy"
        51, 53, 55 -> "Drizzle"
        56, 57 -> "Freezing drizzle"
        61, 63, 65 -> "Rain"
        66, 67 -> "Freezing rain"
        71, 73, 75 -> "Snow"
        77 -> "Snow grains"
        80, 81, 82 -> "Rain showers"
        85, 86 -> "Snow showers"
        95 -> "Thunderstorm"
        96, 99 -> "Thunderstorm with hail"
        else -> "Unknown"
    }
}

/**
 * Maps WMO weather codes to emoji icons for display.
 */
fun weatherCodeToIcon(code: Int?): String {
    return when (code) {
        0 -> "☀️"
        1 -> "🌤️"
        2 -> "⛅"
        3 -> "☁️"
        45, 48 -> "🌫️"
        51, 53, 55 -> "🌦️"
        56, 57 -> "🌧️"
        61, 63, 65 -> "🌧️"
        66, 67 -> "🌧️"
        71, 73, 75 -> "❄️"
        77 -> "❄️"
        80, 81, 82 -> "🌧️"
        85, 86 -> "🌨️"
        95 -> "⛈️"
        96, 99 -> "⛈️"
        else -> "🌡️"
    }
}
