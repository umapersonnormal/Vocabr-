import java.security.SecureRandom
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm")
}

/*
 * Android app module built without the Android Gradle Plugin (the Android SDK download host is not reachable
 * in the build environment). Kotlin sources are compiled against the platform android.jar (API 36), dexed with
 * the official D8 (r8lib.jar from Google's R8 release bucket), and packaged/signed by buildSrc/ApkPackager
 * (binary manifest + resources.arsc writer, apksig v1+v2 signing). Run tools/fetch-build-tools.sh first.
 */
val androidJar = rootProject.file("third_party/android-36/android.jar")
val r8Jar = rootProject.file("third_party/r8/r8lib.jar")
val appVersionCode = 10
val appVersionName = "0.9.0"
val minSdk = 26
val targetSdk = 36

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
    systemProperty("vokanta.screenshots", layout.buildDirectory.dir("screenshots").get().asFile.path)
    jvmArgs("-Dfile.encoding=UTF-8")
    systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
    systemProperty("robolectric.dependency.repo.id", "gcs-central")
    testLogging { events("failed", "passed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL; showStandardStreams = true }
}

// Copyright notices and license texts required by the reused components ship inside the app (Settings > Licenses and credits).
tasks.named<ProcessResources>("processResources") {
    from(rootProject.file("LICENCAS_E_CREDITOS.txt")) { into("com/vokanta/app/legal") }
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
    val unsigned = layout.buildDirectory.file("outputs/apk/vokanta-unsigned.apk")
    val signed = layout.buildDirectory.file("outputs/apk/vokanta-$appVersionName.apk")
    inputs.files(dex, configurations.runtimeClasspath, file("src/main/res/ic_launcher.png"))
    outputs.files(unsigned, signed)
    doLast {
        val input = ApkPackager.Input(
            androidJar, "com.vokanta.app", appVersionCode, appVersionName, minSdk, targetSdk,
            layout.buildDirectory.dir("dex").get().asFile, file("src/main/res/ic_launcher.png"), "Vokanta",
            listOf(appJar.get().archiveFile.get().asFile) + configurations.runtimeClasspath.get().files.filter { it.name.endsWith(".jar") },
            "com.vokanta.app.MainActivity",
        )
        ApkPackager.buildUnsigned(input, unsigned.get().asFile)
        val pw = (project.findProperty("vokanta.keystorePassword") as String?) ?: "vokanta-local"
        val ks = File((project.findProperty("vokanta.keystore") as String?) ?: (System.getProperty("user.home") + "/.vokanta/vokanta-signing.p12"))
        ApkPackager.ensureKeystore(ks, pw)
        ApkPackager.sign(unsigned.get().asFile, signed.get().asFile, ks, pw, minSdk)
    }
}

/*
 * Android App Bundle for Google Play, signed with the upload key. The upload key is the developer's own:
 * -Pvokanta.uploadKeystore=/path/upload.p12 and the password in -Pvokanta.uploadKeystorePassword or VOKANTA_UPLOAD_PASSWORD.
 * Without them, ~/.vokanta/vokanta-upload.p12 is used (created on first use, password in ~/.vokanta/vokanta-upload.password).
 * Keep that file and password safe: every update sent to Play must be signed with the same upload key.
 */
val bundleAab by tasks.registering {
    group = "android"
    dependsOn(dex)
    val aab = layout.buildDirectory.file("outputs/bundle/vokanta-$appVersionName.aab")
    inputs.files(dex, configurations.runtimeClasspath, file("src/main/res/ic_launcher.png"))
    outputs.file(aab)
    doLast {
        val input = ApkPackager.Input(
            androidJar, "com.vokanta.app", appVersionCode, appVersionName, minSdk, targetSdk,
            layout.buildDirectory.dir("dex").get().asFile, file("src/main/res/ic_launcher.png"), "Vokanta",
            listOf(appJar.get().archiveFile.get().asFile) + configurations.runtimeClasspath.get().files.filter { it.name.endsWith(".jar") },
            "com.vokanta.app.MainActivity",
        )
        val out = aab.get().asFile
        AabPackager.build(input, out)
        val home = File(System.getProperty("user.home"), ".vokanta")
        val ks = File((project.findProperty("vokanta.uploadKeystore") as String?) ?: File(home, "vokanta-upload.p12").path)
        val pwFile = File(home, "vokanta-upload.password")
        val pw = (project.findProperty("vokanta.uploadKeystorePassword") as String?) ?: System.getenv("VOKANTA_UPLOAD_PASSWORD")
            ?: pwFile.takeIf { it.isFile }?.readText()?.trim()
            ?: run {
                check(!ks.isFile) { "Senha da chave de upload ausente: use -Pvokanta.uploadKeystorePassword ou VOKANTA_UPLOAD_PASSWORD" }
                val r = SecureRandom()
                val p = (1..24).map { "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789"[r.nextInt(56)] }.joinToString("")
                home.mkdirs(); pwFile.writeText(p); pwFile.setReadable(false, false); pwFile.setReadable(true, true); p
            }
        ApkPackager.ensureKeystore(ks, pw, alias = "upload", cn = "Vokanta upload key")
        AabPackager.sign(out, ks, pw, "upload")
    }
}

/** Decodes the bundle with the official .proto schemas and compares it with the APK (see buildSrc/AabVerifier). */
val verifyAab by tasks.registering {
    group = "verification"
    dependsOn(bundleAab, packageApk)
    doLast {
        val input = ApkPackager.Input(
            androidJar, "com.vokanta.app", appVersionCode, appVersionName, minSdk, targetSdk,
            layout.buildDirectory.dir("dex").get().asFile, file("src/main/res/ic_launcher.png"), "Vokanta", emptyList(), "com.vokanta.app.MainActivity",
        )
        val res = ApkPackager.resources(input)
        val (_, ids) = ArscWriter.write(input.packageName, res)
        AabVerifier.verify(layout.buildDirectory.file("outputs/bundle/vokanta-$appVersionName.aab").get().asFile,
            ApkPackager.manifest(input, ids), ApkPackager.attrIds(input), res, ids,
            layout.buildDirectory.file("outputs/apk/vokanta-$appVersionName.apk").get().asFile)
    }
}

tasks.register("assembleApk") {
    group = "android"
    dependsOn(packageApk)
}
