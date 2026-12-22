package com.pomocard.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pomocard.ai.AiClient
import com.pomocard.ai.AiError
import com.pomocard.ai.AiTarget
import com.pomocard.ai.SecretBox
import com.pomocard.ai.Trouble
import com.pomocard.ai.status
import com.pomocard.data.AiDao
import com.pomocard.data.AiService
import com.pomocard.data.ApiKey
import com.pomocard.data.KeyStatus
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private const val REST_AFTER_FAILED_TEST_MS = 60_000L

data class KeyForm(
    val service: AiService = AiService.Gemini,
    val label: String = "",
    val address: String = "",
    val secret: String = "",
    val model: String = "",
    val enabled: Boolean = true,
    /** Null until the service was asked for its models. */
    val models: List<String>? = null,
    val busy: String? = null,
    val problem: String? = null,
    /** True after a failed test, when the user may keep the key anyway. */
    val canSaveAnyway: Boolean = false,
) {
    // Never print the key, not even by accident in a log.
    override fun toString() = "KeyForm($service)"

    /** Suggested models first, then newer names before older ones, narrowed down by what is typed. */
    fun matches(limit: Int): List<String> {
        val typed = model.trim().takeIf { it !in models.orEmpty() }.orEmpty()
        return models.orEmpty().filter { typed.lowercase() in it.lowercase() }
            .sortedWith(compareByDescending<String> { id -> service.favourites.any { it in id.lowercase() } }.thenByDescending { it })
            .take(limit)
    }
}

/** Holds the form for one key. It lives here, not in saved screen state, so a typed key is never written to disk unlocked. */
class KeyEditorViewModel(
    private val dao: AiDao,
    private val box: SecretBox,
    private val client: AiClient,
    private val keyId: String?,
) : ViewModel() {
    private val _form = MutableStateFlow(KeyForm())
    val form: StateFlow<KeyForm> = _form.asStateFlow()

    private var existing: ApiKey? = null
    private var lastError: AiError? = null

    init {
        if (keyId != null) viewModelScope.launch { load(keyId) }
    }

    private suspend fun load(id: String) {
        val key = dao.keys().find { it.id == id } ?: return
        existing = key
        _form.value = KeyForm(key.service, key.label, key.baseUrl, model = key.model, enabled = key.enabled, problem = key.note)
    }

    fun edit(change: (KeyForm) -> KeyForm) = _form.update { change(it).copy(problem = null, canSaveAnyway = false) }

    fun pickService(service: AiService) = edit { it.copy(service = service, model = "", models = null) }

    fun findModels() = work("Getting the list of models") { form ->
        try {
            val models = client.models(target(form))
            _form.update { it.copy(models = models, problem = if (models.isEmpty()) NO_LIST else null) }
        } catch (error: AiError) {
            // Some services have no model list. The user can still type the name.
            val typeIt = error.trouble == Trouble.NoModel || error.trouble == Trouble.BadRequest
            _form.update { it.copy(models = if (typeIt) emptyList() else null, problem = if (typeIt) NO_LIST else error.reason) }
        }
    }

    fun testAndSave(onSaved: () -> Unit) = work("Testing the key") { form ->
        try {
            client.ask(target(form), form.model.trim(), "You check connections.", "Reply with the word OK.")
            store(form, null)
            onSaved()
        } catch (error: AiError) {
            lastError = error
            _form.update { it.copy(problem = error.reason, canSaveAnyway = true) }
        }
    }

    fun saveAnyway(onSaved: () -> Unit) = work("Saving") { form ->
        store(form, lastError)
        onSaved()
    }

    fun setEnabled(enabled: Boolean) {
        _form.update { it.copy(enabled = enabled) }
        val key = existing ?: return
        viewModelScope.launch { existing = key.copy(enabled = enabled).also { dao.setKeyEnabled(it.id, enabled, System.currentTimeMillis()) } }
    }

    fun delete(onDeleted: () -> Unit) {
        viewModelScope.launch {
            existing?.let { dao.deleteKey(it.id, System.currentTimeMillis()) }
            onDeleted()
        }
    }

    private fun work(label: String, action: suspend (KeyForm) -> Unit) {
        val form = _form.value
        if (form.busy != null) return
        val problem = problemWith(form)
        if (problem != null) {
            _form.update { it.copy(problem = problem) }
            return
        }
        _form.update { it.copy(busy = label, problem = null) }
        viewModelScope.launch {
            try {
                action(form)
            } finally {
                _form.update { it.copy(busy = null) }
            }
        }
    }

    private fun problemWith(form: KeyForm): String? = when {
        form.secret.isBlank() && existing == null -> "Paste your API key first."
        form.secret.trim().any { it.isWhitespace() || it.code !in 33..126 } -> "That doesn't look like an API key. Copy it again without spaces."
        form.service == AiService.Custom && cleanAddress(form.address) == null ->
            "Type the full web address of the service. It has to start with https://"
        // A saved key only ever goes to the service it was saved for.
        form.secret.isBlank() && existing?.let { it.baseUrl.toHttpUrlOrNull()?.host != address(form).toHttpUrlOrNull()?.host } == true ->
            "Paste the API key again for this new address."
        else -> null
    }

    private fun target(form: KeyForm): AiTarget {
        val saved = existing
        val secret = form.secret.trim().ifEmpty { saved?.let { box.unlock(it.secret) } }
            ?: throw AiError(Trouble.BadKey, "This key can't be unlocked on this device any more. Paste it again.")
        return AiTarget(form.service, address(form), secret)
    }

    private fun address(form: KeyForm) =
        if (form.service == AiService.Custom) checkNotNull(cleanAddress(form.address)) else form.service.baseUrl

    private suspend fun store(form: KeyForm, error: AiError?) {
        val saved = existing
        val status = error?.trouble?.status ?: KeyStatus.Ready
        dao.saveKey(
            ApiKey(
                id = saved?.id ?: UUID.randomUUID().toString(),
                service = form.service,
                label = form.label.trim().ifEmpty { form.service.label },
                baseUrl = address(form),
                model = form.model.trim(),
                secret = form.secret.trim().ifEmpty { null }?.let(box::lock) ?: checkNotNull(saved).secret,
                position = saved?.position ?: ((dao.keys().maxOfOrNull { it.position } ?: -1) + 1),
                enabled = form.enabled,
                status = status,
                restingUntil = if (status == KeyStatus.Resting) {
                    error?.retryAt ?: (System.currentTimeMillis() + REST_AFTER_FAILED_TEST_MS)
                } else {
                    null
                },
                note = error?.reason,
            ),
        )
    }

    companion object {
        private const val NO_LIST = "This service doesn't share a list of models. Type the model name yourself."

        /** The base address with https and no trailing parts, or null when it is not usable. */
        fun cleanAddress(typed: String): String? {
            val trimmed = typed.trim().trimEnd('/').removeSuffix("/chat/completions")
            val url = "$trimmed/".toHttpUrlOrNull() ?: return null
            return url.toString().takeIf { url.isHttps && url.username.isEmpty() && url.query == null }
        }
    }
}
