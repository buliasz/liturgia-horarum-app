// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.ui.sources

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import com.google.android.gms.common.moduleinstall.InstallStatusListener
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import io.github.buliasz.liturgiahorarum.R

/** Play build: the QR scanner is the Google code scanner (no camera permission in the app). */
@Composable
fun rememberQrScanner(controller: SourcesController, onResult: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val currentOnResult = rememberUpdatedState(onResult)
    return { scanQr(context, controller) { currentOnResult.value(it) } }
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
