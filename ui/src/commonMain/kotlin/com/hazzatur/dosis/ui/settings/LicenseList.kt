package com.hazzatur.dosis.ui.settings

import com.hazzatur.dosis.platform.Platform

// Owner: LIC (v0.8). The third-party code in each Dosis app, by platform, for Settings → About → Open-source licenses.
// Hand-written; scripts/check-licenses.sh keeps it honest: every resolved Maven group (and bundled npm package) of the
// Android, desktop and web runtime classpaths must match an entry for that platform via [LibraryLicense.groups], no
// entry may claim a platform it isn't on, and every Apache NOTICE file found in those artifacts must be listed in
// [LibraryLicense.notice]. Keep one entry per line block in this exact shape (the script parses it).
// Copyright lines: required for MIT and BSD entries; taken from the artifacts where they carry one (see NOTES-LIC).

/** A license whose text ships in composeResources/files/licenses/[file] (null: link only, see [url]). */
enum class LicenseId(val spdx: String, val title: String, val file: String?, val url: String) {
    GPL_3("GPL-3.0-or-later", "GNU General Public License v3.0", "GPL-3.0.txt", "https://www.gnu.org/licenses/gpl-3.0.html"),
    APACHE_2("Apache-2.0", "Apache License 2.0", "Apache-2.0.txt", "https://www.apache.org/licenses/LICENSE-2.0"),
    MIT("MIT", "MIT License", "MIT.txt", "https://opensource.org/license/mit"),
    BSD_3("BSD-3-Clause", "BSD 3-Clause License", "BSD-3-Clause.txt", "https://opensource.org/license/bsd-3-clause"),
    OFL_1_1("OFL-1.1", "SIL Open Font License 1.1", "OFL-1.1.txt", "https://openfontlicense.org"),
    PUBLIC_DOMAIN("blessing", "Public domain", null, "https://www.sqlite.org/copyright.html"),
    GPL_2_CE("GPL-2.0-only WITH Classpath-exception-2.0", "GNU GPL v2.0 with the Classpath Exception", null, "https://openjdk.org/legal/gplv2+ce.html"),
}

/**
 * One library (or one project's set of artifacts). [groups]: Maven `group` or `group:artifactPrefix` patterns, or
 * `npm:<package>`, that scripts/check-licenses.sh matches against the resolved dependencies; empty for code that is
 * not a dependency (bundled natives, copied icon data, the font, the Java runtime). [licenseLabel] replaces the
 * license title in the row when one SPDX expression says it better (e.g. Skia's bundle).
 */
data class LibraryLicense(
    val name: String,
    val license: LicenseId,
    val url: String,
    val platforms: Set<String>,
    val groups: List<String> = emptyList(),
    val copyright: List<String> = emptyList(),
    /** composeResources/files/licenses/notices/<file>: the Apache-2.0 §4(d) NOTICE text shipped in the artifact. */
    val notice: String? = null,
    val licenseLabel: String? = null,
) {
    val licenseText: String get() = licenseLabel ?: license.title
}

private const val A = Platform.ANDROID
private const val D = Platform.DESKTOP
private const val W = Platform.WEB
private val ALL = setOf(A, D, W)

object Licenses {
    const val SOURCE_URL = "https://github.com/Hazzatur/Dosis"

    /** Where each license text lives in Compose resources. */
    fun resourcePath(file: String): String = "files/licenses/$file"

    /** The license sections shown below the rows, in this order (GPL-3.0 is shown with Dosis itself). */
    val sectionOrder: List<LicenseId> = listOf(LicenseId.APACHE_2, LicenseId.MIT, LicenseId.BSD_3, LicenseId.OFL_1_1)

    fun forPlatform(platform: String): List<LibraryLicense> = all.filter { platform in it.platforms }

    fun sectionsFor(libraries: List<LibraryLicense>): List<LicenseId> =
        sectionOrder.filter { id -> libraries.any { it.license == id } }

    val all: List<LibraryLicense> = listOf(
        // Kotlin and JetBrains
        LibraryLicense(
            name = "Kotlin standard library",
            license = LicenseId.APACHE_2, url = "https://github.com/JetBrains/kotlin",
            platforms = ALL, groups = listOf("org.jetbrains.kotlin"),
        ),
        LibraryLicense(
            name = "kotlinx.coroutines",
            license = LicenseId.APACHE_2, url = "https://github.com/Kotlin/kotlinx.coroutines",
            platforms = ALL, groups = listOf("org.jetbrains.kotlinx:kotlinx-coroutines"),
        ),
        LibraryLicense(
            name = "kotlinx.serialization",
            license = LicenseId.APACHE_2, url = "https://github.com/Kotlin/kotlinx.serialization",
            platforms = ALL, groups = listOf("org.jetbrains.kotlinx:kotlinx-serialization"),
        ),
        LibraryLicense(
            name = "kotlinx-datetime",
            license = LicenseId.APACHE_2, url = "https://github.com/Kotlin/kotlinx-datetime",
            platforms = ALL, groups = listOf("org.jetbrains.kotlinx:kotlinx-datetime"),
        ),
        LibraryLicense(
            name = "kotlinx-io",
            license = LicenseId.APACHE_2, url = "https://github.com/Kotlin/kotlinx-io",
            platforms = ALL, groups = listOf("org.jetbrains.kotlinx:kotlinx-io"),
        ),
        LibraryLicense(
            name = "atomicfu",
            license = LicenseId.APACHE_2, url = "https://github.com/Kotlin/kotlinx-atomicfu",
            platforms = ALL, groups = listOf("org.jetbrains.kotlinx:atomicfu"),
        ),
        LibraryLicense(
            name = "kotlinx-browser",
            license = LicenseId.APACHE_2, url = "https://github.com/Kotlin/kotlinx-browser",
            platforms = setOf(W), groups = listOf("org.jetbrains.kotlinx:kotlinx-browser"),
        ),
        LibraryLicense(
            name = "Compose Multiplatform",
            license = LicenseId.APACHE_2, url = "https://github.com/JetBrains/compose-multiplatform",
            platforms = ALL, groups = listOf("org.jetbrains.compose"),
        ),
        LibraryLicense(
            name = "JetBrains Lifecycle, SavedState and NavigationEvent for Compose Multiplatform",
            license = LicenseId.APACHE_2, url = "https://github.com/JetBrains/compose-multiplatform-core",
            platforms = ALL, groups = listOf("org.jetbrains.androidx"),
        ),
        LibraryLicense(
            name = "Skiko",
            license = LicenseId.APACHE_2, url = "https://github.com/JetBrains/skiko",
            platforms = setOf(D, W), groups = listOf("org.jetbrains.skiko"),
        ),
        LibraryLicense(
            name = "Skia and the libraries it bundles (FreeType, HarfBuzz, ICU, libpng, zlib and others)",
            license = LicenseId.BSD_3, url = "https://skia.googlesource.com/skia/+/refs/heads/main/third_party/",
            platforms = setOf(D, W),
            copyright = listOf(
                "Copyright (c) 2011 Google Inc.",
                "Portions of this software are copyright (c) The FreeType Project (www.freetype.org). All rights reserved.",
                "ICU: Copyright (c) 2016 and later Unicode, Inc. and others.",
            ),
            licenseLabel = "BSD-3-Clause, FTL, MIT, Unicode-3.0, Zlib, libpng and others",
        ),
        LibraryLicense(
            name = "JetBrains Runtime API",
            license = LicenseId.APACHE_2, url = "https://github.com/JetBrains/JetBrainsRuntime",
            platforms = setOf(D), groups = listOf("org.jetbrains.runtime"),
        ),
        LibraryLicense(
            name = "JetBrains Java Annotations",
            license = LicenseId.APACHE_2, url = "https://github.com/JetBrains/java-annotations",
            platforms = setOf(A, D), groups = listOf("org.jetbrains:annotations"),
        ),

        // AndroidX (Jetpack)
        LibraryLicense(
            name = "Jetpack Compose",
            license = LicenseId.APACHE_2, url = "https://developer.android.com/jetpack/androidx/releases/compose",
            platforms = ALL, groups = listOf("androidx.compose"),
        ),
        LibraryLicense(
            name = "AndroidX Room",
            license = LicenseId.APACHE_2, url = "https://developer.android.com/jetpack/androidx/releases/room",
            platforms = ALL, groups = listOf("androidx.room", "androidx.room3"),
        ),
        LibraryLicense(
            name = "AndroidX SQLite",
            license = LicenseId.APACHE_2, url = "https://developer.android.com/jetpack/androidx/releases/sqlite",
            platforms = ALL, groups = listOf("androidx.sqlite"),
        ),
        LibraryLicense(
            name = "AndroidX DataStore",
            license = LicenseId.APACHE_2, url = "https://developer.android.com/jetpack/androidx/releases/datastore",
            platforms = ALL, groups = listOf("androidx.datastore"),
        ),
        LibraryLicense(
            name = "Protocol Buffers (lite runtime, inside AndroidX DataStore and Glance)",
            license = LicenseId.BSD_3, url = "https://github.com/protocolbuffers/protobuf",
            platforms = setOf(A, D),
            groups = listOf(
                "androidx.datastore:datastore-preferences-external-protobuf",
                "androidx.glance:glance-appwidget-external-protobuf",
            ),
            copyright = listOf("Copyright 2008 Google Inc. All rights reserved."),
        ),
        LibraryLicense(
            name = "AndroidX Lifecycle",
            license = LicenseId.APACHE_2, url = "https://developer.android.com/jetpack/androidx/releases/lifecycle",
            platforms = ALL, groups = listOf("androidx.lifecycle", "androidx.arch.core"),
        ),
        LibraryLicense(
            name = "AndroidX SavedState and NavigationEvent",
            license = LicenseId.APACHE_2, url = "https://developer.android.com/jetpack/androidx/releases/savedstate",
            platforms = ALL, groups = listOf("androidx.savedstate", "androidx.navigationevent"),
        ),
        LibraryLicense(
            name = "AndroidX Collection, Annotation and Graphics",
            license = LicenseId.APACHE_2, url = "https://developer.android.com/jetpack/androidx/releases/collection",
            platforms = ALL, groups = listOf("androidx.collection", "androidx.annotation", "androidx.graphics"),
        ),
        LibraryLicense(
            name = "Jetpack Glance",
            license = LicenseId.APACHE_2, url = "https://developer.android.com/jetpack/androidx/releases/glance",
            platforms = setOf(A), groups = listOf("androidx.glance"),
        ),
        LibraryLicense(
            name = "CameraX",
            license = LicenseId.APACHE_2, url = "https://developer.android.com/jetpack/androidx/releases/camera",
            platforms = setOf(A), groups = listOf("androidx.camera"),
        ),
        LibraryLicense(
            name = "WorkManager",
            license = LicenseId.APACHE_2, url = "https://developer.android.com/jetpack/androidx/releases/work",
            platforms = setOf(A), groups = listOf("androidx.work"),
        ),
        LibraryLicense(
            name = "AndroidX Biometric",
            license = LicenseId.APACHE_2, url = "https://developer.android.com/jetpack/androidx/releases/biometric",
            platforms = setOf(A), groups = listOf("androidx.biometric"),
        ),
        LibraryLicense(
            name = "Other AndroidX libraries (Activity, AppCompat, Core, Fragment, Window and others)",
            license = LicenseId.APACHE_2, url = "https://github.com/androidx/androidx",
            platforms = setOf(A), groups = listOf("androidx"),
        ),

        // Networking, data and formats
        LibraryLicense(
            name = "Ktor",
            license = LicenseId.APACHE_2, url = "https://github.com/ktorio/ktor",
            platforms = ALL, groups = listOf("io.ktor"),
        ),
        LibraryLicense(
            name = "OkHttp",
            license = LicenseId.APACHE_2, url = "https://github.com/square/okhttp",
            platforms = setOf(A, D), groups = listOf("com.squareup.okhttp3"),
        ),
        LibraryLicense(
            name = "Okio",
            license = LicenseId.APACHE_2, url = "https://github.com/square/okio",
            platforms = ALL, groups = listOf("com.squareup.okio"),
        ),
        LibraryLicense(
            name = "kaml",
            license = LicenseId.APACHE_2, url = "https://github.com/charleskorn/kaml",
            platforms = setOf(A, D), groups = listOf("com.charleskorn.kaml"),
        ),
        LibraryLicense(
            name = "snakeyaml-engine-kmp",
            license = LicenseId.APACHE_2, url = "https://github.com/krzema12/snakeyaml-engine-kmp",
            platforms = setOf(A, D), groups = listOf("it.krzeminski"),
        ),
        LibraryLicense(
            name = "urlencoder",
            license = LicenseId.APACHE_2, url = "https://github.com/ethauvin/urlencoder",
            platforms = setOf(A, D), groups = listOf("net.thauvin.erik.urlencoder"),
        ),
        LibraryLicense(
            name = "SQLite",
            license = LicenseId.PUBLIC_DOMAIN, url = "https://www.sqlite.org/copyright.html",
            platforms = ALL,
        ),
        LibraryLicense(
            name = "SQLite Wasm",
            license = LicenseId.APACHE_2, url = "https://github.com/sqlite/sqlite-wasm",
            platforms = setOf(W), groups = listOf("npm:@sqlite.org/sqlite-wasm"),
        ),
        LibraryLicense(
            name = "Emscripten runtime code (inside SQLite Wasm)",
            license = LicenseId.MIT, url = "https://emscripten.org/docs/introducing_emscripten/emscripten_license.html",
            platforms = setOf(W),
            copyright = listOf("Copyright (c) 2010-2014 Emscripten authors, see AUTHORS file."),
            licenseLabel = "MIT / NCSA",
        ),
        LibraryLicense(
            name = "SQLite web worker (adapted from AndroidX)",
            license = LicenseId.APACHE_2, url = "https://github.com/androidx/androidx",
            platforms = setOf(W), groups = listOf("npm:dosis-sqlite-worker"),
            copyright = listOf("Copyright 2026 The Android Open Source Project"),
        ),
        LibraryLicense(
            name = "js-joda (core and time zones)",
            license = LicenseId.BSD_3, url = "https://github.com/js-joda/js-joda",
            platforms = setOf(W), groups = listOf("npm:@js-joda/core", "npm:@js-joda/timezone"),
            copyright = listOf(
                "Copyright (c) 2016, Philipp Thürwächter & Pattrick Hüper",
                "Copyright (c) 2007-present, Stephen Colebourne & Michael Nascimento Santos",
            ),
        ),

        // Look and feel
        LibraryLicense(
            name = "MaterialKolor",
            license = LicenseId.MIT, url = "https://github.com/jordond/materialkolor",
            platforms = ALL, groups = listOf("com.materialkolor"),
            copyright = listOf("Copyright (c) 2023 Jordon de Hoog"),
        ),
        LibraryLicense(
            name = "Material Color Utilities (ported in MaterialKolor)",
            license = LicenseId.APACHE_2, url = "https://github.com/material-foundation/material-color-utilities",
            platforms = ALL,
        ),
        LibraryLicense(
            name = "Colormath",
            license = LicenseId.MIT, url = "https://github.com/ajalt/colormath",
            platforms = ALL, groups = listOf("com.github.ajalt.colormath"),
            copyright = listOf("Copyright (c) AJ Alt and the Colormath contributors"),
        ),
        LibraryLicense(
            name = "Material Icons (path data copied into Dosis)",
            license = LicenseId.APACHE_2, url = "https://github.com/google/material-design-icons",
            platforms = ALL,
            copyright = listOf("Copyright 2025 The Android Open Source Project"),
        ),
        LibraryLicense(
            name = "Noto Sans (DosisSans font subset)",
            license = LicenseId.OFL_1_1, url = "https://github.com/notofonts/latin-greek-cyrillic",
            platforms = setOf(W),
            copyright = listOf(
                "Copyright 2022 The Noto Project Authors",
                "Copyright 2022 Google LLC. All Rights Reserved. (Noto Sans Math)",
            ),
        ),
        LibraryLicense(
            name = "Poko annotations",
            license = LicenseId.APACHE_2, url = "https://github.com/drewhamilton/Poko",
            platforms = ALL, groups = listOf("dev.drewhamilton.poko"),
        ),

        // QR codes
        LibraryLicense(
            name = "qrcode-kotlin",
            license = LicenseId.MIT, url = "https://github.com/g0dkar/qrcode-kotlin",
            platforms = ALL, groups = listOf("io.github.g0dkar"),
            copyright = listOf("Copyright (c) 2021 Rafael Lins"),
        ),
        LibraryLicense(
            name = "ZXing",
            license = LicenseId.APACHE_2, url = "https://github.com/zxing/zxing",
            platforms = setOf(A), groups = listOf("com.google.zxing"),
        ),

        // Android-only helpers pulled in by CameraX and Glance
        LibraryLicense(
            name = "Guava",
            license = LicenseId.APACHE_2, url = "https://github.com/google/guava",
            platforms = setOf(A), groups = listOf("com.google.guava"),
        ),
        LibraryLicense(
            name = "Dagger",
            license = LicenseId.APACHE_2, url = "https://github.com/google/dagger",
            platforms = setOf(A), groups = listOf("com.google.dagger"),
        ),
        LibraryLicense(
            name = "Jakarta Dependency Injection",
            license = LicenseId.APACHE_2, url = "https://github.com/jakartaee/inject",
            platforms = setOf(A), groups = listOf("jakarta.inject"),
            notice = "jakarta.inject-api-NOTICE.md",
        ),
        LibraryLicense(
            name = "javax.inject",
            license = LicenseId.APACHE_2, url = "https://github.com/javax-inject/javax-inject",
            platforms = setOf(A), groups = listOf("javax.inject"),
        ),
        LibraryLicense(
            name = "AutoValue annotations",
            license = LicenseId.APACHE_2, url = "https://github.com/google/auto",
            platforms = setOf(A), groups = listOf("com.google.auto.value"),
        ),
        LibraryLicense(
            name = "Error Prone annotations",
            license = LicenseId.APACHE_2, url = "https://github.com/google/error-prone",
            platforms = setOf(A), groups = listOf("com.google.errorprone"),
        ),
        LibraryLicense(
            name = "JSR 305 annotations",
            license = LicenseId.APACHE_2, url = "https://github.com/amaembo/jsr-305",
            platforms = setOf(A), groups = listOf("com.google.code.findbugs"),
        ),
        LibraryLicense(
            name = "Checker Framework qualifiers",
            license = LicenseId.MIT, url = "https://github.com/typetools/checker-framework",
            platforms = setOf(A), groups = listOf("org.checkerframework"),
            copyright = listOf("Copyright 2004-present by the Checker Framework developers"),
        ),
        LibraryLicense(
            name = "JSpecify",
            license = LicenseId.APACHE_2, url = "https://github.com/jspecify/jspecify",
            platforms = setOf(A, D), groups = listOf("org.jspecify"),
        ),
        LibraryLicense(
            name = "SLF4J",
            license = LicenseId.MIT, url = "https://www.slf4j.org",
            platforms = setOf(A, D), groups = listOf("org.slf4j"),
            copyright = listOf("Copyright (c) 2004-2023 QOS.ch"),
        ),

        // Linux desktop
        LibraryLicense(
            name = "dbus-java",
            license = LicenseId.MIT, url = "https://github.com/hypfvieh/dbus-java",
            platforms = setOf(D), groups = listOf("com.github.hypfvieh"),
            copyright = listOf("Copyright (c) the dbus-java authors (David M., Matthew Johnson and contributors)"),
        ),
        LibraryLicense(
            name = "OpenJDK (Eclipse Temurin), in the AppImage",
            license = LicenseId.GPL_2_CE, url = "https://openjdk.org/legal/gplv2+ce.html",
            platforms = setOf(D),
        ),
    )
}
