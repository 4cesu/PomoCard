package com.pomocard.ai

import com.pomocard.data.AiService
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Where a request goes, with the unlocked key. */
class AiTarget(val service: AiService, val baseUrl: String, val secret: String) {
    // Never print the key, not even by accident in a log.
    override fun toString() = "AiTarget($service)"
}

/** After this long without a full answer, the service counts as down. */
const val ANSWER_LIMIT_MINUTES = 5L

/** Talks to AI services: Claude in its own format, all others in OpenAI's. */
class AiClient(private val http: OkHttpClient = defaultHttp, private val now: () -> Long = System::currentTimeMillis) {
    private val accepted = ConcurrentHashMap<String, Int>()

    suspend fun models(target: AiTarget): List<String> {
        val path = if (target.service == AiService.Claude) "models?limit=1000" else "models"
        val data = send(target, path, null).optJSONArray("data") ?: throw unreadable()
        return List(data.length()) { data.optJSONObject(it)?.optString("id").orEmpty().removePrefix("models/") }
            .filter { it.isNotEmpty() && canWriteCards(it.lowercase()) }
            .distinct()
    }

    suspend fun ask(target: AiTarget, model: String, system: String, user: String): String {
        val message = JSONObject().put("role", "user").put("content", user)
        if (target.service == AiService.Claude) {
            val body = JSONObject().put("model", model)
            body.put("max_tokens", CLAUDE_MAX_TOKENS).put("system", system).put("messages", JSONArray().put(message))
            return joinText(send(target, "messages", body).optJSONArray("content") ?: throw unreadable())
        }
        val instructions = JSONObject().put("role", "system").put("content", system)
        val messages = JSONArray().put(instructions).put(message)
        val reply = sendThinkingLess(target, model) { JSONObject().put("model", model).put("messages", messages) }
            .optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message") ?: throw unreadable()
        return reply.optJSONArray("content")?.let(::joinText)
            ?: if (reply.isNull("content")) "" else reply.optString("content")
    }

    /**
     * Long thinking makes cards slow and hardly better, so it is turned down where the service allows it.
     * Models that refuse the setting are asked again without it, and that is remembered while the app is open.
     */
    private suspend fun sendThinkingLess(target: AiTarget, model: String, body: () -> JSONObject): JSONObject {
        val settings = when (target.service) {
            AiService.Gemini, AiService.OpenAi -> listOf("reasoning_effort" to "low")
            AiService.OpenRouter -> listOf("none", "low").map { "reasoning" to JSONObject().put("effort", it) }
            else -> emptyList()
        }
        val id = target.baseUrl + model
        var at = accepted[id] ?: 0
        while (true) {
            try {
                val request = body().apply { settings.getOrNull(at)?.let { (name, value) -> put(name, value) } }
                return send(target, "chat/completions", request).also { accepted[id] = at }
            } catch (e: AiError) {
                if (!e.rejected || at >= settings.size) throw e
                at++
            }
        }
    }

    private fun canWriteCards(id: String) = NOT_FOR_TEXT.none { it in id } && !OTHER_OPENAI_ENDPOINT.containsMatchIn(id)

    private fun joinText(blocks: JSONArray) = (0 until blocks.length()).mapNotNull(blocks::optJSONObject)
        .filter { it.optString("type") == "text" }.joinToString("") { it.optString("text") }

    private suspend fun send(target: AiTarget, path: String, body: JSONObject?): JSONObject {
        val url = (target.baseUrl.trimEnd('/') + "/" + path).toHttpUrlOrNull()
            ?: throw AiError(Trouble.BadRequest, "The service address is not valid.")
        val request = Request.Builder().url(url).apply {
            if (target.service == AiService.Claude) {
                header("x-api-key", target.secret).header("anthropic-version", "2023-06-01")
            } else {
                header("Authorization", "Bearer ${target.secret}")
            }
            if (body != null) post(body.toString().toRequestBody(JSON))
        }.build()
        try {
            return http.newCall(request).await().use { withContext(Dispatchers.IO) { read(it) } }
        } catch (e: IOException) {
            throw AiError(Trouble.Down, "Couldn't reach the service. Check your internet connection.").apply { initCause(e) }
        }
    }

    private fun read(response: Response): JSONObject {
        val text = response.body.source().run {
            if (request(MAX_REPLY_BYTES)) throw unreadable()
            buffer.readUtf8()
        }
        if (!response.isSuccessful) throw readError(response.code, { response.header(it) }, text, now())
        val json = try {
            JSONObject(text)
        } catch (_: JSONException) {
            throw unreadable()
        }
        // Some services report a failure inside a "success" reply.
        val inner = json.optJSONObject("error") ?: json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("error")
        if (inner != null) {
            val wrapped = JSONObject().put("error", inner).toString()
            throw readError(inner.optInt("code", 500), { response.header(it) }, wrapped, now())
        }
        return json
    }

    private fun unreadable() = AiError(Trouble.Down, "The service sent a reply Pomocard couldn't read.")

    companion object {
        private const val CLAUDE_MAX_TOKENS = 16_000
        private const val MAX_REPLY_BYTES = 8L * 1024 * 1024
        private val JSON = "application/json".toMediaType()
        private val NOT_FOR_TEXT = listOf(
            "embed", "tts", "whisper", "dall-e", "image", "imagen", "veo", "audio", "moderation", "rerank",
            "transcribe", "realtime", "sora", "guard", "speech", "lyria", "reward",
            ":batch", "-live", "gemini-omni", "nano-banana", "genie", "decision", "decider", "robotics", "computer-use",
            "deep-research", "antigravity", "nemoretriever", "nvclip", "detector", "translate", "gliner", "cosmos-reason",
            "ising-", "starcoder", "toolcall",
        )

        /** OpenAI answers these somewhere else than in chat. Other services pass their own versions on, so only bare names count. */
        private val OTHER_OPENAI_ENDPOINT = Regex("^(gpt|o\\d).*(-pro|codex|instruct)|^(davinci|babbage)")

        // Redirects are off so a key can never be passed on to another address.
        private val defaultHttp = OkHttpClient.Builder()
            .followRedirects(false)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            // Some services drip blanks while they think, so silence alone doesn't show that one is stuck.
            .callTimeout(ANSWER_LIMIT_MINUTES, TimeUnit.MINUTES)
            .build()
    }
}

/** Waits for the answer without blocking a thread. */
internal suspend fun Call.await(): Response = suspendCancellableCoroutine { waiting ->
    waiting.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = waiting.resumeWithException(e)
        override fun onResponse(call: Call, response: Response) = waiting.resume(response) { _, late, _ -> late.close() }
    })
}
