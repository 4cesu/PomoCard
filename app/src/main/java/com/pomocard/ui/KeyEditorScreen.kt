package com.pomocard.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pomocard.data.AiService

private const val MODELS_SHOWN = 8

@Composable
fun KeyEditorScreen(vm: KeyEditorViewModel, isNew: Boolean, onClose: () -> Unit) {
    val form by vm.form.collectAsStateWithLifecycle()
    var deleting by rememberSaveable { mutableStateOf(false) }
    FormPage(spacing = 14) {
        ScreenTitle(if (isNew) "Add a key" else "Edit key", onBack = onClose) {
            if (!isNew) ActionIcon(Icons.Delete, "Delete key") { deleting = true }
        }
        if (isNew) {
            Chips(AiService.entries, { it.label }, { it == form.service }, vm::pickService)
        } else {
            EnabledRow(form.enabled, vm::setEnabled)
        }
        if (form.service == AiService.Custom) {
            PlainField(form.address, { new -> vm.edit { it.copy(address = new, models = null) } }, "Web address", "Works with services that copy OpenAI's format. Example: https://api.example.com/v1")
        }
        OutlinedTextField(
            form.secret,
            { new -> vm.edit { it.copy(secret = new) } },
            Modifier.fillMaxWidth(),
            label = { Text(if (isNew) "API key" else "New API key (optional)") },
            supportingText = { Text(if (isNew) "Copy it from the service's website and paste it here" else "Leave empty to keep the saved one", style = MaterialTheme.typography.bodySmall) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
        )
        PlainField(form.label, { new -> vm.edit { it.copy(label = new) } }, "Name (optional)", "Helps when you have several keys")
        if (form.models != null || form.model.isNotEmpty()) {
            PlainField(form.model, { new -> vm.edit { it.copy(model = new) } }, "Model", if (form.models.isNullOrEmpty()) null else if (form.recommended != null) "Not sure? Pick the recommended one." else "Pick one below, or type to search")
        }
        if (form.models != null) ModelList(form) { id -> vm.edit { it.copy(model = id, models = null) } }

        StatusLine(form.busy?.let { "$it…" } ?: form.problem, isError = form.busy == null)
        val ready = form.busy == null
        if (form.model.isBlank()) {
            MainButton("Choose a model", vm::findModels, enabled = ready && form.models == null)
        } else {
            MainButton("Test and save", { vm.testAndSave(onClose) }, enabled = ready)
            if (form.canSaveAnyway) SecondButton("Save without a working test", { vm.saveAnyway(onClose) })
            if (form.models == null) SecondButton("Choose another model", vm::findModels)
        }
    }
    if (deleting) {
        ConfirmDialog("Delete this key?", "Pomocard will forget it. The key itself keeps working on the service's website.", "Delete key", { deleting = false; vm.delete(onClose) }, { deleting = false })
    }
}

@Composable
private fun EnabledRow(enabled: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(enabled, role = Role.Switch, onValueChange = onChange).heightIn(min = 56.dp),
    Arrangement.SpaceBetween,
    Alignment.CenterVertically,
) {
    Text("Use this key", style = MaterialTheme.typography.titleMedium)
    Switch(enabled, null)
}

@Composable
private fun ModelList(form: KeyForm, onPick: (String) -> Unit) {
    val shown = form.matches(MODELS_SHOWN)
    val recommended = form.recommended
    Column(Modifier.selectableGroup()) {
        shown.forEach { id ->
            Row(
                Modifier.fillMaxWidth().selectable(id == form.model, role = Role.RadioButton) { onPick(id) }.heightIn(min = 52.dp).padding(vertical = 8.dp),
                Arrangement.SpaceBetween,
                Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(id, style = MaterialTheme.typography.bodyLarge)
                    if (id == recommended) Text("Recommended. Quick, and plenty for flashcards.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
                if (id == form.model) Icon(Icons.Check, null, tint = MaterialTheme.colorScheme.primary)
            }
            HorizontalDivider()
        }
        val hidden = form.models.orEmpty().size - shown.size
        if (hidden > 0) SoftText("${plural(hidden, "more model")}. Type to search.", Modifier.padding(top = 10.dp), small = true)
    }
}

@Composable
private fun PlainField(value: String, onChange: (String) -> Unit, label: String, help: String?) = OutlinedTextField(
    value,
    onChange,
    Modifier.fillMaxWidth(),
    label = { Text(label) },
    supportingText = help?.let { { Text(it, style = MaterialTheme.typography.bodySmall) } },
    singleLine = true,
    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
)
