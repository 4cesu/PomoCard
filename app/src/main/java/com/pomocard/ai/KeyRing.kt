package com.pomocard.ai

import android.util.Log
import com.pomocard.data.AiDao
import com.pomocard.data.AiService
import com.pomocard.data.ApiKey
import com.pomocard.data.KeyStatus
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val FIRST_REST_MS = 60_000L
private const val LONGEST_REST_MS = 3_600_000L
private const val MAX_DOUBLINGS = 6

/** What a problem means for the key it happened to. */
val Trouble.status
    get() = when (this) {
        Trouble.Limit, Trouble.Down -> KeyStatus.Resting
        Trouble.NoCredit -> KeyStatus.OutOfCredit
        Trouble.BadKey -> KeyStatus.Invalid
        Trouble.NoModel -> KeyStatus.PickModel
        Trouble.Refused, Trouble.BadRequest -> KeyStatus.Ready
    }

/** No key can answer right now. @param nextAt when the first resting key is ready again, if any is resting. */
class NoKeysLeft(val nextAt: Long?, message: String) : Exception(message)

/** The request itself is the problem, so trying more keys won't help. */
class RequestRefused(message: String) : Exception(message)

/** What one job has learned about its keys: which to skip, and which services refused the request. */
class JobMemory {
    // Several requests of one job use this at the same time.
    internal val skipped: MutableSet<String> = ConcurrentHashMap.newKeySet()
    internal val refusedBy: MutableSet<Pair<AiService, String>> = ConcurrentHashMap.newKeySet()

    @Volatile
    internal var lastProblem = ""
}

/** The question being answered right now: which key was asked, and when. */
data class Asking(val label: String, val since: Long, val secondTry: Boolean = false)

/** Uses the first ready key and moves to the next when one fails. */
class KeyRing(
    private val dao: AiDao,
    private val box: SecretBox,
    private val client: AiClient,
    private val now: () -> Long = System::currentTimeMillis,
    private val retryDelayMs: Long = 2_000,
) {
    private val open = mutableListOf<Asking>()
    private val _asking = MutableStateFlow<Asking?>(null)

    /** The request that has been waiting longest, or null when no AI is being waited for. */
    val asking: StateFlow<Asking?> = _asking.asStateFlow()

    suspend fun ask(system: String, user: String, memory: JobMemory): String {
        while (true) {
            val usable = dao.keys().filter { it.enabled && it.id !in memory.skipped }
            val key = usable.firstOrNull { it.isReady(now()) } ?: throw nothingLeft(usable, memory)
            try {
                val answer = askWith(key, system, user)
                if (key.status != KeyStatus.Ready || key.strikes > 0 || key.note != null) setStatus(key, KeyStatus.Ready)
                return answer
            } catch (error: AiError) {
                memory.lastProblem = "${key.label}: ${error.reason}"
                record(key, error)
                if (error.trouble == Trouble.Refused || error.trouble == Trouble.BadRequest) memory.skipped += key.id
                if (error.trouble == Trouble.BadRequest) {
                    memory.refusedBy += key.service to key.baseUrl
                    if (memory.refusedBy.size > 1) throw RequestRefused(memory.lastProblem)
                }
            }
        }
    }

    private suspend fun askWith(key: ApiKey, system: String, user: String): String {
        val secret = box.unlock(key.secret)
            ?: throw AiError(Trouble.BadKey, "This key can't be unlocked on this device any more. Delete it and add it again.")
        val target = AiTarget(key.service, key.baseUrl, secret)
        return try {
            waiting(Asking(key.label, now())) { client.ask(target, key.model, system, user) }
        } catch (error: AiError) {
            if (error.trouble != Trouble.Down) throw error
            Log.w("Pomocard", "${key.service} didn't answer, trying once more", error)
            delay(retryDelayMs)
            waiting(Asking(key.label, now(), secondTry = true)) { client.ask(target, key.model, system, user) }
        }
    }

    private suspend fun waiting(asking: Asking, ask: suspend () -> String): String {
        show { open += asking }
        return try {
            ask()
        } finally {
            show { open -= asking }
        }
    }

    private fun show(change: () -> Unit) = synchronized(open) {
        change()
        _asking.value = open.firstOrNull()
    }

    /** True when the key that is next in line ran into a limit last time, so it shouldn't get several requests at once. */
    suspend fun nextIsLimited() = (dao.keys().firstOrNull { it.isReady(now()) }?.strikes ?: 0) > 0

    private suspend fun record(key: ApiKey, error: AiError) {
        val status = error.trouble.status
        if (status != KeyStatus.Resting) return setStatus(key, status, error.reason)
        val rest = (FIRST_REST_MS shl key.strikes.coerceAtMost(MAX_DOUBLINGS)).coerceAtMost(LONGEST_REST_MS)
        val until = error.retryAt?.coerceAtLeast(now() + 1_000) ?: (now() + rest)
        dao.setKeyStatus(key.id, status, until, key.strikes + 1, error.reason)
    }

    private suspend fun setStatus(key: ApiKey, status: KeyStatus, note: String? = null) =
        dao.setKeyStatus(key.id, status, null, 0, note)

    private fun nothingLeft(usable: List<ApiKey>, memory: JobMemory): Exception {
        val nextAt = usable.filter { it.status == KeyStatus.Resting }.mapNotNull { it.restingUntil }.minOrNull()
        if (nextAt == null && memory.refusedBy.isNotEmpty()) return RequestRefused(memory.lastProblem)
        val start = if (nextAt != null) "All your AI keys are resting." else "None of your AI keys can be used right now."
        return NoKeysLeft(nextAt, if (memory.lastProblem.isEmpty()) start else "$start ${memory.lastProblem}")
    }
}
