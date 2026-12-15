import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.multiplatform)
}

// The music library, shared with the Android app.
kotlin { sourceSets["main"].kotlin.srcDir(rootProject.file("shared/src/main/kotlin")) }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }

val hostOs = System.getProperty("os.name").lowercase()
val hostArch = System.getProperty("os.arch").lowercase().let { if (it == "aarch64" || it == "arm64") "arm64" else "x64" }
// FFmpeg (through JavaCV) plays video and music; only this OS's native build is bundled.
val javacppPlatform = when {
    "windows" in hostOs -> "windows-x86_64"
    "mac" in hostOs -> if (hostArch == "arm64") "macosx-arm64" else "macosx-x86_64"
    else -> if (hostArch == "arm64") "linux-arm64" else "linux-x86_64"
}
val javacvVersion = "1.5.14"
val ffmpegVersion = "8.1.2-$javacvVersion"
dependencies {
    implementation(compose.desktop.currentOs)
    // Newer than the plugin's own choice: it has the Material 3 Expressive components.
    implementation("org.jetbrains.compose.material3:material3:1.12.0-alpha03")
    implementation(compose.materialIconsExtended)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.kotlinx.serialization.json)
    // Material You color math: builds the color scheme from the desktop's accent color.
    implementation("com.materialkolor:material-color-utilities:5.0.1")
    // Talks to the Nextcloud server (WebDAV), shared with the Android app.
    implementation(libs.okhttp)
    // Built-in players: FFmpeg for video and audio (FLAC, Opus, MP3, AAC, MKV, WebM, H.264/HEVC…)
    // via JavaCV's frame grabber, without JavaCV's computer-vision extras.
    implementation("org.bytedeco:javacv:$javacvVersion") { isTransitive = false }
    implementation("org.bytedeco:javacpp:$javacvVersion")
    implementation("org.bytedeco:javacpp:$javacvVersion:$javacppPlatform")
    implementation("org.bytedeco:ffmpeg:$ffmpegVersion")
    implementation("org.bytedeco:ffmpeg:$ffmpegVersion:$javacppPlatform")
    // Calls libass (styled subtitles, see packaging/libass).
    implementation("net.java.dev.jna:jna:5.19.1")
    // D-Bus, for the tray icon and notifications on Linux.
    implementation("com.github.hypfvieh:dbus-java-core:5.2.2")
    implementation("com.github.hypfvieh:dbus-java-transport-native-unixsocket:5.2.2")
    runtimeOnly("org.slf4j:slf4j-nop:2.0.17") // (its logging goes nowhere)
    // Built-in PDF viewer.
    implementation("org.apache.pdfbox:pdfbox:3.0.8")
    // Folder downloads: a .tar.zst of the folder.
    implementation("org.apache.commons:commons-compress:1.28.0")
    implementation("com.github.luben:zstd-jni:1.6.0-1")
    testImplementation(kotlin("test-junit"))
}

compose.desktop {
    application {
        mainClass = "io.github.chibisueru.hexcloud.desktop.MainKt"
        // The bundled runtime is the JetBrains Runtime 25, downloaded (see settings.gradle.kts): on
        // Wayland it can make native Wayland windows, so drag and drop with Wayland apps works.
        javaHome = javaToolchains.launcherFor {
            languageVersion.set(JavaLanguageVersion.of(25))
            vendor.set(JvmVendorSpec.JETBRAINS)
        }.get().metadata.installationPath.asFile.absolutePath
        jvmArgs += listOf(
            "-Xmx1g",
            // After a crash in native code writing the report can hang, leaving a dead window: give up on it soon.
            "-XX:ErrorLogTimeout=10",
            "-Dhexcloud.version=${providers.gradleProperty("app.versionName").get()}",
            "--enable-native-access=ALL-UNNAMED",
            // Lets the app set its X11/XWayland window class, so the dock shows the right icon.
            "--add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED",
        )
        nativeDistributions {
            // libass, when packaging/libass/build.sh has made it. Without it styled subtitles are plain text.
            appResourcesRootDir.set(layout.projectDirectory.dir("native"))
            targetFormats(TargetFormat.Deb, TargetFormat.Rpm, TargetFormat.Msi, TargetFormat.Dmg)
            packageName = "HexCloud"
            packageVersion = providers.gradleProperty("app.versionName").get()
            description = "Files, music and videos from your own Nextcloud server"
            vendor = "Chibisueru"
            copyright = "© 2026 Chibisueru"
            modules("java.naming", "java.logging", "jdk.unsupported", "jdk.crypto.ec", "jdk.net", "jdk.security.auth")

            linux {
                packageName = "hex-cloud"
                iconFile.set(project.file("icons/icon.png"))
                debMaintainer = "Chibisueru <noreply@github.com>"
                appCategory = "Network"
                menuGroup = "Network;FileTransfer"
                shortcut = true
                rpmLicenseType = "Unspecified"
            }
            macOS {
                // macOS refuses a version whose first number is 0 ("0.1.0"), so the app bundle counts from 1
                // while it is: 0.1.0 is 1.1.0 there. The app itself still shows its real version.
                val v = providers.gradleProperty("app.versionName").get()
                packageVersion = if (v.startsWith("0.")) "1." + v.removePrefix("0.") else v
                iconFile.set(project.file("icons/icon.icns"))
                bundleID = "io.github.chibisueru.hexcloud"
                dockName = "HexCloud"
                appCategory = "public.app-category.productivity"
                minimumSystemVersion = "11.0"
            }
            windows {
                iconFile.set(project.file("icons/icon.ico"))
                menuGroup = "HexCloud"
                menu = true
                shortcut = true
                dirChooser = true
                perUserInstall = true
                // Must stay the same forever: lets new versions upgrade the installed one.
                upgradeUuid = "3295d81e-da1b-4726-998d-b0c9afecd17b"
            }
        }
        buildTypes.release.proguard { isEnabled.set(false) }
    }
}

// The tests use the bundled libass too.
val nativeDir: String = layout.projectDirectory.dir("native/" + (if ("windows" in hostOs) "windows-" else if ("mac" in hostOs) "macos-" else "linux-") + hostArch).asFile.absolutePath
tasks.test {
    // Never the user's own session and settings.
    systemProperty("hexcloud.home", layout.buildDirectory.dir("test-home").get().asFile.absolutePath)
    systemProperty("compose.application.resources.dir", nativeDir)
}

// Headless screenshots of the main screens (for checking the UI without a display).
tasks.register<JavaExec>("screenshots") {
    dependsOn("testClasses")
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("io.github.chibisueru.hexcloud.desktop.ScreenshotsKt")
    val home = layout.buildDirectory.dir("screenshot-home").get().asFile
    systemProperty("hexcloud.home", home.absolutePath)
    systemProperty("java.awt.headless", "true")
    systemProperty("compose.application.resources.dir", nativeDir)
    args(layout.buildDirectory.dir("screenshots").get().asFile.absolutePath, providers.gradleProperty("shotMode").getOrElse(""))
}
