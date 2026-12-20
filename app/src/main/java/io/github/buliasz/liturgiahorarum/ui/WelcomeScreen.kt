// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Today
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.buliasz.liturgiahorarum.R

/**
 * First run: what the app is for, then the choice of a text source. [onBreviary1962] and [onOpenEdition] are null when
 * the build does not ship that package. The open edition comes first. Going back from the choice returns to the
 * introduction; going back from there chooses the open edition or else the Breviarium Romanum 1962 (or just closes the
 * screen).
 *
 * Drawn over the main screen in the activity's window, not in a Dialog: a full-screen dialog window ran under the
 * navigation bar, which covered the button.
 */
@Composable
fun WelcomeScreen(
    onBreviary1962: (() -> Unit)?,
    onOpenEdition: (() -> Unit)?,
    onOwnSource: () -> Unit,
    onDismiss: () -> Unit,
) {
    var introRead by rememberSaveable { mutableStateOf(false) }
    BackHandler { if (introRead) introRead = false else onDismiss() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        if (!introRead) {
            IntroPage(onContinue = { introRead = true })
        } else {
            ChoicePage(onBreviary1962, onOpenEdition, onOwnSource)
        }
    }
}

/** What the app is for, in a few words. The button stays visible below the scrolled text. */
@Composable
private fun IntroPage(onContinue: () -> Unit) {
    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 24.dp)
        ) {
            Text(
                stringResource(R.string.welcome_title),
                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold)
            )
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.welcome_about), style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(28.dp))
            IntroPoint(Icons.Default.Schedule, R.string.welcome_hours_title, R.string.welcome_hours_text)
            IntroPoint(Icons.Default.Today, R.string.welcome_today_title, R.string.welcome_today_text)
            IntroPoint(Icons.Default.CloudOff, R.string.welcome_offline_title, R.string.welcome_offline_text)
        }
        Button(onClick = onContinue, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp)) {
            Text(stringResource(R.string.welcome_continue))
        }
    }
}

@Composable
private fun IntroPoint(icon: ImageVector, @StringRes title: Int, @StringRes text: Int) {
    Row(Modifier.padding(bottom = 20.dp), verticalAlignment = Alignment.Top) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(16.dp))
        Column {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(text),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ChoicePage(onBreviary1962: (() -> Unit)?, onOpenEdition: (() -> Unit)?, onOwnSource: () -> Unit) {
    Column(
        Modifier
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 24.dp)
    ) {
        Text(
            stringResource(R.string.welcome_choice_title),
            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold)
        )
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.welcome_intro), style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(20.dp))
        if (onOpenEdition != null) {
            ChoiceCard(
                Icons.AutoMirrored.Filled.MenuBook,
                stringResource(R.string.welcome_open_title),
                stringResource(R.string.welcome_open_short),
                onOpenEdition,
                details = stringResource(R.string.welcome_open_text),
                badge = stringResource(R.string.welcome_recommended)
            )
            Spacer(Modifier.height(12.dp))
        }
        if (onBreviary1962 != null) {
            ChoiceCard(
                Icons.Default.Church,
                stringResource(R.string.welcome_1962_title),
                stringResource(R.string.welcome_1962_short),
                onBreviary1962,
                details = stringResource(R.string.welcome_1962_text)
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
        var invitationExpanded by rememberSaveable { mutableStateOf(false) }
        Text(
            stringResource(if (invitationExpanded) R.string.welcome_invitation else R.string.welcome_invitation_short),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row {
            MoreButton(invitationExpanded) { invitationExpanded = !invitationExpanded }
            if (invitationExpanded) {
                val uriHandler = LocalUriHandler.current
                val projectUrl = stringResource(R.string.source_code_url)
                TextButton(onClick = { uriHandler.openUri(projectUrl) }) {
                    Text(stringResource(R.string.welcome_project_page))
                }
            }
        }
    }
}

/**
 * A text source to choose. With [details] a "More" button replaces the short [text] with them. A [badge] above the title
 * and an accent border mark the recommended choice.
 */
@Composable
private fun ChoiceCard(
    icon: ImageVector,
    title: String,
    text: String,
    onClick: () -> Unit,
    details: String? = null,
    badge: String? = null,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = if (badge != null) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.Top) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(16.dp))
            Column {
                if (badge != null) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ) {
                        Text(
                            badge,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                }
                Text(title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
                Spacer(Modifier.height(4.dp))
                Text(
                    if (expanded && details != null) details else text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (details != null) MoreButton(expanded) { expanded = !expanded }
            }
        }
    }
}

@Composable
private fun MoreButton(expanded: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, contentPadding = PaddingValues(0.dp)) {
        Text(stringResource(if (expanded) R.string.welcome_less else R.string.welcome_more))
    }
}
