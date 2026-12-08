// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

plugins {
	id("org.jetbrains.kotlin.jvm")
	application
}

kotlin {
	jvmToolchain(17)
}

dependencies {
	implementation(project(":shared"))
	implementation("app.cash.sqldelight:sqlite-driver:2.3.2")
	implementation("com.google.zxing:core:3.5.3")
	runtimeOnly("org.slf4j:slf4j-nop:2.0.17")
	testImplementation("com.squareup.okio:okio:3.16.4")
	testImplementation("org.jetbrains.kotlin:kotlin-test")
}

application {
	mainClass.set("io.github.buliasz.liturgiahorarum.tool.MainKt")
	applicationName = "content-tool"
	applicationDefaultJvmArgs = listOf("--enable-native-access=ALL-UNNAMED")
}

tasks.test {
	useJUnitPlatform()
	// The Rubrics1962 conformance tests read a checkout of breviarium-romanum-1962 when there is one: rerun them when it changes.
	val breviary1962 = providers.environmentVariable("BREVIARY_1962_DIR")
		.map { file(it) }.orElse(rootProject.layout.projectDirectory.dir("../breviarium-romanum-1962").asFile)
	inputs.files(breviary1962.map { dir -> fileTree(dir) { include("reference/ordo-*.tsv", "reference/ordo-differences.txt", "reference/hours/**", "reference/hours-differences.txt", "divinum-officium/**") } })
		.withPropertyName("breviary1962").optional()
	environment("BREVIARY_1962_DIR", breviary1962.get().absolutePath)
	for (name in listOf("BREVIARY_1962_HOURS", "BREVIARY_1962_DUMP")) {
		providers.environmentVariable(name).orNull?.let { inputs.property(name, it); environment(name, it) }
	}
}
