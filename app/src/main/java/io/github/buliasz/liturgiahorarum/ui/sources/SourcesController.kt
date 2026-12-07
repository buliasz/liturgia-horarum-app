// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.ui.sources

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.mutableStateOf
import io.github.buliasz.liturgiahorarum.R
import io.github.buliasz.liturgiahorarum.content.ContentPackageManager
import io.github.buliasz.liturgiahorarum.content.InstalledSource
import io.github.buliasz.liturgiahorarum.content.PackageErrorKind
import io.github.buliasz.liturgiahorarum.content.SourceResult
import io.github.buliasz.liturgiahorarum.shared.ContentSource
import io.github.buliasz.liturgiahorarum.shared.SourceLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** UI state and actions of the text sources screen. */
class SourcesController(
    private val manager: ContentPackageManager,
    private val scope: CoroutineScope,
    /** Name of the bundled package (from the open database when it is the active one). */
    private val bundledName: () -> String?,
    /** Reopens the content database after the active package changed. */
    private val reloadContent: () -> Unit,
) {
    data class Row(val source: ContentSource, val title: String, val subtitle: String, val availableVersion: String?)

    val rows = mutableStateOf<List<Row>>(emptyList())
    val busyMessage = mutableStateOf<String?>(null)
    val error = mutableStateOf<String?>(null)
    val info = mutableStateOf<String?>(null)
    /** A link from a QR code or deep link waiting for the user's confirmation. */
    val pendingLink = mutableStateOf<SourceLink?>(null)
    /** A zip file opened with the app, waiting for confirmation. */
    val pendingZip = mutableStateOf<Uri?>(null)
    /** Update of the active source found by the automatic check. */
    val activeUpdate = mutableStateOf<String?>(null)

    val activeSource: ContentSource get() = manager.activeSource

    fun refresh(context: Context) {
        val bundled = context.getString(R.string.sources_bundled)
        val list = mutableListOf<Row>()
        if (manager.showsBundled) {
            list += bundledName()?.let { Row(ContentSource.Bundled, it, bundled, null) } ?: Row(ContentSource.Bundled, bundled, "", null)
        }
        manager.sources().forEach { list += row(context, it) }
        rows.value = list
    }

    private fun row(context: Context, s: InstalledSource): Row {
        val origin = when (val src = s.source) {
            is ContentSource.GitHubRepository -> src.slug
            is ContentSource.ImportedFile -> context.getString(R.string.sources_imported_file)
            ContentSource.Bundled -> context.getString(R.string.sources_bundled)
        }
        val version = s.version?.let { context.getString(R.string.sources_version, it) }
        return Row(s.source, s.name ?: origin, listOfNotNull(origin, version).joinToString(" · "), s.availableVersion)
    }

    fun activate(context: Context, source: ContentSource) {
        if (source == manager.activeSource) return
        manager.activate(source)
        reloadContent()
        refresh(context)
    }

    fun remove(context: Context, source: ContentSource) {
        val wasActive = source == manager.activeSource
        manager.remove(source)
        refresh(context)
        if (wasActive) reloadContent()
    }

    fun addLink(context: Context, text: String) {
        val link = SourceLink.parse(text)
        if (link == null) {
            error.value = context.getString(R.string.sources_error_bad_link)
            return
        }
        run(context, context.getString(R.string.sources_busy_downloading)) { manager.add(link) }
    }

    fun importZip(context: Context, uri: Uri) {
        run(context, context.getString(R.string.sources_busy_importing)) {
            val file = withContext(Dispatchers.IO) {
                val target = File(context.cacheDir, "import-${System.currentTimeMillis()}.zip")
                context.contentResolver.openInputStream(uri)!!.use { input -> target.outputStream().use { input.copyTo(it) } }
                target
            }
            try {
                manager.importZip(file.absolutePath)
            } finally {
                file.delete()
            }
        }
    }

    fun checkForUpdates(context: Context) {
        run(context, context.getString(R.string.sources_busy_checking), reloadOnInstall = false) {
            for (s in manager.sources().filter { it.source is ContentSource.GitHubRepository }) {
                val result = manager.checkForUpdate(s.source)
                if (result is SourceResult.Failed) return@run result
            }
            if (rowsWithUpdates() == 0) info.value = context.getString(R.string.sources_up_to_date)
            null
        }
    }

    private fun rowsWithUpdates() = manager.sources().count { it.availableVersion != null }

    fun update(context: Context, source: ContentSource) {
        run(context, context.getString(R.string.sources_busy_downloading)) { manager.update(source) }
    }

    /** Automatic check of the active source, at most once a day. */
    fun checkActiveSourceInBackground() {
        val source = manager.activeSource as? ContentSource.GitHubRepository ?: return
        scope.launch {
            val result = manager.checkForUpdate(source, minIntervalMillis = 24 * 60 * 60 * 1000L)
            if (result is SourceResult.UpdateAvailable) activeUpdate.value = result.version
        }
    }

    private fun run(
        context: Context,
        message: String,
        reloadOnInstall: Boolean = true,
        action: suspend () -> SourceResult?,
    ) {
        if (busyMessage.value != null) return
        busyMessage.value = message
        scope.launch {
            val result = try {
                action()
            } catch (e: Exception) {
                SourceResult.Failed(PackageErrorKind.STORAGE, e.message)
            }
            busyMessage.value = null
            refresh(context)
            when (result) {
                is SourceResult.Installed -> {
                    if (reloadOnInstall && result.entry.source == manager.activeSource) reloadContent()
                }
                is SourceResult.Failed -> error.value = errorMessage(context, result.kind, result.detail)
                else -> {}
            }
        }
    }

    companion object {
        fun errorMessage(context: Context, kind: PackageErrorKind, detail: String?): String {
            val res = when (kind) {
                PackageErrorKind.NOT_A_PACKAGE -> R.string.sources_error_not_a_package
                PackageErrorKind.UNSUPPORTED_SCHEMA -> R.string.sources_error_unsupported
                PackageErrorKind.CHECKSUM_MISMATCH -> R.string.sources_error_checksum
                PackageErrorKind.INVALID_CONTENT -> R.string.sources_error_invalid_content
                PackageErrorKind.NETWORK -> R.string.sources_error_network
                PackageErrorKind.ACCESS_DENIED -> R.string.sources_error_access_denied
                PackageErrorKind.NOT_FOUND -> R.string.sources_error_not_found
                PackageErrorKind.RATE_LIMITED -> R.string.sources_error_rate_limited
                PackageErrorKind.STORAGE -> R.string.sources_error_storage
            }
            val text = context.getString(res)
            return if (detail != null && kind == PackageErrorKind.INVALID_CONTENT) "$text\n\n$detail" else text
        }
    }
}
