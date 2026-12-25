// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.ui.dialogs

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForwardIos
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.res.stringResource
import io.github.buliasz.liturgiahorarum.R
import io.github.buliasz.liturgiahorarum.shared.PlaceChoice
import io.github.buliasz.liturgiahorarum.shared.SharedSettings
import io.github.buliasz.liturgiahorarum.ui.components.FullScreenDialogWindow
import io.github.buliasz.liturgiahorarum.ui.components.fitFullScreenDialogWindow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsDialog(
    settings: SharedSettings,
    dioceseChoices: List<PlaceChoice>,
    congregationChoices: List<PlaceChoice>,
    textSourceName: String,
    /** The texts have Commons of the saints: only then a memorial has texts to choose from. */
    hasCommons: Boolean,
    /** Language of the texts, for the voice of the reader. */
    contentLanguage: String,
    onOpenSources: () -> Unit,
    onThemeChange: (Int) -> Unit,
    onFontChange: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    var diocese by remember { mutableStateOf(settings.diocese) }
    var congregation by remember { mutableStateOf(settings.congregation) }
    var isMoreDetailed by remember { mutableStateOf(settings.isMoreDetailed) }
    var preferCommonTexts by remember { mutableStateOf(settings.preferCommonTexts) }
    var appTheme by remember { mutableStateOf(settings.appTheme) }
    var appFont by remember { mutableStateOf(settings.appFont) }

    var showingDiocesePicker by remember { mutableStateOf(false) }
    var showingCongregationPicker by remember { mutableStateOf(false) }
    var showingFontPicker by remember { mutableStateOf(false) }
    var showingMemorialTextsPicker by remember { mutableStateOf(false) }
    val memorialTexts = listOf(stringResource(R.string.memorial_texts_commons), stringResource(R.string.memorial_texts_weekday))
    val memorialTextsChoice = memorialTexts[if (preferCommonTexts) 0 else 1]

    val dioceseList = remember { dioceseChoices.map { it.name } }
    val congregationList = remember { congregationChoices.map { it.name } }
    fun dioceseName(id: String) = dioceseChoices.firstOrNull { it.id == id }?.name ?: id
    fun congregationName(id: String) = congregationChoices.firstOrNull { it.id == id }?.name ?: id

    val fontList = remember { settings.fontList.toList() }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        FullScreenDialogWindow()
        Scaffold(
            modifier = Modifier.fitFullScreenDialogWindow(),
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = stringResource(R.string.settings),
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                        )
                    },
                    actions = {
                        TextButton(onClick = onDismiss) {
                            Text(
                                text = stringResource(R.string.ok),
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                )
            },
            containerColor = MaterialTheme.colorScheme.background
        ) { paddingValues ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                item {
                    SettingsSectionHeader(title = stringResource(R.string.settings_section_texts))
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        SettingsClickableRow(
                            title = stringResource(R.string.settings_text_source),
                            value = textSourceName,
                            onClick = onOpenSources
                        )
                    }
                    Spacer(modifier = Modifier.height(20.dp))
                }

                // Section: Region i Zakon
                item {
                    SettingsSectionHeader(title = stringResource(R.string.settings_section_region))
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column {
                            SettingsClickableRow(
                                title = stringResource(R.string.settings_diocese),
                                value = dioceseName(diocese),
                                onClick = { showingDiocesePicker = true }
                            )
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 16.dp),
                                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.15f)
                            )
                            SettingsClickableRow(
                                title = stringResource(R.string.settings_congregation),
                                value = congregationName(congregation),
                                onClick = { showingCongregationPicker = true }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(20.dp))
                }

                // Section: Teksty liturgiczne
                item {
                    SettingsSectionHeader(title = stringResource(R.string.settings_section_liturgical_texts))
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column {
                            SettingsToggleRow(
                                title = stringResource(R.string.settings_more_details),
                                checked = isMoreDetailed,
                                onCheckedChange = {
                                    isMoreDetailed = it
                                    settings.isMoreDetailed = it
                                }
                            )
                            if (hasCommons) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(start = 16.dp),
                                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.15f)
                                )
                                SettingsClickableRow(
                                    title = stringResource(R.string.settings_memorial_texts),
                                    value = memorialTextsChoice,
                                    onClick = { showingMemorialTextsPicker = true }
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(20.dp))
                }

                // Section: Lektor
                item {
                    ReaderVoiceSection(settings, contentLanguage)
                    Spacer(modifier = Modifier.height(20.dp))
                }

                // Section: Przypomnienia o modlitwie
                item {
                    RemindersSection(settings)
                    Spacer(modifier = Modifier.height(20.dp))
                }

                // Section: Motyw aplikacji
                item {
                    SettingsSectionHeader(title = stringResource(R.string.settings_section_theme))
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                                    .padding(3.dp)
                            ) {
                                val themes = listOf(
                                    stringResource(R.string.theme_system),
                                    stringResource(R.string.theme_light),
                                    stringResource(R.string.theme_dark)
                                )
                                themes.forEachIndexed { index, name ->
                                    val isSelected = appTheme == index
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(
                                                if (isSelected) MaterialTheme.colorScheme.surface else Color.Transparent
                                            )
                                            .clickable {
                                                appTheme = index
                                                onThemeChange(index)
                                            }
                                            .padding(vertical = 8.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = name,
                                            style = MaterialTheme.typography.bodyMedium.copy(
                                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                                fontSize = 14.sp
                                            ),
                                            color = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(20.dp))
                }

                // Section: Czcionka
                item {
                    SettingsSectionHeader(title = stringResource(R.string.settings_section_font))
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        SettingsClickableRow(
                            title = stringResource(R.string.settings_font),
                            value = fontList.getOrElse(appFont) { fontList.first() },
                            onClick = { showingFontPicker = true }
                        )
                    }
                    Spacer(modifier = Modifier.height(24.dp))
                }
            }
        }
    }

    // Diocese Picker Dialog
    if (showingDiocesePicker) {
        SingleChoiceListDialog(
            title = stringResource(R.string.settings_choose_diocese),
            items = dioceseList,
            selectedItem = dioceseName(diocese),
            onSelect = { name ->
                val id = dioceseChoices.firstOrNull { it.name == name }?.id ?: name
                diocese = id
                settings.diocese = id
                showingDiocesePicker = false
            },
            onDismiss = { showingDiocesePicker = false }
        )
    }

    // Congregation Picker Dialog
    if (showingCongregationPicker) {
        SingleChoiceListDialog(
            title = stringResource(R.string.settings_choose_congregation),
            items = congregationList,
            selectedItem = congregationName(congregation),
            onSelect = { name ->
                val id = congregationChoices.firstOrNull { it.name == name }?.id ?: name
                congregation = id
                settings.congregation = id
                showingCongregationPicker = false
            },
            onDismiss = { showingCongregationPicker = false }
        )
    }

    // Texts of memorials
    if (showingMemorialTextsPicker) {
        SingleChoiceListDialog(
            title = stringResource(R.string.settings_memorial_texts),
            items = memorialTexts,
            selectedItem = memorialTextsChoice,
            onSelect = {
                preferCommonTexts = it == memorialTexts.first()
                settings.preferCommonTexts = preferCommonTexts
                showingMemorialTextsPicker = false
            },
            onDismiss = { showingMemorialTextsPicker = false }
        )
    }

    // Font Picker Dialog
    if (showingFontPicker) {
        SingleChoiceListDialog(
            title = stringResource(R.string.settings_choose_font),
            items = fontList,
            selectedItem = fontList.getOrElse(appFont) { "" },
            onSelect = {
                val idx = fontList.indexOf(it)
                if (idx >= 0) {
                    appFont = idx
                    onFontChange(idx)
                }
                showingFontPicker = false
            },
            onDismiss = { showingFontPicker = false }
        )
    }
}

@Composable
fun SettingsSectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium.copy(
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        ),
        modifier = Modifier.padding(start = 12.dp, bottom = 6.dp)
    )
}

/** The [value] stands next to the arrow; when it does not fit beside the [title], it goes below it, in full. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsClickableRow(
    title: String,
    value: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.weight(1f)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(end = 12.dp).align(Alignment.CenterVertically)
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.CenterVertically)
            )
        }
        Spacer(modifier = Modifier.width(6.dp))
        Icon(
            imageVector = Icons.AutoMirrored.Filled.ArrowForwardIos,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.outline,
            modifier = Modifier
                .width(14.dp)
                .height(14.dp)
        )
    }
}

@Composable
fun SettingsToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
fun SingleChoiceListDialog(
    title: String,
    items: List<String>,
    selectedItem: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.4f))
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .clickable(onClick = {}),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 8.dp
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = onDismiss) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(R.string.close),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp)
                    ) {
                        items(items) { item ->
                            val isSelected = item == selectedItem
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelect(item) }
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = item,
                                    style = MaterialTheme.typography.bodyLarge.copy(
                                        fontSize = 16.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                    ),
                                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = stringResource(R.string.selected),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 16.dp),
                                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.1f)
                            )
                        }
                    }
                }
            }
        }
    }
}
