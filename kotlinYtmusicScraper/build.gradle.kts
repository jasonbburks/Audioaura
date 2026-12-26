/*
 * SimpMusic - https://github.com/maxrave-dev/SimpMusic
 * Copyright (C) 2023-present maxrave-dev and contributors
 *
 * Licensed under the GNU General Public License v3.0 with additional terms
 * under section 7 (see the LICENSE file).
 *
 * Modified by Audioaura (2026-12-26): converted to an Android-only KMP library
 * target without iOS/JVM targets, Koin, FFmpegKit, PipePipe, or BravePipe duplicates.
 */

@file:OptIn(ExperimentalKotlinGradlePluginApi::class)

import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    android {
        namespace = "com.maxrave.kotlinytmusicscraper"
        compileSdk = 37
        minSdk = 29
    }

    sourceSets {
        commonMain {
            dependencies {
                implementation(libs.okio)
                implementation(libs.kotlinx.datetime)
                implementation(libs.ktor.client.core)
                implementation(libs.ktor.client.encoding)
                implementation(libs.ktor.client.content.negotiation)
                implementation(libs.ktor.serialization.kotlinx.json)
                implementation(libs.ktor.serialization.kotlinx.xml)
                implementation(libs.ktor.serialization.kotlinx.protobuf)
                implementation(libs.ktor.client.logging)
                implementation(libs.serialization.json)
                implementation(libs.coroutines.core)
                implementation(libs.ksoup.html)
                implementation(libs.ksoup.entities)
                implementation(libs.quickjs)
                implementation(libs.uri.kmp)
            }
        }

        commonTest {
            dependencies {
                implementation(kotlin("test"))
            }
        }

        androidMain {
            dependencies {
                implementation(libs.kotlin.reflect)
                implementation(libs.ktor.client.okhttp)
                implementation(libs.okhttp)
                implementation(libs.okhttp.sse)
                implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.26.5")
            }
        }
    }
}

// PipePipe-specific Android source files are excluded so upstream files remain unmodified
// and Audioaura uses its bundled NewPipeExtractor instead.
tasks.withType<KotlinCompile>().configureEach {
    exclude("**/extractor/NewPipeUtils.kt")
    exclude("**/extractor/FaradayJsDecoder.kt")
}

configurations.all {
    exclude(group = "com.google.protobuf", module = "protobuf-java")
}
