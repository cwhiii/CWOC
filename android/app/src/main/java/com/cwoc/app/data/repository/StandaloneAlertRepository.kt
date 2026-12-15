package com.cwoc.app.data.repository

import com.cwoc.app.data.local.dao.StandaloneAlertDao
import com.cwoc.app.data.local.entity.StandaloneAlertEntity
import com.cwoc.app.data.remote.CwocApiService
import com.cwoc.app.data.remote.dto.StandaloneAlertDto
import com.google.gson.Gson
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Repository for standalone alerts (alarms, timers, stopwatches).
 *
 * Wraps the /api/standalone-alerts API and local Room cache.
 * On fetch failure, returns existing cached data without error state.
 */
@Singleton
class StandaloneAlertRepository @Inject constructor(
    private val apiService: CwocApiService,
    private val standaloneAlertDao: StandaloneAlertDao,
    private val gson: Gson
) {

    /**
     * Fetches all standalone alerts from the API and replaces the local cache.
     * On failure, silently returns — existing cached data remains available via flows.
     */
    suspend fun fetchAndCache() {
        try {
            val response = apiService.getStandaloneAlerts()
            if (response.isSuccessful) {
                val dtos = response.body() ?: emptyList()
                // Alerts deleted during an undo window stay hidden until the delete is final
                val entities = dtos.map { it.toEntity() }.filter { !pendingDeletes.containsKey(it.id) }
                standaloneAlertDao.deleteAll()
                standaloneAlertDao.insertAll(entities)
                android.util.Log.d("CWOC_STANDALONE", "fetchAndCache: cached ${entities.size} independent alerts")
            } else {
                android.util.Log.e("CWOC_STANDALONE", "fetchAndCache: HTTP ${response.code()} ${response.errorBody()?.string()}")
            }
        } catch (e: Exception) {
            // On failure, keep existing cached data without error state
            android.util.Log.e("CWOC_STANDALONE", "fetchAndCache failed: ${e.javaClass.simpleName}: ${e.message}", e)
        }
    }

    /** All standalone alerts as a reactive Flow from local cache. */
    fun getAll(): Flow<List<StandaloneAlertEntity>> = standaloneAlertDao.getAll()

    /** Standalone alerts filtered by type as a reactive Flow from local cache. */
    fun getByType(type: String): Flow<List<StandaloneAlertEntity>> = standaloneAlertDao.getByType(type)

    /**
     * Creates a new standalone alert via POST API.
     * On success, inserts into local cache and returns the created DTO.
     * On failure, returns a Result.failure with the exception.
     */
    suspend fun create(type: String, name: String?, data: Map<String, Any?>): Result<StandaloneAlertDto> {
        return try {
            // Flatten data fields into the top-level body — the server expects all fields
            // at the root level, not nested under a "data" key. It stores the entire body
            // as the JSON data column.
            val body = mutableMapOf<String, Any?>(
                "_type" to type,
                "name" to name
            )
            body.putAll(data)
            val response = apiService.createStandaloneAlert(body)
            if (response.isSuccessful) {
                val dto = response.body()!!
                // POST returns the alert's fields at the top level (no "data" key), so the
                // DTO's data is null; cache the fields we sent instead
                @Suppress("SENSELESS_COMPARISON")
                val entity = if (dto.data == null || dto.data.isEmpty()) {
                    android.util.Log.d("CWOC_STANDALONE", "create: response has no data map, caching the sent fields for ${dto.id}")
                    dto.toEntity().copy(data = gson.toJson(body), name = dto.name ?: name)
                } else dto.toEntity()
                standaloneAlertDao.insert(entity)
                // Log success to client-log
                try {
                    apiService.postClientLog(com.cwoc.app.data.remote.dto.ClientLogRequest(
                        message = "[STANDALONE_ALERT] create SUCCESS: type=$type, id=${dto.id}",
                        level = "info",
                        source = "android-standalone-alerts"
                    ))
                } catch (_: Exception) {}
                Result.success(dto)
            } else {
                val errBody = try { response.errorBody()?.string() } catch (_: Exception) { null }
                val msg = "Create failed: ${response.code()} ${response.message()} body=$errBody"
                // Log failure to client-log
                try {
                    apiService.postClientLog(com.cwoc.app.data.remote.dto.ClientLogRequest(
                        message = "[STANDALONE_ALERT] create FAILED: type=$type, $msg",
                        level = "error",
                        source = "android-standalone-alerts"
                    ))
                } catch (_: Exception) {}
                Result.failure(Exception(msg))
            }
        } catch (e: Exception) {
            // Log exception to client-log
            try {
                apiService.postClientLog(com.cwoc.app.data.remote.dto.ClientLogRequest(
                    message = "[STANDALONE_ALERT] create EXCEPTION: type=$type, ${e.javaClass.simpleName}: ${e.message}",
                    level = "error",
                    source = "android-standalone-alerts"
                ))
            } catch (_: Exception) {}
            Result.failure(e)
        }
    }

    /**
     * Updates an existing standalone alert via PUT API.
     * On success, re-fetches to update the local cache.
     * On failure, returns a Result.failure with the exception.
     */
    suspend fun update(id: String, body: Map<String, Any?>): Result<Unit> {
        return try {
            val response = apiService.updateStandaloneAlert(id, body)
            if (response.isSuccessful) {
                // Re-fetch all to keep local cache consistent since PUT doesn't return updated entity
                fetchAndCache()
                Result.success(Unit)
            } else {
                Result.failure(Exception("Update failed: ${response.code()} ${response.message()}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Deletes a standalone alert via DELETE API.
     * On success, removes from local cache.
     * On failure, returns a Result.failure with the exception.
     */
    suspend fun delete(id: String): Result<Unit> {
        return try {
            val response = apiService.deleteStandaloneAlert(id)
            if (response.isSuccessful) {
                standaloneAlertDao.deleteById(id)
                Result.success(Unit)
            } else {
                Result.failure(Exception("Delete failed: ${response.code()} ${response.message()}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // ── Delete with undo ────────────────────────────────────────────────────
    // beginDelete hides the alert locally (so the alarm stops being scheduled);
    // undoDelete puts it back; finalizeDelete deletes it on the server.

    /** Alerts hidden by [beginDelete] and not yet finalized, by id. */
    private val pendingDeletes = java.util.concurrent.ConcurrentHashMap<String, StandaloneAlertEntity>()

    /** Hide an alert locally pending undo. Returns the removed alert, or null if not found. */
    suspend fun beginDelete(id: String): StandaloneAlertEntity? {
        val entity = standaloneAlertDao.getAll().first().firstOrNull { it.id == id }
        if (entity == null) {
            android.util.Log.e("CWOC_STANDALONE", "beginDelete: alert $id not found locally")
            return null
        }
        pendingDeletes[id] = entity
        standaloneAlertDao.deleteById(id)
        android.util.Log.d("CWOC_STANDALONE", "beginDelete: $id (${entity.type}) hidden pending undo")
        return entity
    }

    /** Restore an alert hidden by [beginDelete]. */
    suspend fun undoDelete(id: String): Boolean {
        val entity = pendingDeletes.remove(id) ?: return false
        standaloneAlertDao.insert(entity)
        android.util.Log.d("CWOC_STANDALONE", "undoDelete: $id restored")
        return true
    }

    /** Delete a pending alert on the server; on failure it's restored locally. */
    suspend fun finalizeDelete(id: String): Result<Unit> {
        if (!pendingDeletes.containsKey(id)) return Result.success(Unit) // undone already
        val result = delete(id)
        val entity = pendingDeletes.remove(id)
        result.onFailure { e ->
            android.util.Log.e("CWOC_STANDALONE", "finalizeDelete: $id failed, restoring: ${e.message}", e)
            entity?.let { standaloneAlertDao.insert(it) }
        }
        return result
    }

    /** Converts a StandaloneAlertDto to a StandaloneAlertEntity for Room storage. */
    @Suppress("SENSELESS_COMPARISON")
    private fun StandaloneAlertDto.toEntity(): StandaloneAlertEntity {
        return StandaloneAlertEntity(
            id = id,
            type = type,
            name = name,
            // Gson can leave data null despite the Kotlin default; store {} instead of "null"
            data = gson.toJson(if (data == null) emptyMap<String, Any?>() else data),
            createdDatetime = createdDatetime,
            modifiedDatetime = modifiedDatetime
        )
    }
}
