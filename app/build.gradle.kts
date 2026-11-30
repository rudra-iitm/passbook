plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}
android {
    namespace = "app.passbook"
    compileSdk = 35
    defaultConfig {
        applicationId = "app.passbook"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "0.1"
    }
    buildTypes {
        // The debug build with the debugger switched off, signed with the debug key: what the app's speed is really like.
        // Debuggable builds run Compose several times slower, so smoothness is judged on this one.
        create("perf") {
            initWith(getByName("debug"))
            isDebuggable = false
            matchingFallbacks.add("debug")
        }
        release { isMinifyEnabled = false }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    buildFeatures { compose = true }
    testOptions { unitTests.all { it.testLogging { showStandardStreams = true } } }
}
// Room writes each database version's exact schema here. The files are part of the source: migrations are checked against them.
ksp { arg("room.schemaLocation", "$projectDir/schemas") }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies {
    val bom = platform("androidx.compose:compose-bom:2025.02.00")
    implementation(bom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("com.airbnb.android:lottie-compose:6.6.2")   // plays designer-made animations (Airbnb's open-source player)
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    // 1.5 carries the Material 3 Expressive wavy progress indicators; the BOM still pins 1.4.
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
}
