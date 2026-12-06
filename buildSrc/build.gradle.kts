plugins {
    `kotlin-dsl`
}
repositories {
    maven("https://maven-central.storage-download.googleapis.com/maven2/")
    mavenCentral()
    gradlePluginPortal()
}
dependencies {
    implementation("com.android.tools.build:apksig:2.3.0")
}
