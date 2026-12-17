plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

application {
    mainClass.set("com.hazzatur.dosis.server.MainKt")
    applicationName = "dosis-server"
}

// Auth and rate limiting are implemented in-module (App.kt / RateLimiter.kt), so the
// ktor-server-auth and ktor-server-rate-limit plugins are not needed.
dependencies {
    implementation(libs.ktor.server.core)
    // `gen-token --qr`: terminal QR of the connect code (MIT); zxing decodes it back in tests.
    implementation(libs.qrcode.kotlin)
    testImplementation(libs.zxing.core)
    implementation(libs.ktor.server.cio)
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.server.status.pages)
    implementation(libs.ktor.server.call.logging)
    implementation(libs.ktor.server.body.limit)
    implementation(libs.ktor.serialization.json)
    implementation(libs.serialization.json)
    implementation(libs.sqlite.jdbc)
    implementation(libs.logback)
    testImplementation(kotlin("test"))
    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.ktor.client.content.negotiation)
}

// LICENSE and the third-party notices travel with every server distribution (installDist, distTar, distZip).
distributions {
    main {
        contents {
            from(rootProject.layout.projectDirectory.file("LICENSE"))
            from(layout.projectDirectory.file("THIRD_PARTY_NOTICES.txt"))
        }
    }
}

tasks.test {
    useJUnitPlatform()
    // The frozen wire-format fixture shared with :shared's tests.
    val golden = rootProject.layout.projectDirectory.file("protocol/sync-v1-golden.json")
    inputs.file(golden).withPropertyName("syncGolden").withPathSensitivity(PathSensitivity.NONE)
    systemProperty("dosis.golden", golden.asFile.absolutePath)
    // v0.7 additive fixture (person table + person fields), shared with :shared's PersonRecordGoldenTest.
    val personGolden = rootProject.layout.projectDirectory.file("protocol/person-record-golden.json")
    inputs.file(personGolden).withPropertyName("personGolden").withPathSensitivity(PathSensitivity.NONE)
    systemProperty("dosis.personGolden", personGolden.asFile.absolutePath)
}
