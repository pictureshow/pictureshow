import app.pictureshow.buildlogic.Media3ControllerIdentityFix
import com.android.build.api.instrumentation.FramesComputationMode
import com.android.build.api.instrumentation.InstrumentationScope
import java.time.Duration
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    id("pictureshow.media3-controller-identity")
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ktlint)
    id("com.mikepenz.aboutlibraries.plugin") version "15.3.0"
}

// Select the Amazon distribution explicitly so existing Play tasks, artifact paths and pilots stay stable.
val fireTv = providers.gradleProperty("pictureshowFireTv").map(String::toBooleanStrict).getOrElse(false)
val releaseVariant = if (fireTv) "fireRelease" else "release"

android {
    namespace = "app.pictureshow"
    compileSdk = 37
    ndkVersion = "26.1.10909125"
    defaultConfig {
        applicationId = "app.pictureshow"
        minSdk = 23
        targetSdk = 36
        versionCode = 83
        versionName = "0.3.0-rc81"
        buildConfigField("boolean", "FIRE_TV", fireTv.toString())
        manifestPlaceholders["assistantSearchAction"] =
            if (fireTv) "android.intent.action.SEARCH" else "com.google.android.gms.actions.SEARCH_ACTION"
    }
    if (fireTv) {
        flavorDimensions += "distribution"
        productFlavors {
            // Gradle lint reads this block during Play lint too. Fire TV only ships ARM hardware.
            @Suppress("ChromeOsAbiSupport")
            create("fire") {
                dimension = "distribution"
                minSdk = 28
                ndk.abiFilters += listOf("armeabi-v7a", "arm64-v8a")
            }
        }
    } else {
        sourceSets.getByName("main").kotlin.srcDir("src/play/kotlin")
        sourceSets.getByName("test").kotlin.srcDir("src/testPlay/kotlin")
    }
    // Play would otherwise leave out Android's own words for a language picked in the app but not on the device.
    bundle.language.enableSplit = false
    // One file per language, shared with the other apps (spec/words/README.md).
    sourceSets.getByName("main").assets.srcDir(rootProject.file("spec/words/po"))
    // The posters behind sign-in, for a device that knows no server yet (spec/design/README.md).
    sourceSets.getByName("main").assets.srcDir(rootProject.file("spec/design/signin-wall"))
    buildTypes {
        // Android only turns to en-XA or ar-XB when the app has resources in them, so ar-XB stayed left to right without this.
        getByName("debug") { isPseudoLocalesEnabled = true }
        getByName("release") {
            // Keep function names in bundle metadata; APK libraries are still stripped.
            ndk.debugSymbolLevel = "SYMBOL_TABLE"
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        create("deviceTest") {
            initWith(getByName("release"))
            isDebuggable = false
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }
    // Low minSdk otherwise compresses DEX: ART must inflate it on the startup critical path.
    packaging.dex.useLegacyPackaging = false
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }
    // Exercise the actual deviceTest provider through ContentResolver in host tests.
    sourceSets.getByName("test").kotlin.srcDir("src/deviceTest/kotlin")
    sourceSets.getByName("test").kotlin.srcDir(rootProject.file("core/src/castFakes/kotlin"))
    testOptions {
        unitTests.isIncludeAndroidResources = true
        // Robolectric API 36 initializes ApplicationSharedMemory through the JDK file-descriptor bridge.
        unitTests.all {
            if (fireTv) {
                // Play's full check covers the shared suite, including phone layouts and pre-28 manifests.
                // This suite exercises the Fire distribution and the shared entry points it changes.
                listOf(
                    "FireDistributionTest",
                    "FireSupporterScreenTest",
                    "AboutLicensesTest",
                    "InterfaceModeTest",
                    "PlayerRemoteKeysTest",
                    "ActivityMediaKeysTest",
                    "AnonymousMediaButtonsTest",
                    "SearchEntryTest",
                    "SearchFollowupTest"
                ).forEach { suite -> it.filter.includeTestsMatching("app.pictureshow.$suite") }
            }
            it.jvmArgs("--add-exports=java.base/jdk.internal.access=ALL-UNNAMED")
            // Robolectric keeps bitmaps on the JVM heap: at 2,022 tests the default 512 MB ran out in TrickplayCacheTest, twice in a row.
            it.maxHeapSize = "1g"
            // Backstop for what PerTestTimeLimit can't stop: code spinning with no looper and no interrupt.
            it.timeout.set(Duration.ofMinutes(25))
            // Robolectric fetches its android-all jars from Maven Central at test time, outside Gradle's repositories.
            // GitHub's runners share addresses Central sometimes refuses (404/429 for a whole job), which failed whole
            // test classes in MavenArtifactFetcher; Google's mirror of Central serves the same files (settings.gradle.kts).
            it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
        }
    }
    lint {
        warningsAsErrors = true
        checkDependencies = true
        // The brief deliberately targets API 36 while compiling against 37.
        disable += "OldTargetApi"
        if (fireTv) {
            // The shared sources and resources also serve Play devices below API 28.
            disable += "ObsoleteSdkInt"
        }
    }
}
kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

// The compat stub reads the framework caller before MediaSession.Callback can intercept a key.
// Review/remove this narrow patch when upstream fixes https://github.com/androidx/media/issues/3214.
check(libs.versions.media3.get() == "1.11.1") { "Review the Media3 caller-identity workaround before upgrading" }
androidComponents.onVariants { variant ->
    variant.instrumentation.transformClassesWith(Media3ControllerIdentityFix::class.java, InstrumentationScope.ALL) {}
    variant.instrumentation.setAsmFramesComputationMode(FramesComputationMode.COMPUTE_FRAMES_FOR_INSTRUMENTED_METHODS)
}

dependencies {
    implementation(project(":ui-shared"))
    implementation(project(":core"))
    if (!fireTv) {
        implementation(libs.play.billing)
        implementation(libs.play.services.cast.framework)
        implementation(libs.mediarouter)
    }
    implementation(libs.tvprovider)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.ui.compose)
    implementation(libs.media3.ui)
    implementation(libs.media3.decoder)
    implementation(libs.media3.common)
    implementation(libs.media3.session)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.okhttp)
    implementation(project(":media3-ffmpeg"))
    implementation(project(":mpv"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    implementation(libs.tv.material)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.activity.compose)
    implementation(libs.navigation.compose)
    // Reads the QR on a new television (JOIN-04). The app draws its own.
    implementation(libs.zxing.core)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.process)
    implementation(libs.koin.android)
    implementation(libs.koin.compose)
    implementation(libs.datastore.preferences)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.serialization.json)
    implementation(libs.coroutines.android)
    implementation(libs.profileinstaller)
    coreLibraryDesugaring(libs.desugar)
    debugImplementation(libs.compose.ui.test.manifest)
    testImplementation(libs.compose.ui.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.media3.test.utils)
    testImplementation(libs.mockwebserver)
    testImplementation(libs.okhttp.tls)
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.ktor.client.mock)
}

tasks.named("check") { dependsOn("ktlintCheck", if (fireTv) "lintFireDebug" else "lintDebug") }

// Export only release metadata. The asset task also checks the actual runtime artifacts,
// retains their embedded licenses/notices, and adds code outside Gradle's module graph.
aboutLibraries {
    collect {
        filterVariants.add(releaseVariant)
        includePlatform = false
        fetchRemoteLicense = false
        fetchRemoteFunding = false
    }
    library { duplicationMode = com.mikepenz.aboutlibraries.plugin.DuplicateMode.KEEP }
    export {
        variant = releaseVariant
        outputFile = layout.buildDirectory.file("licenses/aboutlibraries.json").get().asFile
    }
}
extra["licenseReleaseVariant"] = releaseVariant
apply(from = "licenses.gradle")
