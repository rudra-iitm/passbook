plugins {
    id("com.android.application") version "8.9.0" apply false
    id("org.jetbrains.kotlin.android") version "2.3.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.21" apply false
    id("com.google.devtools.ksp") version "2.3.6" apply false
    id("com.android.test") version "8.9.0" apply false
    // 1.4.1: the last stable release before the 1.5 line added AGP 9 support; built for AGP 8.x (recommended ceiling 9.0.0-alpha01).
    id("androidx.baselineprofile") version "1.4.1" apply false
}
