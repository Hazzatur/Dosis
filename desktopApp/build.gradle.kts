// Dosis for the Linux desktop: the shared Compose UI (:ui) in a window + tray, with a reminder engine that runs
// while the app is open (see docs/desktop.md). Packaged as an AppImage by scripts/build-appimage.sh.
import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
}

kotlin {
    compilerOptions {
        optIn.addAll("kotlin.time.ExperimentalTime", "kotlin.uuid.ExperimentalUuidApi")
    }
}

dependencies {
    implementation(project(":ui"))
    // The desktop's own Compose resources (v0.7 person texts in notifications): composeResources/ in this module.
    implementation(libs.cmp.components.resources)
    // Explicit 1.13.0 coordinates (the plugin's compose.* shortcuts resolve older artifacts). Skiko for linux-x64.
    implementation(libs.cmp.desktop.linux.x64)
    implementation(libs.coroutines.swing)
    implementation(libs.sqlite.bundled)
    implementation(libs.datastore.preferences.core)
    implementation(libs.dbus.java.core)
    implementation(libs.dbus.java.transport.native.unixsocket)
    // dbus-java logs through SLF4J: no-op binding (Dosis logs codes itself; this also keeps message bodies out of stderr).
    runtimeOnly(libs.slf4j.nop)

    testImplementation(kotlin("test"))
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}

compose.resources {
    packageOfResClass = "com.hazzatur.dosis.desktop.res"
    generateResClass = always
}

val appVersion = "0.8.0"

compose.desktop {
    application {
        mainClass = "com.hazzatur.dosis.desktop.MainKt"
        jvmArgs += listOf(
            // WM_CLASS "dosis" (matches dosis.desktop's StartupWMClass; see Main.kt).
            "--add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED",
            // A crash must never leave a core dump with health data in it.
            "-XX:-CreateCoredumpOnCrash",
            "-Dfile.encoding=UTF-8",
            "-Xss2m",
        )
        nativeDistributions {
            targetFormats(TargetFormat.AppImage)
            packageName = "Dosis"
            packageVersion = appVersion
            description = "Medication reminder and tracker"
            vendor = "Dosis"
            licenseFile.set(rootProject.file("LICENSE"))
            // jdk.security.auth: dbus-java's EXTERNAL auth reads the uid through it; without it every D-Bus
            // connection fails in the packaged app only (spike L0e).
            modules(
                "java.desktop", "java.instrument", "java.logging", "java.management", "java.naming", "java.net.http",
                "java.prefs", "java.sql", "java.xml", "jdk.crypto.ec", "jdk.security.auth", "jdk.unsupported",
                "jdk.unsupported.desktop", "jdk.zipfs",
            )
            linux {
                iconFile.set(project.file("packaging/dosis.png"))
            }
        }
        buildTypes.release.proguard {
            // Room, dbus-java and DataStore use reflection; ProGuard was never verified for them (spike L0e).
            isEnabled.set(false)
        }
    }
}

tasks.test {
    useJUnit()
    // The D-Bus tests start their own private dbus-daemon on a short path socket; never the session bus.
    environment("DBUS_SESSION_BUS_ADDRESS", "")
    systemProperty("dosis.repoRoot", rootProject.layout.projectDirectory.asFile.absolutePath)
    inputs.dir(layout.projectDirectory.dir("src/main")).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("mainSources")
    systemProperty("java.awt.headless", "true")
    // Temporary files stay inside the build folder.
    val tmp = layout.buildDirectory.dir("tmp/test-io").get().asFile
    systemProperty("java.io.tmpdir", tmp.absolutePath)
    doFirst { tmp.mkdirs() }
}
