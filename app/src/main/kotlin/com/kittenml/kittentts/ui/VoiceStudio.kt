package com.kittenml.kittentts.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kittenml.kittentts.ReaderPrefs
import com.kittenml.kittentts.TtsRuntime
import com.kittenml.kittentts.VoicePreview
import com.kittenml.kittentts.core.CustomVoice
import com.kittenml.kittentts.core.Gender
import com.kittenml.kittentts.core.KokoroVoices
import com.kittenml.kittentts.core.VoiceMix
import com.kittenml.kittentts.core.VoicePart
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val SAMPLE = "The old lantern flickered, and somebody whispered my name in the dark."

internal suspend fun audition(voice: String) {
    try {
        VoicePreview.play(TtsRuntime.synthesize(SAMPLE, voice, ReaderPrefs.speed.value))
    } catch (_: Exception) {
        // The engine may still be loading; ignore.
    }
}

/** A list of voices to choose from, with a ▶ button next to each to hear it. */
@Composable
fun VoicePickerDialog(
    title: String,
    voices: List<String>,
    selected: String?,
    autoLabel: String?,
    onPick: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            LazyColumn {
                if (autoLabel != null) {
                    item {
                        Row(Modifier.fillMaxWidth().clickable { onPick(null) }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = selected == null, onClick = { onPick(null) })
                            Text(autoLabel, Modifier.weight(1f))
                        }
                        HorizontalDivider()
                    }
                }
                items(voices) { v ->
                    Row(Modifier.fillMaxWidth().clickable { onPick(v) }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = v == selected, onClick = { onPick(v) })
                        Text(TtsRuntime.displayName(v), Modifier.weight(1f))
                        TextButton(onClick = { scope.launch { audition(v) } }) { Text("▶ Hear") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { VoicePreview.stop(); onDismiss() }) { Text("Close") } },
    )
}

/** Design your own voices by mixing the built-in ones. */
@Composable
fun VoiceStudioDialog(onDismiss: () -> Unit) {
    val customs by TtsRuntime.customVoices.collectAsState()
    val busy by TtsRuntime.busy.collectAsState()
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<CustomVoice?>(null) }
    var editingIndex by remember { mutableStateOf(-1) }
    val maxVoices = 24

    val current = editing
    if (current != null) {
        VoiceEditor(
            initial = current,
            others = customs.filterIndexed { i, _ -> i != editingIndex }.map { it.name.lowercase() },
            busy = busy,
            onCancel = { editing = null },
            onSave = { saved ->
                val list = customs.toMutableList()
                if (editingIndex in list.indices) list[editingIndex] = saved else list.add(saved)
                editing = null
                scope.launch {
                    TtsRuntime.applyCustomVoices(list)
                    audition(saved.id)
                }
            },
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Voice Studio") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "Make your own voices by mixing the built-in ones (for example 60% Heart + 40% Emma) and shifting the pitch. " +
                        "They appear in every voice list, and you can give one to a character.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
                if (customs.isEmpty()) Text("No custom voices yet.", Modifier.padding(vertical = 12.dp))
                customs.forEachIndexed { i, v ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        Text(v.name, style = MaterialTheme.typography.titleSmall)
                        Text(summary(v), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = { scope.launch { audition(v.id) } }) { Text("▶ Hear") }
                            TextButton(onClick = { editing = v; editingIndex = i }) { Text("Edit") }
                            TextButton(onClick = {
                                val list = customs.toMutableList().also { it.removeAt(i) }
                                scope.launch { TtsRuntime.applyCustomVoices(list) }
                            }) { Text("Delete") }
                        }
                    }
                    HorizontalDivider()
                }
                TextButton(
                    enabled = !busy && customs.size < maxVoices,
                    onClick = {
                        editingIndex = -1
                        editing = CustomVoice(
                            name = "", gender = Gender.FEMALE,
                            parts = listOf(VoicePart("af_heart", 0.6f), VoicePart("bf_emma", 0.4f)),
                            pitch = 1.0f,
                        )
                    },
                ) { Text("+ New voice") }
            }
        },
        confirmButton = { TextButton(onClick = { VoicePreview.stop(); onDismiss() }) { Text("Done") } },
    )
}

private fun summary(v: CustomVoice): String {
    val total = v.parts.sumOf { it.weight.toDouble() }.coerceAtLeast(0.0001)
    val mix = v.parts.joinToString(" + ") { p ->
        "${((p.weight / total) * 100).roundToInt()}% ${KokoroVoices.label(p.base).substringBefore(" (")}"
    }
    val pitch = if (v.pitch == 1.0f) "" else " · pitch ${"%.2f".format(v.pitch)}"
    return mix + pitch
}

@Composable
private fun VoiceEditor(
    initial: CustomVoice,
    others: List<String>,
    busy: Boolean,
    onCancel: () -> Unit,
    onSave: (CustomVoice) -> Unit,
) {
    var name by remember { mutableStateOf(initial.name) }
    var gender by remember { mutableStateOf(initial.gender) }
    var parts by remember { mutableStateOf(initial.parts) }
    var pitch by remember { mutableStateOf(initial.pitch) }
    var pickIndex by remember { mutableStateOf(-1) }

    val trimmed = name.trim()
    val problem = when {
        trimmed.isEmpty() -> "Give the voice a name."
        trimmed.lowercase() in others -> "You already have a voice with that name."
        else -> null
    }

    if (pickIndex >= 0) {
        VoicePickerDialog(
            title = "Choose a voice to mix in",
            voices = KokoroVoices.ENGLISH,
            selected = parts.getOrNull(pickIndex)?.base,
            autoLabel = null,
            onPick = { v ->
                if (v != null) parts = parts.toMutableList().also { it[pickIndex] = VoicePart(v, it[pickIndex].weight) }
                pickIndex = -1
            },
            onDismiss = { pickIndex = -1 },
        )
    }

    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(if (initial.name.isEmpty()) "New voice" else "Edit voice") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(24) }, singleLine = true,
                    label = { Text("Name") }, modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = {
                    gender = when (gender) { Gender.FEMALE -> Gender.MALE; Gender.MALE -> Gender.UNKNOWN; Gender.UNKNOWN -> Gender.FEMALE }
                }) { Text("Counts as: ${gender.name.lowercase()} (tap to change)") }
                Text("Mix", style = MaterialTheme.typography.labelLarge)
                val total = parts.sumOf { it.weight.toDouble() }.coerceAtLeast(0.0001)
                parts.forEachIndexed { i, p ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { pickIndex = i }, modifier = Modifier.weight(1f)) {
                                Text("${((p.weight / total) * 100).roundToInt()}%  ${TtsRuntime.displayName(p.base)}")
                            }
                            if (parts.size > 1) TextButton(onClick = { parts = parts.toMutableList().also { it.removeAt(i) } }) { Text("Remove") }
                        }
                        Slider(
                            value = p.weight,
                            onValueChange = { w -> parts = parts.toMutableList().also { it[i] = VoicePart(p.base, w) } },
                            valueRange = 0.05f..1f,
                        )
                    }
                }
                if (parts.size < 3) {
                    TextButton(onClick = { parts = parts + VoicePart("am_adam", 0.3f) }) { Text("+ Add another voice to the mix") }
                }
                Text("Pitch: ${"%.2f".format(pitch)}  (lower = deeper, higher = lighter)", style = MaterialTheme.typography.labelLarge)
                Slider(value = pitch, onValueChange = { pitch = (it * 20).roundToInt() / 20f }, valueRange = 0.8f..1.25f)
                if (problem != null) Text(problem, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
            }
        },
        confirmButton = {
            TextButton(
                enabled = problem == null && !busy,
                onClick = { onSave(CustomVoice(trimmed, gender, parts, pitch.coerceIn(0.8f, 1.25f))) },
            ) { Text("Save & hear it") }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}
