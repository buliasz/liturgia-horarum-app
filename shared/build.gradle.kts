// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

plugins {
	id("org.jetbrains.kotlin.multiplatform")
	id("com.android.kotlin.multiplatform.library")
	id("app.cash.sqldelight") version "2.3.2"
}

kotlin {
	android {
		namespace = "io.github.buliasz.liturgiahorarum.shared"
		compileSdk = 37
		minSdk = 24
		withHostTest {
		}
		compilerOptions {
			jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_1_8)
		}
	}

	// For the command-line tools (tools/content-tool), e.g. building text packages in CI.
	jvm {
		compilerOptions {
			jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
		}
	}

	val xcfName = "sharedKit"

	iosX64 {
		binaries.framework {
			baseName = xcfName
			export("org.jetbrains.kotlinx:kotlinx-datetime:0.6.1")
		}
	}

	iosArm64 {
		binaries.framework {
			baseName = xcfName
			export("org.jetbrains.kotlinx:kotlinx-datetime:0.6.1")
		}
	}

	iosSimulatorArm64 {
		binaries.framework {
			baseName = xcfName
			export("org.jetbrains.kotlinx:kotlinx-datetime:0.6.1")
		}
	}

	sourceSets {
		commonMain {
			dependencies {
				implementation("org.jetbrains.kotlin:kotlin-stdlib")
				api("org.jetbrains.kotlinx:kotlinx-datetime:0.6.1")
				api("com.russhwolf:multiplatform-settings:1.3.0")
				implementation("app.cash.sqldelight:runtime:2.3.2")
				implementation("com.charleskorn.kaml:kaml:0.104.0")
				implementation("com.squareup.okio:okio:3.16.4")
				implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
				implementation("io.ktor:ktor-client-core:3.6.2")
			}
		}

		commonTest {
			dependencies {
				implementation("org.jetbrains.kotlin:kotlin-test")
				implementation("app.cash.sqldelight:sqlite-driver:2.3.2")
				implementation("io.ktor:ktor-client-mock:3.6.2")
			}
		}

		androidMain {
			dependencies {
				implementation("app.cash.sqldelight:android-driver:2.3.2")
				implementation("io.ktor:ktor-client-android:3.6.2")
			}
		}

		jvmMain {
			dependencies {
				implementation("app.cash.sqldelight:sqlite-driver:2.3.2")
			}
		}

		iosMain {
			dependencies {
				implementation("app.cash.sqldelight:native-driver:2.3.2")
				implementation("io.ktor:ktor-client-darwin:3.6.2")
			}
		}
	}
}

// Optional machine-local tests. The directory is gitignored and normally absent.
val localTestsDir = rootProject.file("local/tests/kotlin")
if (localTestsDir.isDirectory) {
	kotlin.sourceSets.getByName("androidHostTest").kotlin.srcDir(localTestsDir)
}

sqldelight {
	databases {
		create("AppDatabase") {
			packageName.set("io.github.buliasz.liturgiahorarum.db")
		}
	}
}
