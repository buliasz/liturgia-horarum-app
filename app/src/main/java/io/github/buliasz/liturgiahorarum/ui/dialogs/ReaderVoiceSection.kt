// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.ui.dialogs

import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.buliasz.liturgiahorarum.R
import io.github.buliasz.liturgiahorarum.readerVoices
import io.github.buliasz.liturgiahorarum.shared.ReaderVoice
import io.github.buliasz.liturgiahorarum.shared.SharedSettings
import io.github.buliasz.liturgiahorarum.useReaderVoice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/** The voice that reads the prayers, chosen separately for every [language] of the texts. */
@Composable
fun ReaderVoiceSection(settings: SharedSettings, language: String) {
    val context = LocalContext.current
    val locale = remember(language) { Locale.forLanguageTag(language) }
    var chosen by remember(language) { mutableStateOf(settings.getReaderVoice(language)) }
    var showingPicker by remember { mutableStateOf(false) }

    var engine by remember { mutableStateOf<TextToSpeech?>(null) }
    var engineReady by remember { mutableStateOf(false) }
    /** Null until the engine has listed them. */
    var voices by remember(language) { mutableStateOf<List<Voice>?>(null) }

    DisposableEffect(Unit) {
        val created = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) engineReady = true else voices = emptyList()
        }
        engine = created
        onDispose { created.shutdown() }
    }
    LaunchedEffect(engine, engineReady, language) {
        val ready = engine?.takeIf { engineReady } ?: return@LaunchedEffect
        voices = withContext(Dispatchers.IO) { ready.readerVoices(locale) }
    }

    val defaultLabel = stringResource(R.string.reader_voice_default)
    val installed = voices.orEmpty()
    val severalRegions = installed.distinctBy { it.locale.country }.size > 1
    // The engines give the voices technical names only, so they are numbered.
    val labels = installed.mapIndexed { index, voice ->
        val number = stringResource(R.string.reader_voice_number, index + 1)
        val region = voice.locale.getDisplayCountry(Locale.getDefault())
        if (severalRegions && region.isNotEmpty()) "$number ($region)" else number
    }
    val chosenIndex = installed.indexOfFirst { it.name == chosen }

    SettingsSectionHeader(title = stringResource(R.string.settings_section_reader))
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth()
    ) {
        SettingsClickableRow(
            title = stringResource(R.string.reader_voice),
            value = when {
                chosen != null && voices == null -> ""
                else -> labels.getOrNull(chosenIndex) ?: defaultLabel
            },
            onClick = { showingPicker = true }
        )
    }

    if (showingPicker) {
        fun close() {
            engine?.stop()
            showingPicker = false
        }

        AlertDialog(
            onDismissRequest = ::close,
            confirmButton = { TextButton(onClick = ::close) { Text(stringResource(R.string.ok)) } },
            title = { Text(stringResource(R.string.reader_voice)) },
            text = {
                Column {
                    LazyColumn(modifier = Modifier.weight(1f, fill = false).selectableGroup()) {
                        itemsIndexed(listOf(defaultLabel) + labels) { index, label ->
                            val name = installed.getOrNull(index - 1)?.name
                            ReaderVoiceRow(
                                label = label,
                                selected = index == chosenIndex + 1,
                                canListen = engineReady,
                                onSelect = {
                                    chosen = name
                                    settings.setReaderVoice(language, name)
                                },
                                onListen = {
                                    engine?.run {
                                        useReaderVoice(locale, name)
                                        speak(ReaderVoice.sample(language), TextToSpeech.QUEUE_FLUSH, null, "voice-sample")
                                    }
                                }
                            )
                        }
                    }
                    Text(
                        text = stringResource(
                            if (voices?.isEmpty() == true) R.string.reader_voice_none else R.string.reader_voice_hint,
                            locale.getDisplayLanguage(Locale.getDefault())
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp)
                    )
                }
            }
        )
    }
}

@Composable
private fun ReaderVoiceRow(
    label: String,
    selected: Boolean,
    canListen: Boolean,
    onSelect: () -> Unit,
    onListen: () -> Unit
) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RadioButton(selected = selected, onClick = null)
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(start = 12.dp)
            )
        }
        TextButton(onClick = onListen, enabled = canListen) {
            Text(stringResource(R.string.reader_voice_listen))
        }
    }
}
