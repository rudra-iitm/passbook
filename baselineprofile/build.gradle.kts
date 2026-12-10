// Drives the app from outside on a device: writes the baseline profile (BaselineProfileGenerator) and times cold start with and
// without it (StartupBenchmark). Nothing here ships in the app. See docs/performance/STARTUP.md for how to run it.
plugins {
    id("com.android.test")
    id("org.jetbrains.kotlin.android")
    id("androidx.baselineprofile")
}

android {
    namespace = "app.passbook.baselineprofile"
    compileSdk = 36
    defaultConfig {
        minSdk = 29
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // The emulator is where this is run; Macrobenchmark refuses one unless told that its numbers are understood to be rough.
        testInstrumentationRunnerArguments["androidx.benchmark.suppressErrors"] = "EMULATOR"
    }
    // The app's `perf` build type: non-debuggable and signed with the debug key, so it installs without the owner's release key.
    // The plugin adds `nonMinifiedPerf` (used to collect the profile) and `benchmarkPerf` (shrunk like release, used to time it).
    buildTypes { create("perf") { matchingFallbacks += "debug" } }
    targetProjectPath = ":app"
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

// Generation and benchmarks run against a device that is already connected, never a Gradle Managed Device.
baselineProfile { useConnectedDevices = true }

dependencies {
    implementation("androidx.test.ext:junit:1.2.1")
    implementation("androidx.test.uiautomator:uiautomator:2.3.0")
    implementation("androidx.benchmark:benchmark-macro-junit4:1.4.1")
}
