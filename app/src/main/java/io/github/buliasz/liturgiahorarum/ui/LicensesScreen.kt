// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.buliasz.liturgiahorarum.R
import io.github.buliasz.liturgiahorarum.shared.LicenseDocument

/**
 * The licence texts shipped with the app: a list, then the chosen text. Going back from the list calls [onClose].
 * Drawn in the activity's window, not in a Dialog (see [WelcomeScreen]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LicensesScreen(onClose: () -> Unit) {
    var shownName by rememberSaveable { mutableStateOf<String?>(null) }
    val shown = LicenseDocument.all.firstOrNull { it.name == shownName }
    val back = { if (shown != null) shownName = null else onClose() }
    BackHandler(onBack = back)
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(shown?.let { titleOf(it) } ?: stringResource(R.string.about_licenses), maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = back) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.close))
                    }
                }
            )
        }
    ) { padding ->
        if (shown == null) {
            Column(Modifier.padding(padding).verticalScroll(rememberScrollState())) {
                LicenseDocument.all.forEach { document ->
                    Text(
                        titleOf(document),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { shownName = document.name }
                            .padding(horizontal = 20.dp, vertical = 18.dp)
                    )
                    HorizontalDivider()
                }
            }
        } else {
            LicenseText(shown, padding)
        }
    }
}

@Composable
private fun titleOf(document: LicenseDocument): String = document.title ?: stringResource(R.string.licenses_notice)

@Composable
private fun LicenseText(document: LicenseDocument, padding: PaddingValues) {
    val assets = LocalContext.current.assets
    val paragraphs = remember(document) {
        LicenseDocument.paragraphs(assets.open("licenses/${document.fileName}").bufferedReader().use { it.readText() })
    }
    SelectionContainer(Modifier.padding(padding)) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
            items(paragraphs) { paragraph ->
                Text(
                    paragraph,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(bottom = 10.dp)
                )
            }
        }
    }
}
