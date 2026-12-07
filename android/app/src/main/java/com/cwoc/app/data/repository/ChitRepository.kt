package com.cwoc.app.data.repository

import android.content.Context
import com.cwoc.app.data.local.dao.ChitDao
import com.cwoc.app.data.local.entity.ChitEntity
import com.cwoc.app.data.remote.CwocApiService
import com.cwoc.app.data.sync.ConnectivityMonitor
import com.cwoc.app.data.sync.DirtyTracker
import com.cwoc.app.data.sync.SyncPushEngine
import com.cwoc.app.widget.refresh.WidgetUpdateWorker
import dagger.Lazy
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Repository providing Flow-based access to chit data from the local Room database.
 *
 * This is a thin wrapper over ChitDao, exposing reactive queries for the UI layer.
 * All filtering (tasks vs notes vs calendar) is handled by the DAO queries.
 */
@Singleton
class ChitRepository @Inject constructor(
    private val chitDao: ChitDao,
    private val dirtyTracker: DirtyTracker,
    private val syncPushEngine: Lazy<SyncPushEngine>,
    private val connectivityMonitor: ConnectivityMonitor,
    private val apiService: Lazy<CwocApiService>,
    @ApplicationContext private val appContext: Context
) {

    private val pushScope = CoroutineScope(Dispatchers.IO)

    /** All task chits (status not null, not deleted/archived), ordered by priority and due date. */
    fun getTaskChits(): Flow<List<ChitEntity>> = chitDao.getTaskChits().also {
        android.util.Log.d("PERF", "[ChitRepo] getTaskChits() Flow created")
    }

    /** Task chits filtered by a specific status value. */
    fun getTasksByStatus(status: String): Flow<List<ChitEntity>> = chitDao.getTasksByStatus(status)

    /** All note chits (has note content, no status or dates, not deleted/archived). */
    fun getNoteChits(): Flow<List<ChitEntity>> = chitDao.getNoteChits().also {
        android.util.Log.d("PERF", "[ChitRepo] getNoteChits() Flow created")
    }

    /** All calendar chits (has start or end datetime, not deleted/archived). */
    fun getCalendarChits(): Flow<List<ChitEntity>> = chitDao.getCalendarChits().also {
        android.util.Log.d("PERF", "[ChitRepo] getCalendarChits() Flow created")
    }

    /** Calendar chits for a specific day range. */
    fun getChitsForDay(dayStart: String, dayEnd: String): Flow<List<ChitEntity>> =
        chitDao.getChitsForDay(dayStart, dayEnd)

    /** All recurring chits (for recurrence expansion). */
    fun getRecurringChits(): Flow<List<ChitEntity>> =
        chitDao.getRecurringChits()

    /** All deleted chits (for trash screen). */
    fun getDeletedChits(): Flow<List<ChitEntity>> = chitDao.getDeletedChits()

    /** Get a single chit by ID. */
    suspend fun getById(id: String): ChitEntity? = chitDao.getById(id)

    /** Get total count of chits in the database. */
    suspend fun getCount(): Int = chitDao.getCount()

    // Phase 4 — New view queries

    /** All chits with checklist data (not deleted/archived). */
    fun getChecklistChits(): Flow<List<ChitEntity>> = chitDao.getChecklistChits()

    /** All project master chits (not deleted/archived). */
    fun getProjectMasterChits(): Flow<List<ChitEntity>> = chitDao.getProjectMasterChits()

    /** Get multiple chits by their IDs. */
    suspend fun getChitsByIds(ids: List<String>): List<ChitEntity> = chitDao.getChitsByIds(ids)

    /** All chits with alert data (not deleted/archived). */
    fun getAlertChits(): Flow<List<ChitEntity>> = chitDao.getAlertChits()

    /** All chits with health/indicator data (not deleted/archived). */
    fun getIndicatorChits(): Flow<List<ChitEntity>> = chitDao.getIndicatorChits()

    /** All chits with location data (not deleted/archived). */
    fun getLocationChits(): Flow<List<ChitEntity>> = chitDao.getLocationChits()

    /** All non-deleted chits (for search). */
    fun getAllNonDeleted(): Flow<List<ChitEntity>> = chitDao.getAllNonDeleted()
    /** All non-deleted chits with heavy content truncated (for always-on list flows). */
    fun getAllNonDeletedLight(): Flow<List<ChitEntity>> = chitDao.getAllNonDeletedLight()

    /** Mark a chit as dirty with specific fields. */
    suspend fun markDirty(id: String, field: String) {
        dirtyTracker.markDirty(id, setOf(field))
    }

    // --- Pin/Archive/Snooze convenience methods ---

    /** Pin a chit. Updates pinned=true, marks dirty, triggers sync push if online. */
    suspend fun pin(chitId: String) {
        val entity = chitDao.getById(chitId) ?: return
        val now = Instant.now().toString()
        chitDao.upsert(entity.copy(pinned = true, modifiedDatetime = now))
        dirtyTracker.markDirty(chitId, setOf("pinned"))
        triggerPushIfOnline(chitId)
        notifyWidgets()
    }

    /** Unpin a chit. Updates pinned=false, marks dirty, triggers sync push if online. */
    suspend fun unpin(chitId: String) {
        val entity = chitDao.getById(chitId) ?: return
        val now = Instant.now().toString()
        chitDao.upsert(entity.copy(pinned = false, modifiedDatetime = now))
        dirtyTracker.markDirty(chitId, setOf("pinned"))
        triggerPushIfOnline(chitId)
        notifyWidgets()
    }

    /** Archive a chit. Updates archived=true, marks dirty, triggers sync push if online. */
    suspend fun archive(chitId: String) {
        val entity = chitDao.getById(chitId) ?: return
        val now = Instant.now().toString()
        chitDao.upsert(entity.copy(archived = true, modifiedDatetime = now))
        dirtyTracker.markDirty(chitId, setOf("archived"))
        triggerPushIfOnline(chitId)
        notifyWidgets()
    }

    /** Unarchive a chit. Updates archived=false, marks dirty, triggers sync push if online. */
    suspend fun unarchive(chitId: String) {
        val entity = chitDao.getById(chitId) ?: return
        val now = Instant.now().toString()
        chitDao.upsert(entity.copy(archived = false, modifiedDatetime = now))
        dirtyTracker.markDirty(chitId, setOf("archived"))
        triggerPushIfOnline(chitId)
        notifyWidgets()
    }

    /** Snooze a chit until the given ISO datetime string. Marks dirty, triggers sync push if online. */
    suspend fun snooze(chitId: String, until: String) {
        val entity = chitDao.getById(chitId) ?: return
        val now = Instant.now().toString()
        chitDao.upsert(entity.copy(snoozedUntil = until, modifiedDatetime = now))
        dirtyTracker.markDirty(chitId, setOf("snoozedUntil"))
        triggerPushIfOnline(chitId)
        notifyWidgets()
    }

    /** Unsnooze a chit. Clears snoozedUntil, marks dirty, triggers sync push if online. */
    suspend fun unsnooze(chitId: String) {
        val entity = chitDao.getById(chitId) ?: return
        val now = Instant.now().toString()
        chitDao.upsert(entity.copy(snoozedUntil = null, modifiedDatetime = now))
        dirtyTracker.markDirty(chitId, setOf("snoozedUntil"))
        triggerPushIfOnline(chitId)
        notifyWidgets()
    }

    /** Update a chit's status. Marks dirty, triggers sync push if online. */
    suspend fun updateStatus(chitId: String, newStatus: String) {
        val entity = chitDao.getById(chitId) ?: return
        val now = Instant.now().toString()
        chitDao.upsert(entity.copy(status = newStatus, modifiedDatetime = now))
        dirtyTracker.markDirty(chitId, setOf("status"))
        triggerPushIfOnline(chitId)
        notifyWidgets()
    }

    /** Update RSVP status for a shared chit. Sends directly to server. */
    suspend fun updateRsvp(chitId: String, rsvpStatus: String): Boolean {
        return try {
            val response = apiService.get().patchRsvp(chitId, mapOf("rsvp_status" to rsvpStatus))
            response.isSuccessful
        } catch (_: Exception) {
            false
        }
    }

    /** Update a chit's title and note content. Marks dirty, triggers sync push if online. */
    suspend fun updateTitleAndNote(chitId: String, title: String, note: String) {
        val entity = chitDao.getById(chitId) ?: return
        val now = Instant.now().toString()
        chitDao.upsert(entity.copy(title = title, note = note, modifiedDatetime = now))
        dirtyTracker.markDirty(chitId, setOf("title", "note"))
        triggerPushIfOnline(chitId)
        notifyWidgets()
    }

    /** Update a chit's date/time fields (for calendar drag-move/resize). Marks dirty, triggers sync push. */
    suspend fun updateDateTimes(
        chitId: String,
        startDatetime: String? = null,
        endDatetime: String? = null,
        dueDatetime: String? = null,
        pointInTime: String? = null
    ) {
        val entity = chitDao.getById(chitId) ?: return
        val now = Instant.now().toString()
        val dirtyFields = mutableSetOf<String>()
        var updated = entity.copy(modifiedDatetime = now)

        if (startDatetime != null) {
            updated = updated.copy(startDatetime = startDatetime)
            dirtyFields.add("start_datetime")
        }
        if (endDatetime != null) {
            updated = updated.copy(endDatetime = endDatetime)
            dirtyFields.add("end_datetime")
        }
        if (dueDatetime != null) {
            updated = updated.copy(dueDatetime = dueDatetime)
            dirtyFields.add("due_datetime")
        }
        if (pointInTime != null) {
            updated = updated.copy(pointInTime = pointInTime)
            dirtyFields.add("point_in_time")
        }

        chitDao.upsert(updated)
        dirtyTracker.markDirty(chitId, dirtyFields)
        triggerPushIfOnline(chitId)
        notifyWidgets()
    }

    /** Increment a habit's success count. Marks dirty, triggers sync push. */
    suspend fun incrementHabitSuccess(chitId: String) {
        val entity = chitDao.getById(chitId) ?: return
        val now = Instant.now().toString()
        val currentSuccess = entity.habitSuccess ?: 0
        val todayStr = java.time.LocalDate.now().toString()
        chitDao.upsert(entity.copy(
            habitSuccess = currentSuccess + 1,
            habitLastActionDate = todayStr,
            modifiedDatetime = now
        ))
        dirtyTracker.markDirty(chitId, setOf("habit_success", "habit_last_action_date"))
        triggerPushIfOnline(chitId)
        notifyWidgets()
    }

    /** Update a chit's checklist JSON. Marks dirty, triggers sync push if online. */
    suspend fun updateChecklist(chitId: String, newChecklistJson: String) {
        val entity = chitDao.getById(chitId) ?: return
        val now = Instant.now().toString()
        chitDao.upsert(entity.copy(checklist = newChecklistJson, modifiedDatetime = now))
        dirtyTracker.markDirty(chitId, setOf("checklist"))
        triggerPushIfOnline(chitId)
        notifyWidgets()
    }

    /** Decrement a habit's success count. Marks dirty, triggers sync push. */
    suspend fun decrementHabitSuccess(chitId: String) {
        val entity = chitDao.getById(chitId) ?: return
        val currentSuccess = entity.habitSuccess ?: 0
        if (currentSuccess <= 0) return
        val now = Instant.now().toString()
        chitDao.upsert(entity.copy(
            habitSuccess = currentSuccess - 1,
            modifiedDatetime = now
        ))
        dirtyTracker.markDirty(chitId, setOf("habit_success"))
        triggerPushIfOnline(chitId)
        notifyWidgets()
    }

    /**
     * Upsert a chit entity and mark specified fields as dirty, then trigger sync push.
     * Used when creating or fully updating a chit with known dirty fields.
     */
    suspend fun upsertAndSync(entity: ChitEntity, dirtyFields: Set<String>) {
        chitDao.upsert(entity)
        dirtyTracker.markDirty(entity.id, dirtyFields)
        triggerPushIfOnline(entity.id)
        notifyWidgets()
    }

    /** Mark an email chit as read. Updates emailRead=true, marks dirty, triggers sync push. */
    suspend fun markEmailAsRead(chitId: String) {
        val entity = chitDao.getById(chitId) ?: return
        val now = Instant.now().toString()
        chitDao.upsert(entity.copy(emailRead = true, modifiedDatetime = now))
        dirtyTracker.markDirty(chitId, setOf("emailRead"))
        triggerPushIfOnline(chitId)
        notifyWidgets()
    }

    /** Move an email chit to trash folder. Updates tags and email_folder, marks dirty, triggers sync push. */
    suspend fun moveEmailToTrash(chitId: String) {
        val entity = chitDao.getById(chitId) ?: return
        val now = Instant.now().toString()
        val currentTags = entity.tags.orEmpty().toMutableList()
        if (!currentTags.contains("CWOC_System/Email/Trash")) {
            currentTags.add("CWOC_System/Email/Trash")
        }
        currentTags.remove("CWOC_System/Email/Inbox")
        chitDao.upsert(entity.copy(tags = currentTags, emailFolder = "trash", modifiedDatetime = now))
        dirtyTracker.markDirty(chitId, setOf("tags", "email_folder"))
        triggerPushIfOnline(chitId)
        notifyWidgets()
    }

    /**
     * Triggers an immediate push if the device is currently online.
     * Launches in a separate coroutine scope so the caller doesn't block on the push.
     */
    private fun triggerPushIfOnline(chitId: String) {
        if (connectivityMonitor.isOnline.value) {
            pushScope.launch {
                syncPushEngine.get().pushSingle(chitId)
            }
        }
    }

    /**
     * Notify all home screen widgets that chit data has changed.
     * Called after any local CRUD operation so widgets reflect the latest state.
     */
    private fun notifyWidgets() {
        WidgetUpdateWorker.refreshNow(appContext)
    }
}
