package com.pomocard.ai

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import org.json.JSONException
import org.json.JSONObject

enum class Trouble { Limit, NoCredit, BadKey, Refused, NoModel, Down, BadRequest }

/**
 * @param retryAt when the service said to come back, if it did.
 * @param rejected the service read the request and didn't accept what was in it.
 */
class AiError(val trouble: Trouble, val reason: String, val retryAt: Long? = null, val rejected: Boolean = false) : Exception(reason)

private val NO_CREDIT_CODES = setOf(
    "insufficient_quota", "credit_balance_exhausted", "organization_spend_limit_exceeded", "project_spend_limit_exceeded",
    "api_key_spend_limit_exceeded", "organization_usage_limit_exceeded", "enforced_spend_limit_reached", "billing_error",
)
private const val MAX_WAIT_S = 7L * 24 * 60 * 60
private val RETRY_DELAY = Regex("\"retryDelay\"\\s*:\\s*\"(\\d+)(?:\\.\\d+)?s\"")
private const val MAX_REASON = 200

/** Turns a failed reply into one of our troubles. The rules are in section 3.4 of plan.md. */
internal fun readError(code: Int, header: (String) -> String?, body: String, now: Long): AiError {
    val error = errorObject(body)
    val reason = (error?.optString("message").orEmpty().ifBlank { "The service answered with error $code." })
        .replace(Regex("\\s+"), " ").take(MAX_REASON)
    val codes = listOfNotNull(
        error?.optString("code"), error?.optString("type"), error?.optJSONObject("details")?.optString("error_code"),
    )
    val says = reason.lowercase()
    val trouble = when {
        code == 402 || codes.any { it in NO_CREDIT_CODES } || "credit balance" in says -> Trouble.NoCredit
        code == 401 || (code == 400 && "api key" in says) -> Trouble.BadKey
        code == 429 -> Trouble.Limit
        code == 403 -> Trouble.Refused
        code == 404 -> Trouble.NoModel
        code >= 500 || code == 408 || code == 409 -> Trouble.Down
        else -> Trouble.BadRequest
    }
    return AiError(trouble, reason, retryAt(header, body, now), rejected = trouble == Trouble.BadRequest && code in setOf(400, 422))
}

/** Handles `{"error": {...}}`, Gemini's `[{"error": {...}}]`, and `{"error": "text"}`. */
internal fun errorObject(body: String): JSONObject? = try {
    val json = JSONObject(body.trim().removePrefix("[").removeSuffix("]"))
    json.optJSONObject("error") ?: json.optString("error").ifBlank { json.optString("detail") }
        .takeIf(String::isNotBlank)?.let { JSONObject().put("message", it) }
} catch (_: JSONException) {
    null
}

private fun retryAt(header: (String) -> String?, body: String, now: Long): Long? {
    header("retry-after")?.trim()?.let { value ->
        value.toLongOrNull()?.let { return now + it.coerceIn(0, MAX_WAIT_S) * 1000 }
        try {
            return ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
        } catch (_: DateTimeParseException) {
            // Not a date either: fall through to the other hints.
        }
    }
    header("x-ratelimit-reset")?.toLongOrNull()?.takeIf { it > now }?.let { return it }
    // Gemini's daily limits start again at midnight Pacific time, whatever short delay it suggests.
    if ("PerDay" in body) {
        val pacific = ZoneId.of("America/Los_Angeles")
        return Instant.ofEpochMilli(now).atZone(pacific).toLocalDate().plusDays(1).atStartOfDay(pacific).toInstant().toEpochMilli()
    }
    return RETRY_DELAY.find(body)?.let { now + (it.groupValues[1].toLongOrNull() ?: MAX_WAIT_S).coerceAtMost(MAX_WAIT_S) * 1000 }
}
