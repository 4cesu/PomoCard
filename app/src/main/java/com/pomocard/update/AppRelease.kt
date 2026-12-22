package com.pomocard.update

import org.json.JSONObject

/** A published version of the app. @param sha256 the file's fingerprint, when GitHub gives one. */
data class AppRelease(val version: String, val notes: String, val url: String, val size: Long, val sha256: String?)

private const val MAX_NOTES = 3_000

/** Reads GitHub's description of a release, or returns null when it has no app file. */
internal fun readRelease(json: JSONObject): AppRelease? {
    val files = json.getJSONArray("assets")
    val file = (0 until files.length()).map(files::getJSONObject).find { it.getString("name").endsWith(".apk") } ?: return null
    return AppRelease(
        version = json.getString("tag_name").removePrefix("v"),
        notes = plainNotes(if (json.isNull("body")) "" else json.optString("body")),
        url = file.getString("browser_download_url"),
        size = file.getLong("size"),
        sha256 = if (file.isNull("digest")) null else file.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:"),
    )
}

/** Turns GitHub's formatting into plain text. */
internal fun plainNotes(text: String) = text.lines()
    .joinToString("\n") { it.trimEnd().replace(Regex("^#+ "), "").replace(Regex("^[-*] "), "•  ").replace("**", "").replace("`", "") }
    .trim().take(MAX_NOTES)

/** Compares versions number by number, so 0.1.10 is newer than 0.1.9. */
internal fun isNewer(version: String, than: String): Boolean {
    val (a, b) = listOf(version, than).map { text -> text.split('.').map { it.toIntOrNull() ?: return false } }
    val at = (0 until maxOf(a.size, b.size)).firstOrNull { a.getOrElse(it) { 0 } != b.getOrElse(it) { 0 } } ?: return false
    return a.getOrElse(at) { 0 } > b.getOrElse(at) { 0 }
}
