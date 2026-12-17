// Shared Compose Multiplatform UI for Android, Linux desktop (jvm) and web (wasmJs). See docs/PLAN.md (v0.5).
// The Android app keeps its own Android-only parts (reminders/**, widget/**, lock, setup wizard) and depends on this.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
}

kotlin {
    jvm { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

    android {
        // Not "com.hazzatur.dosis.ui": the app's own namespace is com.hazzatur.dosis and the R classes must not clash.
        namespace = "com.hazzatur.dosis.uikit"
        compileSdk { version = release(37) { minorApiLevel = 1 } }
        minSdk = 26
        // Compose resources are packaged as Android assets: without this every Res read throws at run time.
        androidResources { enable = true }
    }

    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs { browser() }

    compilerOptions {
        optIn.addAll("kotlin.time.ExperimentalTime", "kotlin.uuid.ExperimentalUuidApi")
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":shared"))
            api(libs.cmp.runtime)
            api(libs.cmp.foundation)
            api(libs.cmp.ui)
            api(libs.cmp.material3)
            api(libs.cmp.components.resources)
            api(libs.jb.lifecycle.viewmodel.compose)
            api(libs.jb.lifecycle.runtime.compose)
            api(libs.datastore.preferences.core)
            implementation(libs.material.kolor)
            // Show connect code: only the QR matrix encoder is used; drawing is a Compose Canvas (no java.awt).
            implementation(libs.qrcode.kotlin)
        }
        androidMain.dependencies {
            // BackHandler with today's semantics (predictive back) for PlatformBackHandler.
            implementation(libs.androidx.activity.compose)
        }
        jvmMain.dependencies {
            // PlatformBackHandler.jvm.kt (Esc = back on desktop); CMP's ui-desktop has it only at run time.
            implementation(libs.jb.navigationevent.compose)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.coroutines.test)
        }
        jvmTest.dependencies {
            implementation(libs.junit)
            implementation(libs.sqlite.bundled)
            implementation(libs.room.testing)
            implementation(libs.ktor.client.mock)
            implementation(libs.cmp.ui.test)
            implementation(libs.zxing.core)
            // Skiko native runtime for runComposeUiTest on the build host (tests only).
            implementation(libs.cmp.desktop.linux.x64)
        }
    }
}

compose.resources {
    publicResClass = true
    packageOfResClass = "com.hazzatur.dosis.ui.res"
    generateResClass = always
}

// i18n tests read both string trees as plain files: declare them as inputs so an edit always re-runs the tests.
tasks.named<Test>("jvmTest") {
    val androidRes = rootProject.layout.projectDirectory.dir("androidApp/src/main/res")
    val composeRes = layout.projectDirectory.dir("src/commonMain/composeResources")
    inputs.dir(androidRes).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("androidRes")
    inputs.dir(composeRes).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("composeRes")
    systemProperty("dosis.androidRes", androidRes.asFile.absolutePath)
    systemProperty("dosis.composeRes", composeRes.asFile.absolutePath)
    systemProperty("dosis.repoRoot", rootProject.layout.projectDirectory.asFile.absolutePath)
}
