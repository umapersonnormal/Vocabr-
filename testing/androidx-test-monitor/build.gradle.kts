plugins {
    kotlin("jvm")
    `java-library`
}
/*
 * Test-only build of androidx.test:monitor from its Apache-2.0 sources (github.com/android/android-test,
 * fetched by tools/fetch-test-deps.sh) because Google's Maven repository is not reachable here.
 * Robolectric needs it at test time; it is never packaged in the APK.
 * Like the upstream Bazel build, MonitoringInstrumentation is compiled against the "hidden" stub of
 * ExposedInstrumentationApi while the "runtime" variant is the one packaged.
 */
val androidJar = rootProject.file("third_party/android-34/android.jar")
group = "androidx.test"
version = "1.8.0"
kotlin { jvmToolchain(21) }
java { sourceCompatibility = JavaVersion.VERSION_1_8; targetCompatibility = JavaVersion.VERSION_1_8 }
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_1_8) } }
val monitorSrc = rootProject.file("third_party/android-test-src/runner/monitor/java")

val shims by sourceSets.creating { java.srcDir("src/shims/java") }
val hidden by sourceSets.creating { java { srcDir(monitorSrc); include("androidx/test/internal/runner/hidden/**") } }
val runtimeApi by sourceSets.creating { java { srcDir(monitorSrc); include("androidx/test/internal/runner/runtime/**") } }
sourceSets["main"].java { srcDir(monitorSrc); exclude("androidx/test/internal/runner/hidden/**", "androidx/test/internal/runner/runtime/**") }

dependencies {
    "shimsCompileOnly"(files(androidJar))
    "hiddenCompileOnly"(files(androidJar)); "hiddenCompileOnly"(shims.output)
    "runtimeApiCompileOnly"(files(androidJar)); "runtimeApiCompileOnly"(shims.output)
    compileOnly(files(androidJar))
    compileOnly(hidden.output)
    implementation(shims.output)
    api("com.google.errorprone:error_prone_annotations:2.41.0")
}
tasks.jar { from(runtimeApi.output) { include("androidx/test/internal/runner/hidden/**") }; from(shims.output) }
