import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Release signing (optional). Values come from environment variables (CI, one-off builds) or from
// keystore.properties at the repository root (git-ignored); env vars win. The keystore itself lives
// OUTSIDE the repo. When nothing is configured, release builds are simply unsigned (PR CI, F-Droid).
// See docs/release.md.
val keystoreProps = Properties().apply {
    val text = providers.fileContents(rootProject.layout.projectDirectory.file("keystore.properties")).asText.orNull
    if (text != null) load(text.reader())
}
fun signingValue(env: String, prop: String): String? =
    providers.environmentVariable(env).orNull?.takeIf { it.isNotBlank() }
        ?: keystoreProps.getProperty(prop)?.takeIf { it.isNotBlank() }
val releaseStoreFile = signingValue("DOSIS_KEYSTORE_FILE", "storeFile")

android {
    namespace = "com.hazzatur.dosis"
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        applicationId = "com.hazzatur.dosis"
        minSdk = 26
        targetSdk = 37
        // Literals on purpose: F-Droid's checkupdates parses them. Scheme: major*10000 + minor*100 + patch.
        versionCode = 800
        versionName = "0.8.0"
    }

    signingConfigs {
        if (releaseStoreFile != null) {
            create("release") {
                storeFile = rootProject.file(releaseStoreFile)
                storePassword = signingValue("DOSIS_KEYSTORE_PASSWORD", "storePassword")
                keyAlias = signingValue("DOSIS_KEY_ALIAS", "keyAlias")
                keyPassword = signingValue("DOSIS_KEY_PASSWORD", "keyPassword")
                // minSdk 26: v2 + v3 cover every supported device; v1 (JAR signing) only adds bytes.
                enableV1Signing = false
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    // No Google-encrypted dependency metadata block in APK/AAB: F-Droid rejects it and it is opaque to users.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    flavorDimensions += "distribution"
    productFlavors {
        create("foss") {
            dimension = "distribution"
            isDefault = true
        }
        create("gms") {
            dimension = "distribution"
            applicationIdSuffix = ".gms"
        }
    }

    lint {
        lintConfig = file("lint.xml")
        abortOnError = true
        warningsAsErrors = false
        sarifReport = true
        // Lint the shared UI module too (NewApi, Compose checks): its code runs in this APK.
        checkDependencies = true
    }
    // The doctor report can be written in a language other than the app's (ReportContent), so every phone must
    // keep values-es: no per-language splits in the Play bundle.
    bundle {
        language { enableSplit = false }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfigs.findByName("release")?.let { signingConfig = it }
            // No META-INF/version-control-info.textproto: keeps the APK identical whether it is built from a
            // git checkout, a source tarball or a dirty tree (reproducible builds, see docs/release.md).
            vcsInfo { include = false }
        }
    }

    // Personal prescription seed lives in the git-ignored private/ folder; optional at build and run time.
    // DEBUG builds only: release APKs must never carry personal health data, even when built on this machine.
    // -PnoSeed=true leaves it out of debug builds too (screenshots, acceptance tests, anything shared).
    if (providers.gradleProperty("noSeed").orNull != "true") {
        sourceSets.getByName("debug").assets.directories.add(rootProject.file("private/assets").path)
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        optIn.addAll("kotlin.time.ExperimentalTime", "kotlin.uuid.ExperimentalUuidApi")
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(project(":ui"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.work)
    implementation(libs.datastore.preferences)
    implementation(libs.coroutines.android)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons.extended)
    implementation(libs.material.kolor)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.glance.appwidget)
    // QR scanner for sync pairing (v0.6): CameraX + zxing core, all Apache-2.0, no Google Play services.
    implementation(libs.camera.core)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.compose)
    implementation(libs.zxing.core)
    implementation(libs.biometric)
    implementation(libs.glance.material3)
    testImplementation(libs.junit)
    testImplementation(kotlin("test"))
    testImplementation(libs.coroutines.test)
    testImplementation(libs.work.testing)
}
