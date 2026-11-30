import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}
android {
    namespace = "app.passbook"
    compileSdk = 36
    defaultConfig {
        applicationId = "app.passbook"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
    }
    signingConfigs {
        // Never in the repository: keystore.properties names a keystore file and its passwords, and both stay on this machine.
        val props = rootProject.file("keystore.properties").takeIf { it.exists() }?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }
        if (props != null) create("release") {
            storeFile = rootProject.file(props.getProperty("storeFile"))
            storePassword = props.getProperty("storePassword")
            keyAlias = props.getProperty("keyAlias")
            keyPassword = props.getProperty("keyPassword")
        }
    }
    buildTypes {
        // The debug build with the debugger switched off, signed with the debug key: what the app's speed is really like.
        // Debuggable builds run Compose several times slower, so smoothness is judged on this one.
        create("perf") {
            initWith(getByName("debug"))
            isDebuggable = false
            matchingFallbacks.add("debug")
            // Shrunk exactly as the release build is, so what R8 does to the app can be run and checked without a release key.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // The build for everyday use: unused code and resources are stripped and names shortened. It is signed with your own key
        // when keystore.properties is present (see RELEASE.md); without that file it is built unsigned, so the build still checks.
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    buildFeatures { compose = true }
    testOptions { unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.testLogging { showStandardStreams = true }
            // `-PrecordShots` redraws the kept pictures; without it every screenshot test compares against them and fails on a difference.
            it.systemProperty(if (project.hasProperty("recordShots")) "roborazzi.test.record" else "roborazzi.test.verify", "true")
        } }
}
// Room writes each database version's exact schema here. The files are part of the source: migrations are checked against them.
ksp { arg("room.schemaLocation", "$projectDir/schemas") }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies {
    val bom = platform("androidx.compose:compose-bom:2025.02.00")
    implementation(bom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    // 1.5 carries the Material 3 Expressive wavy progress indicators; the BOM still pins 1.4. The stable 1.5.0 needs AGP 9.1 and compileSdk 37.
    implementation("androidx.compose.material3:material3:1.5.0-alpha18")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.7")
    implementation("androidx.room:room-runtime:2.8.4")
    implementation("androidx.room:room-ktx:2.8.4")
    ksp("androidx.room:room-compiler:2.8.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0")
    implementation("com.google.android.gms:play-services-auth:21.3.0")
    implementation("com.google.mlkit:genai-prompt:1.0.0-beta4")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    testImplementation("junit:junit:4.13.2")
    // The Android jar's org.json is an empty stub in unit tests; this is the real one, so the Drive client can be tested against a local server.
    testImplementation("org.json:json:20240303")
    // Runs Android code on the JVM, so the whole ledger build can be tested against a real (in-memory) Room database.
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    // Draws real screens on the JVM and compares them with pictures kept in src/test/snapshots.
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.26.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.26.0")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
