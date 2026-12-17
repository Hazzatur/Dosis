plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

kotlin {
    jvm { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

    android {
        namespace = "com.hazzatur.dosis.shared"
        compileSdk = 37
        minSdk = 26
    }

    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs { browser() }


    compilerOptions {
        optIn.addAll("kotlin.time.ExperimentalTime", "kotlin.uuid.ExperimentalUuidApi")
    }

    sourceSets {
        commonMain.dependencies {
            api(libs.room.runtime)
            api(libs.coroutines.core)
            api(libs.serialization.json)
            api(libs.datetime)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.serialization.json)
        }
        androidMain.dependencies {
            api(libs.sqlite.bundled)
            implementation(libs.ktor.client.okhttp)
        }
        jvmMain.dependencies {
            api(libs.sqlite.bundled)
            implementation(libs.ktor.client.okhttp)
        }
        wasmJsMain.dependencies {
            api(libs.sqlite.web)
            api(libs.kotlinx.browser)
            implementation(libs.ktor.client.js)
            // kotlinx-datetime on wasmJs only knows UTC and SYSTEM without this database; 2.x, NOT 3.x
            // (kotlinx-datetime 0.8.0 pins @js-joda/core 3.2.0; timezone 3.x needs core >= 5.7).
            implementation(npm("@js-joda/timezone", "2.22.0"))
        }
        jvmTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.coroutines.test)
            implementation(libs.sqlite.bundled)
            implementation(libs.ktor.client.mock)
            implementation(libs.room.testing)
            implementation(libs.junit)
        }
    }
}

dependencies {
    add("kspAndroid", libs.room.compiler)
    add("kspJvm", libs.room.compiler)
    add("kspWasmJs", libs.room.compiler)
}

room3 {
    schemaDirectory("$projectDir/schemas")
}

tasks.withType<JavaCompile>().configureEach {
    sourceCompatibility = "17"
    targetCompatibility = "17"
}
