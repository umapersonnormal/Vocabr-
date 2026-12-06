pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}
dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}
rootProject.name = "vocabr"
include(":core", ":app")
// Test-only shim (see testing/androidx-test-monitor/build.gradle.kts); included when its sources were fetched.
if (file("third_party/android-test-src/runner/monitor/java").isDirectory) {
    include(":androidx-test-monitor")
    project(":androidx-test-monitor").projectDir = file("testing/androidx-test-monitor")
}
