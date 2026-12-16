package com.cwoc.app.domain.omni

import com.cwoc.app.data.local.entity.ChitEntity
import com.cwoc.app.domain.recurrence.HabitPeriodCalculator
import com.cwoc.app.domain.recurrence.RecurrenceEngine
import com.cwoc.app.domain.recurrence.RecurrenceException
import com.cwoc.app.domain.recurrence.RecurrenceRule
import com.cwoc.app.util.parseStoredDateTime
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * Result of deduplication — each chit appears in at most one section.
 * Mirrors the web's _omniDeduplicateChits() return structure.
 *
 * Repeating chits appear as copies whose id is "<chitId>_v_<date>" (see [realChitId]).
 */
data class DeduplicatedSections(
    val reminders: List<ChitEntity>,
    val email: List<ChitEntity>,
    val chrono: List<ChitEntity>,
    val onDeck: List<ChitEntity>,
    val soon: List<ChitEntity>,
    val pinnedNotes: List<ChitEntity>,
    val pinnedChecklists: List<ChitEntity>,
    /** Pinned Chits: any pinned chit not placed in another section. */
    val pinnedAll: List<ChitEntity>,
    /** Ids of overdue tasks (shown with the red/late border). */
    val lateIds: Set<String>,
    /** Ids of On Deck tasks whose Start hasn't arrived yet (shown greyed out). */
    val notYetIds: Set<String>
)

/** The chit id behind a repeating-chit copy ("<id>_v_<date>"), or the id itself. */
fun realChitId(id: String): String = id.substringBefore("_v_")

/**
 * Assigns chits to Omni View sections. A chit appears in exactly one section; the
 * first rule that matches wins, and the Pinned sections have the lowest priority.
 * Port of the web's _omniDeduplicateChits() in main-omni.js:
 *
 *   1. Email chits → Email
 *   2. Habits: due today → On Deck; due later inside the window → Soon (On Deck when Soon is hidden)
 *   3. Point in Time (unfinished) → Reminders: past ones always, future ones inside the window
 *   4. Status = none with Start/End → Chrono Anchored (not yet ended, starting inside the window;
 *      all-day first)
 *   5. Tasks: unfinished Status, no unfinished prerequisite, and (no date, or Due inside the window
 *      or late, or Start inside the window; a Start not yet arrived is shown greyed); plus status-less chits with a Due date → On Deck
 *      (Soon holds the ones due after today when shown)
 *   6. Any pinned chit not placed above → Pinned Chits / Pinned Notes / Pinned Checklists
 *
 * "Unfinished" = any Status except Complete and Rejected. Repeating chits are expanded over
 * today..window end first.
 */
object OmniDeduplicationEngine {
    private val gson = Gson()
    private val habitPeriodCalculator = HabitPeriodCalculator()

    private val PRIORITY_ORDER = listOf("High", "Medium", "Low")
    private val SEVERITY_ORDER = listOf("Critical", "Major", "Normal", "Minor")

    /** Timeline window ids, as stored by the sidebar/drawer control. */
    const val WINDOW_HOUR = "hour"
    const val WINDOW_DAY = "day"
    const val WINDOW_WEEK = "week"
    const val WINDOW_MONTH = "month"
    const val WINDOW_YEAR = "year"

    /** End of the timeline window (1 hr = next hour, Day = end of today, others = N days from today's start). */
    fun windowEnd(now: LocalDateTime, windowId: String): LocalDateTime {
        val todayStart = now.toLocalDate().atStartOfDay()
        return when (windowId) {
            WINDOW_HOUR -> now.plusHours(1)
            WINDOW_WEEK -> todayStart.plusDays(7)
            WINDOW_MONTH -> todayStart.plusDays(30)
            WINDOW_YEAR -> todayStart.plusDays(365)
            else -> todayStart.plusDays(1).minusNanos(1)
        }
    }

    private fun windowDays(windowId: String): Int = when (windowId) {
        WINDOW_WEEK -> 7
        WINDOW_MONTH -> 30
        WINDOW_YEAR -> 365
        else -> 1
    }

    /** A task heading for On Deck / Soon, with the date it sorts by. */
    private data class DeckItem(val chit: ChitEntity, val sortDate: LocalDateTime?, val late: Boolean)

    /**
     * @param filteredChits Pre-filtered chits (active, non-snoozed — equivalent to web's filteredChits).
     * @param allChits All non-deleted chits (email section and prerequisites bypass sidebar filters).
     * @param weekStartDay The user's week_start_day setting for habit period calculation.
     * @param visible Ids of the sections currently shown (null = all); decides where pinned chits go
     *                and whether Soon is used.
     * @param windowId Timeline window (see WINDOW_*), default day.
     * @param datedOnly On Deck's Dated toggle: hide the tasks that have no date.
     */
    fun deduplicate(
        filteredChits: List<ChitEntity>,
        allChits: List<ChitEntity>,
        weekStartDay: String? = null,
        visible: Set<String>? = null,
        windowId: String = WINDOW_DAY,
        datedOnly: Boolean = false
    ): DeduplicatedSections {
        val email = mutableListOf<ChitEntity>()
        val onDeck = mutableListOf<ChitEntity>()
        val soon = mutableListOf<ChitEntity>()
        val pinnedNotes = mutableListOf<ChitEntity>()
        val pinnedChecklists = mutableListOf<ChitEntity>()
        val pinnedAll = mutableListOf<ChitEntity>()
        val lateIds = mutableSetOf<String>()
        val notYetIds = mutableSetOf<String>()
        val placedIds = mutableSetOf<String>()

        val now = LocalDateTime.now()
        val today = now.toLocalDate()
        val todayStart = today.atStartOfDay()
        val todayEnd = today.plusDays(1).atStartOfDay().minusNanos(1)
        val windowEnd = windowEnd(now, windowId)
        val windowDays = windowDays(windowId)
        val allById = allChits.associateBy { it.id }

        // ── Step 1: Email chits (global list: sidebar filters do not exclude emails) ──
        allChits.forEach { chit ->
            if (!chit.emailMessageId.isNullOrBlank()) {
                email.add(chit)
                placedIds.add(chit.id)
            }
        }

        // ── Step 2: Habits ──────────────────────────────────────────────────
        allChits.filter { it.habit && it.status != "Complete" && it.status != "Rejected" }.forEach { chit ->
            if (chit.id in placedIds) return@forEach
            val goal = chit.habitGoal ?: 1
            val success = chit.habitSuccess ?: 0
            if (success >= goal) return@forEach
            val rule = parseRecurrenceRule(chit.recurrenceRule)
            val freq = rule?.freq?.uppercase() ?: "DAILY"
            val interval = (rule?.interval ?: 1).coerceAtLeast(1)
            val daysInCycle = when (freq) {
                "DAILY" -> 1 * interval
                "WEEKLY" -> 7 * interval
                "MONTHLY" -> 30 * interval
                "YEARLY" -> 365 * interval
                else -> 1
            }
            val currentPeriod = habitPeriodCalculator.getCurrentPeriodDate(
                chit.recurrenceRule, chit.startDatetime, weekStartDay, today
            )
            var daysLeft = daysInCycle
            if (currentPeriod.isNotBlank()) {
                val periodStart = try {
                    LocalDate.parse(currentPeriod, DateTimeFormatter.ISO_LOCAL_DATE)
                } catch (_: Exception) {
                    null
                }
                if (periodStart != null) {
                    val elapsed = ChronoUnit.DAYS.between(periodStart, today).toInt()
                    if (elapsed < 0) return@forEach // Period hasn't started yet
                    daysLeft = (daysInCycle - elapsed).coerceAtLeast(0)
                }
            }
            when {
                daysLeft <= 1 -> onDeck.add(chit)
                daysLeft <= windowDays -> soon.add(chit)
                else -> Unit // cycle ends beyond the window: hidden (not pinned elsewhere either)
            }
            placedIds.add(chit.id)
        }

        // ── Step 3: Expand repeating chits over today..window end ───────────
        val candidates = mutableListOf<ChitEntity>()
        filteredChits.forEach { chit ->
            if (!chit.habit && !chit.recurrenceRule.isNullOrBlank() && chit.recurrenceRule != "null") {
                candidates.addAll(occurrencesInWindow(chit, today, windowEnd.toLocalDate()))
            } else {
                candidates.add(chit)
            }
        }

        // ── Step 4: Place each chit in the first matching section ───────────
        val seen = mutableSetOf<String>()
        val deckItems = mutableListOf<DeckItem>()
        val reminderItems = mutableListOf<Pair<ChitEntity, LocalDateTime>>()
        val chronoItems = mutableListOf<Triple<ChitEntity, LocalDateTime, Boolean>>() // chit, start, allDay
        candidates.forEach { chit ->
            val baseId = realChitId(chit.id)
            if (baseId in placedIds && chit.id == baseId) return@forEach
            if (chit.habit || chit.archived || chit.deleted) return@forEach
            if (!chit.emailMessageId.isNullOrBlank() || !chit.emailStatus.isNullOrBlank()) return@forEach
            if (chit.id in seen) return@forEach
            if (chit.status == "Complete" || chit.status == "Rejected") return@forEach

            val hasStart = !chit.startDatetime.isNullOrBlank()
            val hasDue = !chit.dueDatetime.isNullOrBlank()
            val hasPit = !chit.pointInTime.isNullOrBlank()
            val isTask = !chit.status.isNullOrBlank()

            // Reminders: Point in Time, unfinished
            if (hasPit && !hasStart && !hasDue) {
                val pit = parseStoredDateTime(chit.pointInTime) ?: return@forEach
                if (pit.isAfter(windowEnd)) return@forEach
                seen.add(chit.id)
                reminderItems.add(chit to pit)
                placedIds.add(baseId)
                return@forEach
            }

            // Chrono Anchored: events (no Status) with Start/End
            if (hasStart && !isTask) {
                val start = parseStoredDateTime(chit.startDatetime) ?: return@forEach
                val end = parseStoredDateTime(chit.endDatetime)
                    ?: if (chit.allDay) start else start.plusHours(1)
                val overlaps = if (chit.allDay) {
                    !start.isAfter(windowEnd) && end.toLocalDate().plusDays(1).atStartOfDay().isAfter(todayStart)
                } else {
                    !start.isAfter(windowEnd) && end.isAfter(now)
                }
                if (!overlaps) return@forEach
                seen.add(chit.id)
                chronoItems.add(Triple(chit, start, chit.allDay))
                placedIds.add(baseId)
                return@forEach
            }

            // On Deck: tasks that can be worked on now, plus status-less chits with a Due date
            var onDeckEligible = false
            var sortDate: LocalDateTime? = null
            var late = false
            var notYet = false
            if (hasDue) {
                val due = parseStoredDateTime(chit.dueDatetime) ?: return@forEach
                val hasTime = due.hour > 0 || due.minute > 0
                late = if (hasTime) due.isBefore(now) else due.toLocalDate().isBefore(today)
                onDeckEligible = !due.isAfter(windowEnd) || late
                sortDate = due
            } else if (isTask && !hasPit) {
                if (!hasStart) {
                    onDeckEligible = true // no date
                } else {
                    val start = parseStoredDateTime(chit.startDatetime) ?: return@forEach
                    // Everything inside the timeline shows; one whose Start hasn't arrived yet is greyed
                    // (Start = "can't do before")
                    onDeckEligible = !start.isAfter(windowEnd)
                    notYet = start.isAfter(now)
                    sortDate = parseStoredDateTime(chit.endDatetime) ?: start // a task with only a Start still counts as dated
                }
            }
            // Blocked tasks can't be worked on, so they stay off On Deck (like ones with unfinished prerequisites)
            if (chit.status == "Blocked") onDeckEligible = false
            if (onDeckEligible && isTask && hasUnfinishedPrerequisite(chit, allById)) onDeckEligible = false
            if (!onDeckEligible) return@forEach
            seen.add(chit.id)
            deckItems.add(DeckItem(chit, sortDate, late))
            if (late) lateIds.add(chit.id)
            if (notYet) notYetIds.add(chit.id)
            placedIds.add(baseId)
        }

        // Reminders: oldest first. A repeating reminder shows only its soonest occurrence.
        val seenSeries = mutableSetOf<String>()
        val reminders = reminderItems.sortedBy { it.second }.map { it.first }.filter { chit ->
            val base = realChitId(chit.id)
            base == chit.id || seenSeries.add(base)
        }
        // Chrono: all-day first, then by start time
        val chrono = chronoItems
            .sortedWith(compareBy<Triple<ChitEntity, LocalDateTime, Boolean>>({ !it.third }, { it.second }))
            .map { it.first }

        // On Deck order: habits first (added above), then tasks with a date (soonest to latest; late
        // ones are the earliest and show red), then tasks without a date; ties by Priority then Severity.
        // The Dated toggle hides the tasks without a date.
        val sortedDeck = deckItems
            .filter { !datedOnly || it.sortDate != null }
            .sortedWith(
                compareBy<DeckItem>({ it.sortDate == null }, { it.sortDate ?: LocalDateTime.MAX },
                    { rank(it.chit.priority, PRIORITY_ORDER) }, { rank(it.chit.severity, SEVERITY_ORDER) })
            )
        // Soon (when shown) holds what is due after today; otherwise everything stays in On Deck
        val soonShown = visible == null || "soon" in visible
        val habitsToday = onDeck.toList()
        val habitsLater = soon.toList()
        val tasksOnDeck = mutableListOf<ChitEntity>()
        val tasksSoon = mutableListOf<ChitEntity>()
        sortedDeck.forEach { item ->
            val dueAfterToday = item.sortDate != null && !item.late && item.sortDate.isAfter(todayEnd) && !item.chit.dueDatetime.isNullOrBlank()
            if (soonShown && dueAfterToday) tasksSoon.add(item.chit) else tasksOnDeck.add(item.chit)
        }
        val finalSoon = if (soonShown) habitsLater + tasksSoon else emptyList()
        val finalOnDeck = if (soonShown) habitsToday + tasksOnDeck else habitsToday + habitsLater + tasksOnDeck

        // ── Step 5: Pinned chits not placed above (lowest priority) ─────────
        fun shown(id: String) = visible == null || id in visible
        filteredChits.forEach { chit ->
            if (chit.id in placedIds) return@forEach
            if (!chit.pinned || chit.archived) return@forEach
            val kind = when {
                hasNonEmptyChecklist(chit.checklist) -> "checklist"
                !chit.note.isNullOrBlank() -> "note"
                else -> "other"
            }
            // Each pinned chit goes to the section that fits its kind if that section is shown,
            // else to Pinned Chits; a chit with neither checklist nor note falls back to Pinned Notes
            val target = when (kind) {
                "checklist" -> if (shown("pinned_checklists")) "pinned_checklists" else if (visible != null && "pinned_all" in visible) "pinned_all" else null
                "note" -> if (shown("pinned_notes")) "pinned_notes" else if (visible != null && "pinned_all" in visible) "pinned_all" else null
                else -> if (visible != null && "pinned_all" in visible) "pinned_all" else if (shown("pinned_notes")) "pinned_notes" else null
            } ?: return@forEach
            when (target) {
                "pinned_checklists" -> pinnedChecklists.add(chit)
                "pinned_notes" -> pinnedNotes.add(chit)
                else -> pinnedAll.add(chit)
            }
            placedIds.add(chit.id)
            val due = parseStoredDateTime(chit.dueDatetime)
            if (!chit.status.isNullOrBlank() && due != null) {
                val hasTime = due.hour > 0 || due.minute > 0
                val late = if (hasTime) due.isBefore(now) else due.toLocalDate().isBefore(today)
                if (late) lateIds.add(chit.id)
            }
        }

        return DeduplicatedSections(
            reminders = reminders,
            email = email,
            chrono = chrono,
            onDeck = finalOnDeck,
            soon = finalSoon.sortedBy { parseStoredDateTime(it.dueDatetime) ?: LocalDateTime.MAX },
            pinnedNotes = pinnedNotes,
            pinnedChecklists = pinnedChecklists,
            pinnedAll = pinnedAll,
            lateIds = lateIds,
            notYetIds = notYetIds
        )
    }

    // ─── Private Helpers ────────────────────────────────────────────────────────

    private fun rank(value: String?, order: List<String>): Int {
        val i = order.indexOf(value)
        return if (i == -1) order.size else i
    }

    /** True when a chit has a prerequisite chit that is not Complete yet. */
    private fun hasUnfinishedPrerequisite(chit: ChitEntity, allById: Map<String, ChitEntity>): Boolean {
        val prereqs = chit.prerequisites ?: return false
        return prereqs.any { id ->
            val pre = allById[id]
            pre != null && !pre.deleted && pre.status != "Complete"
        }
    }

    /**
     * Occurrences of a repeating chit between [from] and [to], as copies whose start/end/due/
     * point-in-time are shifted to the occurrence and whose id is "<id>_v_<date>".
     * The base is start, else due, else point in time (same as the calendar expansion).
     * Broken-off and completed occurrences are left out by the engine / by the caller's status check.
     */
    private fun occurrencesInWindow(chit: ChitEntity, from: LocalDate, to: LocalDate): List<ChitEntity> {
        return try {
            val rule = parseRecurrenceRule(chit.recurrenceRule) ?: return emptyList()
            val baseStart = parseStoredDateTime(chit.startDatetime)
                ?: parseStoredDateTime(chit.dueDatetime)
                ?: parseStoredDateTime(chit.pointInTime)
                ?: return emptyList()
            val exceptions: List<RecurrenceException> =
                if (chit.recurrenceExceptions.isNullOrBlank() || chit.recurrenceExceptions == "null") emptyList()
                else gson.fromJson(chit.recurrenceExceptions, object : TypeToken<List<RecurrenceException>>() {}.type) ?: emptyList()
            // The engine walks from the base (365 steps max), so jump an old plain series forward first
            var walkBase = baseStart
            if (rule.count == null && rule.byDay.isNullOrEmpty() && walkBase.toLocalDate().isBefore(from.minusDays(3))) {
                val interval = rule.interval.coerceAtLeast(1).toLong()
                val start = walkBase.toLocalDate()
                val target = from.minusDays(3)
                val gap = when (rule.freq.uppercase()) {
                    "DAILY" -> ChronoUnit.DAYS.between(start, target)
                    "WEEKLY" -> ChronoUnit.WEEKS.between(start, target)
                    "MONTHLY" -> ChronoUnit.MONTHS.between(start, target)
                    "YEARLY" -> ChronoUnit.YEARS.between(start, target)
                    else -> 0L
                }
                val steps = (gap / interval) * interval
                if (steps > 0) {
                    walkBase = when (rule.freq.uppercase()) {
                        "DAILY" -> walkBase.plusDays(steps)
                        "WEEKLY" -> walkBase.plusWeeks(steps)
                        "MONTHLY" -> walkBase.plusMonths(steps)
                        else -> walkBase.plusYears(steps)
                    }
                }
            }
            RecurrenceEngine().expand(
                rule = rule, baseStart = walkBase, baseEnd = null,
                rangeStart = from, rangeEnd = to, exceptions = exceptions,
                timezone = chit.timezone ?: "UTC"
            ).mapNotNull { instance ->
                val occurrenceStart = instance.startDatetime ?: return@mapNotNull null
                val delta = Duration.between(baseStart, occurrenceStart)
                fun shifted(value: String?): String? =
                    parseStoredDateTime(value)?.plus(delta)?.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME) ?: value
                chit.copy(
                    id = "${chit.id}_v_${instance.date}",
                    startDatetime = shifted(chit.startDatetime),
                    endDatetime = shifted(chit.endDatetime),
                    dueDatetime = shifted(chit.dueDatetime),
                    pointInTime = shifted(chit.pointInTime),
                    status = if (instance.isCompleted) "Complete" else chit.status
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Parse a checklist JSON string and determine if it has items.
     * Mirrors web: JSON.parse(checklist) → Array.isArray && length > 0
     */
    private fun hasNonEmptyChecklist(checklistJson: String?): Boolean {
        if (checklistJson.isNullOrBlank() || checklistJson == "[]" || checklistJson == "null") return false
        return try {
            val type = object : TypeToken<List<Any>>() {}.type
            val list: List<Any> = gson.fromJson(checklistJson, type)
            list.isNotEmpty()
        } catch (_: Exception) {
            false
        }
    }

    /** Parse a recurrence rule JSON string into a RecurrenceRule object. */
    private fun parseRecurrenceRule(ruleJson: String?): RecurrenceRule? {
        if (ruleJson.isNullOrBlank() || ruleJson == "null") return null
        return try {
            gson.fromJson(ruleJson, RecurrenceRule::class.java)
        } catch (_: Exception) {
            null
        }
    }
}
