pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "Passbook"
include(":app")
// Generates the baseline profile and times cold start on a device; see docs/performance/STARTUP.md.
include(":baselineprofile")
