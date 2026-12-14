package com.cwoc.app.sound

import com.cwoc.app.data.local.dao.SettingsDao
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

private const val TAG = "CWOC_EMAIL_SOUND"

/**
 * Plays each inbox's "new mail" sound once per sync batch (category "email").
 *
 * New mail reaches the app by two routes, and both see the same batch:
 *  - the server's `chits_changed` WebSocket message with `source: "email_sync"` and
 *    `new_by_account` ([onNewMailFromWebSocket]), and
 *  - the app's own sync pull, which finds new email chits ([onNewMailFromSync]).
 * To avoid ringing twice, each route records how many new mails per account it already
 * announced; the other route subtracts those before deciding to ring. Credits expire
 * after [CREDIT_TTL_MS].
 */
@Singleton
class EmailSoundCoordinator @Inject constructor(
    private val soundPlayer: SoundPlayer,
    private val settingsDao: SettingsDao,
    private val logger: SoundLogger
) {
    private data class Credit(var count: Int, var atMs: Long)

    private val lock = Any()
    private val webSocketCredit = HashMap<String, Credit>()
    private val syncCredit = HashMap<String, Credit>()

    /** @param newByAccount account id → number of new messages (from the server broadcast) */
    suspend fun onNewMailFromWebSocket(newByAccount: Map<String, Int>) =
        handle("websocket", newByAccount, webSocketCredit, syncCredit)

    /** @param newByAccount account id ("" when unknown) → number of new email chits found by a sync */
    suspend fun onNewMailFromSync(newByAccount: Map<String, Int>) =
        handle("sync", newByAccount, syncCredit, webSocketCredit)

    private suspend fun handle(
        source: String,
        counts: Map<String, Int>,
        myCredit: HashMap<String, Credit>,
        otherCredit: HashMap<String, Credit>
    ) {
        val accountsToRing = mutableListOf<String>()
        val now = System.currentTimeMillis()
        synchronized(lock) {
            counts.forEach { (accountId, count) ->
                if (count <= 0) return@forEach
                val alreadyAnnounced = take(otherCredit, accountId, count, now)
                val remaining = count - alreadyAnnounced
                if (remaining > 0) {
                    give(myCredit, accountId, remaining, now)
                    accountsToRing.add(accountId)
                }
            }
        }
        if (accountsToRing.isEmpty()) {
            logger.i(TAG, "New mail via $source $counts: already announced by the other route; not ringing again")
            return
        }
        playForAccounts(source, accountsToRing)
    }

    private suspend fun playForAccounts(source: String, accountIds: List<String>) {
        val accountsJson = try {
            settingsDao.get()?.emailAccounts
        } catch (e: Exception) {
            logger.e(TAG, "Could not read email accounts for the new-mail sound", e)
            null
        }
        // One ring per distinct sound; null = the email category default
        val soundIds = accountIds.map { soundFor(accountsJson, it) }.distinct()
        logger.i(TAG, "New mail via $source for accounts=$accountIds → ringing sounds=$soundIds")
        for (soundId in soundIds) {
            playOnce(soundId)
        }
    }

    private suspend fun playOnce(soundId: String?) {
        withTimeoutOrNull(PLAY_TIMEOUT_MS) {
            suspendCancellableCoroutine<Unit> { cont ->
                soundPlayer.play(
                    category = SoundCategory.EMAIL,
                    itemSoundId = soundId,
                    loop = false,
                    key = "email",
                    onFinished = { if (cont.isActive) cont.resume(Unit) }
                )
                cont.invokeOnCancellation { soundPlayer.stop("email") }
            }
        }
    }

    /** The account's `sound` field from settings.email_accounts JSON, or null (= default). */
    private fun soundFor(accountsJson: String?, accountId: String): String? {
        if (accountsJson.isNullOrBlank() || accountId.isBlank()) return null
        return try {
            val array = JSONArray(accountsJson)
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                if (obj.optString("id") == accountId) {
                    return obj.optString("sound", "").takeIf { it.isNotBlank() && it != "default" }
                }
            }
            null
        } catch (e: Exception) {
            logger.e(TAG, "Could not parse email_accounts to find the sound for account $accountId", e)
            null
        }
    }

    private fun take(pool: HashMap<String, Credit>, accountId: String, wanted: Int, now: Long): Int {
        val credit = pool[accountId] ?: return 0
        if (now - credit.atMs > CREDIT_TTL_MS) {
            pool.remove(accountId)
            return 0
        }
        val used = minOf(credit.count, wanted)
        credit.count -= used
        if (credit.count <= 0) pool.remove(accountId)
        return used
    }

    private fun give(pool: HashMap<String, Credit>, accountId: String, count: Int, now: Long) {
        val credit = pool[accountId]
        if (credit == null || now - credit.atMs > CREDIT_TTL_MS) {
            pool[accountId] = Credit(count, now)
        } else {
            credit.count += count
            credit.atMs = now
        }
    }

    companion object {
        private const val CREDIT_TTL_MS = 2 * 60 * 1000L
        private const val PLAY_TIMEOUT_MS = 20_000L
    }
}
