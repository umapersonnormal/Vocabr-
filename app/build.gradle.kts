import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm")
}

/*
 * Android app module built without the Android Gradle Plugin (the Android SDK download host is not reachable
 * in the build environment). Kotlin sources are compiled against the platform android.jar (API 34), dexed with
 * the official D8 (r8lib.jar from Google's R8 release bucket), and packaged/signed by buildSrc/ApkPackager
 * (binary manifest + resources.arsc writer, apksig v1+v2 signing). Run tools/fetch-build-tools.sh first.
 */
val androidJar = rootProject.file("third_party/android-34/android.jar")
val r8Jar = rootProject.file("third_party/r8/r8lib.jar")
val appVersionCode = 7
val appVersionName = "0.7.0"
val minSdk = 26
val targetSdk = 34

kotlin {
    jvmToolchain(21)
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_1_8)
        freeCompilerArgs.addAll("-Xlambdas=class", "-Xsam-conversions=class", "-Xstring-concat=inline", "-Xno-param-assertions", "-Xno-call-assertions")
    }
}
java {
    sourceCompatibility = JavaVersion.VERSION_1_8
    targetCompatibility = JavaVersion.VERSION_1_8
}

evaluationDependsOn(":core")

dependencies {
    compileOnly(files(androidJar))
    implementation(project(":core"))
    testCompileOnly(files(androidJar))
    testRuntimeOnly(files(androidJar))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16") { exclude(group = "androidx.test", module = "monitor"); exclude(group = "androidx.test.espresso") }
    if (rootProject.findProject(":androidx-test-monitor") != null) testImplementation(project(":androidx-test-monitor"))
    testImplementation(rootProject.project(":core").extensions.getByType<SourceSetContainer>()["test"].output)
}

tasks.test {
    useJUnit()
    maxHeapSize = (project.findProperty("testHeap") as String?) ?: "3g"
    systemProperty("vocab.screenshots", layout.buildDirectory.dir("screenshots").get().asFile.path)
    jvmArgs("-Dfile.encoding=UTF-8")
    systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
    systemProperty("robolectric.dependency.repo.id", "gcs-central")
    testLogging { events("failed", "passed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL; showStandardStreams = true }
}

val appJar = tasks.named<Jar>("jar")

val dex by tasks.registering(JavaExec::class) {
    group = "android"
    dependsOn(appJar, configurations.runtimeClasspath)
    val outDir = layout.buildDirectory.dir("dex")
    inputs.files(appJar.map { it.archiveFile }, configurations.runtimeClasspath)
    outputs.dir(outDir)
    classpath = files(r8Jar)
    mainClass.set("com.android.tools.r8.D8")
    doFirst {
        val o = outDir.get().asFile
        o.deleteRecursively(); o.mkdirs()
        args = listOf("--release", "--min-api", "$minSdk", "--lib", androidJar.path, "--output", o.path) +
            appJar.get().archiveFile.get().asFile.path + configurations.runtimeClasspath.get().files.map { it.path }
    }
}

val packageApk by tasks.registering {
    group = "android"
    dependsOn(dex)
    val unsigned = layout.buildDirectory.file("outputs/apk/vocab-unsigned.apk")
    val signed = layout.buildDirectory.file("outputs/apk/vocab-$appVersionName.apk")
    inputs.files(dex, configurations.runtimeClasspath, file("src/main/res/ic_launcher.png"))
    outputs.files(unsigned, signed)
    doLast {
        val input = ApkPackager.Input(
            androidJar, "com.vocab.app", appVersionCode, appVersionName, minSdk, targetSdk,
            layout.buildDirectory.dir("dex").get().asFile, file("src/main/res/ic_launcher.png"), "Vocab",
            listOf(appJar.get().archiveFile.get().asFile) + configurations.runtimeClasspath.get().files.filter { it.name.endsWith(".jar") },
            "com.vocab.app.MainActivity",
        )
        ApkPackager.buildUnsigned(input, unsigned.get().asFile)
        val pw = (project.findProperty("vocab.keystorePassword") as String?) ?: "vocab-local"
        val ks = File((project.findProperty("vocab.keystore") as String?) ?: (System.getProperty("user.home") + "/.vocab/vocab-signing.p12"))
        ApkPackager.ensureKeystore(ks, pw)
        ApkPackager.sign(unsigned.get().asFile, signed.get().asFile, ks, pw, minSdk)
    }
}

tasks.register("assembleApk") {
    group = "android"
    dependsOn(packageApk)
}
