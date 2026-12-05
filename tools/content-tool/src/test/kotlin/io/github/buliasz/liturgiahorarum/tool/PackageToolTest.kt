// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.tool

import io.github.buliasz.liturgiahorarum.content.PackageInstaller
import io.github.buliasz.liturgiahorarum.db.DriverFactory
import okio.Path.Companion.toOkioPath
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PackageToolTest {
    private val work = Files.createTempDirectory("content-tool-test").toFile()

    @AfterTest
    fun cleanUp() {
        work.deleteRecursively()
    }

    private fun sources(withLabels: Boolean = true): File = File(work, "src").apply {
        mkdirs()
        File(this, "manifest.yaml").writeText("package.id: test\npackage.name: Test pack\npackage.language: en\nschema.version: \"1\"\n")
        if (withLabels) File(this, "labels.yaml").writeText("office.invitatory: Invitatory\n")
        File(this, "README.md").writeText("# Test pack\n")
        File(this, ".github/workflows").mkdirs()
        File(this, ".github/workflows/build.yml").writeText("on: push\n")
        File(this, "psalter/week-1").mkdirs()
        File(this, "psalter/week-1/day-1.md").writeText("---\npsalter-week: 1\nweekday: 1\n---\n\n# invitatory\n\n## antiphon\nCome, let us worship.\n")
    }

    @Test
    fun readSourcesSkipsHiddenDirectories() {
        val files = PackageTool.readSources(sources())
        assertTrue("psalter/week-1/day-1.md" in files)
        assertTrue(files.keys.none { it.startsWith(".github") })
    }

    @Test
    fun validateReportsProblems() {
        assertEquals(0, PackageTool.validate(sources()))
        val broken = sources()
        File(broken, "psalter/week-1/day-1.md").writeText("---\npsalter-week: 1\nweekday: 1\n---\n\n# no-such-hour\n")
        assertEquals(1, PackageTool.validate(broken))
    }

    @Test
    fun validateRequiresLabels() {
        assertEquals(1, PackageTool.validate(sources(withLabels = false)))
    }

    @Test
    fun builtPackageInstallsInTheApp() {
        val zip = File(work, "out/package.zip")
        assertEquals(0, PackageTool.build(sources(), zip, "2026.12.05"))
        ZipFile(zip).use { z ->
            val manifest = z.getInputStream(z.getEntry("manifest.json")).reader().readText()
            assertTrue("\"version\": \"2026.12.05\"" in manifest, manifest)
            assertTrue("\"sha256\": \"" in manifest)
        }
        val installed = PackageInstaller(DriverFactory(File(work, "packages"))).install(zip.toOkioPath(), "test", 1)
        assertEquals("Test pack", installed.info.name)
        assertEquals("2026.12.05", installed.info.version)
        assertEquals("en", installed.info.language)
    }

    @Test
    fun linkAndQrCode() {
        assertEquals("liturgiahorarum://source?repo=owner/texts", PackageTool.link("owner/texts", null))
        assertEquals("liturgiahorarum://source?repo=owner/texts&token=a%2Fb", PackageTool.link("https://github.com/owner/texts", "a/b"))
        val png = File(work, "qr.png")
        QrCode.write("liturgiahorarum://source?repo=owner/texts", png, 300)
        assertTrue(png.length() > 0)
    }
}
