package com.pomocard.cloud

import com.pomocard.data.AiService
import com.pomocard.data.ApiKey
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

private const val MAX_CHARS = 2_000

/** @param secret the unlocked key, or empty for a deleted one. */
internal fun write(key: ApiKey, secret: String): JSONObject = JSONObject()
    .put("id", key.id).put("service", key.service.name).put("label", key.label).put("baseUrl", key.baseUrl)
    .put("model", key.model).put("secret", secret).put("position", key.position).put("enabled", key.enabled)

/** Reads a key from the account and locks it for this device. */
internal fun readKey(item: CloudItem, lock: (String) -> String): ApiKey {
    fun text(name: String) = item.data.getString(name).also { require(it.length <= MAX_CHARS) { name } }
    val service = AiService.valueOf(text("service"))
    // Known services always use the address built into the app, and others must be encrypted on the way.
    val address = if (service == AiService.Custom) text("baseUrl") else service.baseUrl
    require(address.toHttpUrlOrNull()?.isHttps == true) { "baseUrl" }
    val secret = text("secret")
    // Anything else can't be sent as a key and would crash the request.
    require(item.deleted || (secret.isNotEmpty() && secret.all { it.code in 33..126 })) { "secret" }
    return ApiKey(
        id = item.id, service = service, label = text("label"), baseUrl = address, model = text("model"),
        secret = if (item.deleted) "" else lock(secret), position = item.data.getInt("position"),
        enabled = item.data.getBoolean("enabled"), updatedAt = item.updatedAt, deleted = item.deleted,
    )
}
