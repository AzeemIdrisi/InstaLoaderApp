import java.util.Properties

plugins {
    id("instaloader.android.library")
    id("instaloader.hilt")
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.chaquopy)
}

// Optional: path to a host Python matching the app's Python version.
// Set chaquopy.buildPython in local.properties or CHAQUOPY_BUILD_PYTHON in the environment.
val buildPythonPath: String? = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use(::load)
}.getProperty("chaquopy.buildPython") ?: System.getenv("CHAQUOPY_BUILD_PYTHON")

android {
    defaultConfig {
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }
}

chaquopy {
    defaultConfig {
        version = "3.15"
        buildPythonPath?.let { buildPython(it) }
        pip {
            // Built-in engine versions. Newer ones can be installed at runtime from PyPI.
            install("instaloader==4.16.1")
            install("gallery-dl==1.32.23")
            install("yt-dlp==2026.12.12")
            // Their dependencies, pinned because engine updates are checked against these versions
            // (Requirements.BUNDLED).
            install("requests==2.34.2")
            install("urllib3==2.8.1")
            install("certifi==2026.11.20")
            install("idna==3.22")
            install("charset-normalizer==3.5.3")
        }
    }
}

dependencies {
    api(project(":core:model"))
    implementation(project(":core:common"))
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
}

// Runs the Python unit tests with the host interpreter as part of `check`.
val pythonUnitTest = tasks.register<Exec>("pythonUnitTest") {
    group = "verification"
    description = "Runs unittest over src/test/python."
    commandLine(buildPythonPath ?: "python3", "-m", "unittest", "discover", "-s", "src/test/python", "-p", "test_*.py")
    inputs.dir("src/main/python")
    inputs.dir("src/test/python")
}

tasks.named("check") {
    dependsOn(pythonUnitTest)
}
