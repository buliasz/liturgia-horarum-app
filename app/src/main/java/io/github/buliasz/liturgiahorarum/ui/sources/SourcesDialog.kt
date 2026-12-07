// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.ui.sources

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.buliasz.liturgiahorarum.R
import io.github.buliasz.liturgiahorarum.shared.ContentSource
import io.github.buliasz.liturgiahorarum.shared.SourceLink
import io.github.buliasz.liturgiahorarum.ui.dialogs.SettingsSectionHeader
import com.google.mlkit.vision.barcode.common.Barcode
import android.os.Handler
import android.os.Looper
import com.google.android.gms.common.moduleinstall.InstallStatusListener
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

/** "Text source" screen: added sources, the active one, updates, adding from QR code / link / zip file. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourcesDialog(controller: SourcesController, onDismiss: () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { controller.refresh(context) }

    var showingLinkInput by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf<SourcesController.Row?>(null) }

    val zipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) controller.importZip(context, uri)
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            stringResource(R.string.sources_title),
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.button_return_label))
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
                )
            },
            containerColor = MaterialTheme.colorScheme.background
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    item {
                        SettingsSectionHeader(stringResource(R.string.sources_section_sources))
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column {
                                val rows = controller.rows.value
                                rows.forEachIndexed { i, row ->
                                    SourceRowView(
                                        row = row,
                                        active = row.source == controller.activeSource,
                                        onActivate = { controller.activate(context, row.source) },
                                        onUpdate = { controller.update(context, row.source) },
                                        onRemove = { confirmRemove = row },
                                    )
                                    if (i < rows.lastIndex) {
                                        HorizontalDivider(
                                            modifier = Modifier.padding(start = 16.dp),
                                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.15f)
                                        )
                                    }
                                }
                            }
                        }
                        Text(
                            stringResource(R.string.sources_open_notice),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                    item {
                        SettingsSectionHeader(stringResource(R.string.sources_section_add))
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column {
                                ActionRow(Icons.Default.QrCodeScanner, stringResource(R.string.sources_scan_qr)) {
                                    scanQr(context, controller) { text ->
                                        val link = SourceLink.parse(text)
                                        if (link != null) controller.pendingLink.value = link
                                        else controller.error.value = context.getString(R.string.sources_error_bad_link)
                                    }
                                }
                                HorizontalDivider(Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.15f))
                                ActionRow(Icons.Default.Link, stringResource(R.string.sources_enter_link)) { showingLinkInput = true }
                                HorizontalDivider(Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.15f))
                                ActionRow(Icons.Default.FileOpen, stringResource(R.string.sources_import_zip)) {
                                    zipPicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
                                }
                            }
                        }
                        Spacer(Modifier.height(20.dp))
                    }
                    item {
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            ActionRow(Icons.Default.Refresh, stringResource(R.string.sources_check_updates)) {
                                controller.checkForUpdates(context)
                            }
                        }
                        Text(
                            stringResource(R.string.sources_footer),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }
        }
    }

    if (showingLinkInput) {
        LinkInputDialog(
            initial = clipboardLink(context),
            onConfirm = { text ->
                showingLinkInput = false
                controller.addLink(context, text)
            },
            onDismiss = { showingLinkInput = false }
        )
    }

    confirmRemove?.let { row ->
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            title = { Text(stringResource(R.string.sources_remove_title)) },
            text = { Text(stringResource(R.string.sources_remove_message, row.title)) },
            confirmButton = {
                TextButton(onClick = { confirmRemove = null; controller.remove(context, row.source) }) {
                    Text(stringResource(R.string.sources_remove))
                }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text(stringResource(R.string.cancel)) } }
        )
    }
}

/**
 * Confirmations, progress and messages of source operations (also for deep links and opened files).
 * Composed once, by the main screen, so they show above the sources screen too.
 */
@Composable
fun SourcesMessages(controller: SourcesController) {
    val context = LocalContext.current
    controller.pendingLink.value?.let { link ->
        AlertDialog(
            onDismissRequest = { controller.pendingLink.value = null },
            title = { Text(stringResource(R.string.sources_add_title)) },
            text = {
                Text(
                    stringResource(R.string.sources_add_message, link.source.slug) +
                        if (link.token != null) "\n\n" + stringResource(R.string.sources_add_with_code) else ""
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    controller.pendingLink.value = null
                    controller.addLink(context, link.toUri())
                }) { Text(stringResource(R.string.sources_add)) }
            },
            dismissButton = { TextButton(onClick = { controller.pendingLink.value = null }) { Text(stringResource(R.string.cancel)) } }
        )
    }
    controller.pendingZip.value?.let { uri ->
        AlertDialog(
            onDismissRequest = { controller.pendingZip.value = null },
            title = { Text(stringResource(R.string.sources_import_title)) },
            text = { Text(stringResource(R.string.sources_import_message)) },
            confirmButton = {
                TextButton(onClick = {
                    controller.pendingZip.value = null
                    controller.importZip(context, uri)
                }) { Text(stringResource(R.string.sources_import)) }
            },
            dismissButton = { TextButton(onClick = { controller.pendingZip.value = null }) { Text(stringResource(R.string.cancel)) } }
        )
    }
    controller.activeUpdate.value?.let { version ->
        AlertDialog(
            onDismissRequest = { controller.activeUpdate.value = null },
            title = { Text(stringResource(R.string.sources_update_title)) },
            text = { Text(stringResource(R.string.sources_update_message, version)) },
            confirmButton = {
                TextButton(onClick = {
                    controller.activeUpdate.value = null
                    controller.update(context, controller.activeSource)
                }) { Text(stringResource(R.string.sources_update)) }
            },
            dismissButton = { TextButton(onClick = { controller.activeUpdate.value = null }) { Text(stringResource(R.string.later)) } }
        )
    }
    controller.error.value?.let { message ->
        AlertDialog(
            onDismissRequest = { controller.error.value = null },
            title = { Text(stringResource(R.string.sources_error_title)) },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { controller.error.value = null }) { Text(stringResource(R.string.ok)) } }
        )
    }
    controller.info.value?.let { message ->
        AlertDialog(
            onDismissRequest = { controller.info.value = null },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { controller.info.value = null }) { Text(stringResource(R.string.ok)) } }
        )
    }
    if (controller.busyMessage.value != null) {
        Dialog(onDismissRequest = {}) { BusyOverlay(controller.busyMessage.value!!) }
    }
}

@Composable
private fun SourceRowView(
    row: SourcesController.Row,
    active: Boolean,
    onActivate: () -> Unit,
    onUpdate: () -> Unit,
    onRemove: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onActivate).padding(start = 4.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = active, onClick = onActivate)
        Column(Modifier.weight(1f)) {
            Text(row.title, style = MaterialTheme.typography.bodyLarge, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
            Text(row.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            row.availableVersion?.let {
                Text(
                    stringResource(R.string.sources_update_available, it),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
        if (row.availableVersion != null) {
            IconButton(onClick = onUpdate) {
                Icon(Icons.Default.CloudDownload, contentDescription = stringResource(R.string.sources_update), tint = MaterialTheme.colorScheme.primary)
            }
        }
        if (row.source != ContentSource.Bundled) {
            IconButton(onClick = onRemove) {
                Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.sources_remove), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ActionRow(icon: ImageVector, title: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(16.dp))
        Text(title, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun BusyOverlay(message: String) {
    Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.padding(32.dp)) {
        Row(Modifier.padding(24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            CircularProgressIndicator(Modifier.size(28.dp))
            Text(message, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun LinkInputDialog(initial: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sources_enter_link)) },
        text = {
            Column {
                Text(stringResource(R.string.sources_link_hint), style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(text) }, enabled = text.isNotBlank()) { Text(stringResource(R.string.sources_add)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

private fun clipboardLink(context: Context): String {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    val text = clipboard?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
    return if (SourceLink.parse(text) != null) text.trim() else ""
}

/**
 * Scans a QR code with the Google code scanner. Its Play services module is downloaded on first use
 * (it is preinstalled only for apps installed from Google Play); failures are shown as an error.
 */
private fun scanQr(context: Context, controller: SourcesController, onResult: (String) -> Unit) {
    val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
    val scanner = GmsBarcodeScanning.getClient(context, options)
    val modules = ModuleInstall.getClient(context)
    fun fail() {
        controller.busyMessage.value = null
        controller.error.value = context.getString(R.string.sources_error_scanner)
    }
    fun start() {
        scanner.startScan()
            .addOnSuccessListener { barcode -> barcode.rawValue?.let(onResult) }
            .addOnFailureListener { fail() }
    }
    modules.areModulesAvailable(scanner)
        .addOnSuccessListener { availability ->
            if (availability.areModulesAvailable()) {
                start()
                return@addOnSuccessListener
            }
            if (controller.busyMessage.value != null) return@addOnSuccessListener
            controller.busyMessage.value = context.getString(R.string.sources_busy_scanner)
            val listener = object : InstallStatusListener {
                override fun onInstallStatusUpdated(update: ModuleInstallStatusUpdate) {
                    when (update.installState) {
                        ModuleInstallStatusUpdate.InstallState.STATE_COMPLETED -> {
                            modules.unregisterListener(this)
                            controller.busyMessage.value = null
                            start()
                        }
                        ModuleInstallStatusUpdate.InstallState.STATE_FAILED,
                        ModuleInstallStatusUpdate.InstallState.STATE_CANCELED -> {
                            modules.unregisterListener(this)
                            fail()
                        }
                        else -> {}
                    }
                }
            }
            // The download may wait for a network; do not block the screen for longer than a minute.
            Handler(Looper.getMainLooper()).postDelayed({
                if (controller.busyMessage.value == context.getString(R.string.sources_busy_scanner)) {
                    modules.unregisterListener(listener)
                    fail()
                }
            }, 60_000)
            modules.installModules(ModuleInstallRequest.newBuilder().addApi(scanner).setListener(listener).build())
                .addOnSuccessListener { response ->
                    if (response.areModulesAlreadyInstalled()) {
                        modules.unregisterListener(listener)
                        controller.busyMessage.value = null
                        start()
                    }
                }
                .addOnFailureListener {
                    modules.unregisterListener(listener)
                    fail()
                }
        }
        .addOnFailureListener { fail() }
}
