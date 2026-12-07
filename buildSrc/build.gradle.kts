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
dependencies {
    // .proto schema loader used to check the App Bundle's protobuf files (AabVerifier)
    implementation("com.squareup.wire:wire-schema-jvm:5.5.1")
}
