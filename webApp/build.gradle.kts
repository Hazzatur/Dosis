// Dosis for the web: the shared Compose UI (:ui) on Kotlin/Wasm, data in the browser (Room over our own SQLite
// worker on OPFS, opfs-sahpool VFS). Static files only: `./gradlew :webApp:wasmJsBrowserDistribution`, then
// scripts/web-dist.sh packs dist/dosis-web-<version>.tar.gz. See docs/web.md.
@file:OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
}

kotlin {
    wasmJs {
        outputModuleName = "dosis"
        browser {
            commonWebpackConfig {
                outputFileName = "dosis.js"
                sourceMaps = false
            }
        }
        binaries.executable()
    }

    compilerOptions {
        optIn.addAll("kotlin.time.ExperimentalTime", "kotlin.uuid.ExperimentalUuidApi", "kotlin.js.ExperimentalWasmJsInterop")
    }

    sourceSets {
        wasmJsMain.dependencies {
            implementation(project(":ui"))
            // The web app's own Compose resources (v0.7 person texts on alarm cards and notifications).
            implementation(libs.cmp.components.resources)
            implementation(libs.kotlinx.browser)
            // Our SQLite worker (Apache-2.0, adapted from androidx's reference worker) and its pinned SQLite build.
            implementation(npm("dosis-sqlite-worker", project.file("sqlite-worker")))
            implementation(npm("@sqlite.org/sqlite-wasm", "3.55.0-build1"))
        }
    }
}

compose.resources {
    packageOfResClass = "com.hazzatur.dosis.web.res"
    generateResClass = always
}
