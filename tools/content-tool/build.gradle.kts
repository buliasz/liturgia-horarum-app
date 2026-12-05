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
}
