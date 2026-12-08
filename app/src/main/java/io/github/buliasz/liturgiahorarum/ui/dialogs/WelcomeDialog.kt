// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.ui.dialogs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.AddLink
import androidx.compose.material.icons.filled.Church
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.buliasz.liturgiahorarum.R

/**
 * First run: the choice of a text source. [onBreviary1962] and [onOpenEdition] are null when the build does not ship
 * that package. The open edition comes first. Going back chooses the open edition or else the Breviarium Romanum 1962
 * (or just closes the screen).
 */
@Composable
fun WelcomeDialog(
    onBreviary1962: (() -> Unit)?,
    onOpenEdition: (() -> Unit)?,
    onOwnSource: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                Modifier
                    .systemBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 24.dp)
            ) {
                Text(
                    stringResource(R.string.welcome_title),
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold)
                )
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.welcome_intro), style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(20.dp))
                if (onOpenEdition != null) {
                    ChoiceCard(
                        Icons.AutoMirrored.Filled.MenuBook,
                        stringResource(R.string.welcome_open_title),
                        stringResource(R.string.welcome_open_text),
                        onOpenEdition
                    )
                    Spacer(Modifier.height(12.dp))
                }
                if (onBreviary1962 != null) {
                    ChoiceCard(
                        Icons.Default.Church,
                        stringResource(R.string.welcome_1962_title),
                        stringResource(R.string.welcome_1962_text),
                        onBreviary1962
                    )
                    Spacer(Modifier.height(12.dp))
                }
                ChoiceCard(
                    Icons.Default.AddLink,
                    stringResource(R.string.welcome_own_title),
                    stringResource(R.string.welcome_own_text),
                    onOwnSource
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(R.string.welcome_change_later),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
                Spacer(Modifier.height(28.dp))
                Text(
                    stringResource(R.string.welcome_invitation),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val uriHandler = LocalUriHandler.current
                val projectUrl = stringResource(R.string.source_code_url)
                TextButton(onClick = { uriHandler.openUri(projectUrl) }) {
                    Text(stringResource(R.string.welcome_project_page))
                }
            }
        }
    }
}

@Composable
private fun ChoiceCard(icon: ImageVector, title: String, text: String, onClick: () -> Unit) {
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.Top) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(16.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
                Spacer(Modifier.height(4.dp))
                Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
