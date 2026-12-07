pluginManagement {
    repositories {
        // Google's mirror of Maven Central first (avoids repo1 rate limits), then the usual repositories.
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        gradlePluginPortal()
        mavenCentral()
    }
}
dependencyResolutionManagement {
    repositories {
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
    }
}
rootProject.name = "vokanta"
include(":core", ":app")
// Test-only shim (see testing/androidx-test-monitor/build.gradle.kts); included when its sources were fetched.
if (file("third_party/android-test-src/runner/monitor/java").isDirectory) {
    include(":androidx-test-monitor")
    project(":androidx-test-monitor").projectDir = file("testing/androidx-test-monitor")
}
