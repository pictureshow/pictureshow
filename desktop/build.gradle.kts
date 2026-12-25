import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

plugins {
    kotlin("jvm")
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    id("org.jetbrains.compose") version "1.12.2"
    id("com.mikepenz.aboutlibraries.plugin") version "15.3.0"
}

kotlin { jvmToolchain(21) }

dependencies {
    implementation(project(":core"))
    implementation(project(":ui-shared"))
    implementation(compose.material3)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    // Stream E: the remote-control and Watch-together socket (RemoteTargetHost), as on Android.
    implementation(libs.okhttp)
    implementation(libs.serialization.json)
    implementation(libs.coroutines.core)
    // Dispatchers.Main on desktop is the Swing event thread; without this the app stops at launch with "Module with the
    // Main dispatcher is missing" (Watch together and remote hosts run on Main).
    implementation(libs.coroutines.swing)
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.mockwebserver)
    testImplementation(libs.ktor.client.mock) // Stream E: DesktopTogetherTest answers the capability POSTs.
    testImplementation(compose.desktop.uiTestJUnit4)
    // Compose UI tests for the desktop pages (keys, focus and copy), on the same Skiko runtime as the app.
    @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)
    testImplementation(compose.uiTest)
    implementation(compose.desktop.currentOs)
    implementation("net.java.dev.jna:jna:5.18.1")
    implementation("org.jogamp.jogl:jogl-all-main:2.6.0")
    implementation("org.jogamp.gluegen:gluegen-rt-main:2.6.0")
}

// INFO-04/05: runtime metadata only; licenses.gradle checks the actual runtime artifacts and adds libmpv's row.
aboutLibraries {
    collect {
        includePlatform = false
        fetchRemoteLicense = false
        fetchRemoteFunding = false
    }
    library { duplicationMode = com.mikepenz.aboutlibraries.plugin.DuplicateMode.KEEP }
    export { outputFile = layout.buildDirectory.file("licenses/aboutlibraries.json").get().asFile }
}
apply(from = "licenses.gradle")

// Reuse the compiled suites: several test helpers and production internals rely on
// Kotlin's core friend compilation. Recompiling them in another module breaks that contract.
evaluationDependsOn(":core")
val coreTests = project(":core").extensions.getByType<KotlinMultiplatformExtension>()
    .targets.getByName("jvm").compilations.getByName("test")
val vectorTest = tasks.register<Test>("vectorTest") {
    dependsOn(":core:jvmTestClasses", tasks.testClasses)
    testClassesDirs = files(coreTests.output.classesDirs, sourceSets.test.get().output.classesDirs)
    classpath = files(coreTests.output.allOutputs, coreTests.runtimeDependencyFiles, sourceSets.test.get().runtimeClasspath)
    systemProperty("pictureshow.repository", rootProject.projectDir.absolutePath)
    include("**/*VectorsTest.class")
    testLogging { events("passed", "failed", "skipped") }
}
// The reason in full, so a failure on another machine needs no second run to be understood.
tasks.withType<Test>().configureEach { systemProperty("pictureshow.vault", "off"); testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL } }
tasks.test {
    dependsOn(vectorTest)
    exclude("**/*VectorsTest.class")
}

compose.desktop {
    application {
        mainClass = "app.pictureshow.desktop.MainKt"
        jvmArgs += listOf("--enable-native-access=ALL-UNNAMED", "-Dcompose.interop.blending=true")
        if (System.getProperty("os.name").startsWith("Mac")) {
            jvmArgs += "--add-exports=java.desktop/com.apple.eawt=ALL-UNNAMED"
        }
    }
}
// A portable runtime layout; each OS resolves its own Skiko/JOGL native jars.
tasks.register<Sync>("spikeRuntime") {
    dependsOn(tasks.jar)
    from(configurations.runtimeClasspath) { into("lib") }
    from(tasks.jar) { into("lib") }
    into(layout.buildDirectory.dir("spike-runtime"))
}

// The name font is cut once for every platform, beside the look's numbers.
tasks.named<ProcessResources>("processResources") {
    from("../spec/design/fonts") {
        include("fraunces.ttf", "OFL.txt")
        rename("OFL.txt", "fraunces-OFL.txt")
        into("fonts")
    }
    from("../spec/design/signin-wall") {
        include("*.webp")
        into("signin-wall")
    }
    // One file per language, shared with the other apps (spec/words/README.md).
    from("../spec/words/po") {
        include("*.po")
        into("words")
    }
}
