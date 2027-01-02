import java.util.Properties
import java.util.concurrent.TimeUnit

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt.android)
    alias(libs.plugins.androidx.baselineprofile)
}

// The VietMap and Goong keys live in local.properties (git-ignored). Missing key = empty field, so
// a keyless build falls back to Nominatim and simply has no speed limit, instead of failing to
// build or shipping an empty address.
val localProps: Properties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}
val vietmapApiKey: String = localProps.getProperty("vietmap.apikey", "").trim()
val goongApiKey: String = localProps.getProperty("goong.apikey", "").trim()
val tomtomApiKey: String = localProps.getProperty("tomtom.apikey", "").trim()
// Public SPKI only. Check strict canonical named P-256 DER and public point
// before embedding ANY bytes. No property in command arguments or logs.
fun validatedPublisherKey(raw: String?): String {
    if (raw == null || !Regex("[A-Za-z0-9+/]{122}==").matches(raw)) return ""
    var process: Process? = null
    return try {
        val executable = if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) "java.exe" else "java"
        val java = File(File(System.getProperty("java.home"), "bin"), executable)
        val child = ProcessBuilder(java.absolutePath,
            rootProject.file("scripts/ValidateUpdatePublisherKey.java").absolutePath)
            .redirectError(ProcessBuilder.Redirect.DISCARD).start()
        process = child
        child.outputStream.use { it.write(raw.toByteArray(Charsets.US_ASCII)) }
        if (child.waitFor(10, TimeUnit.SECONDS) && child.exitValue() == 0 &&
            child.inputStream.use { it.readNBytes(8).toString(Charsets.US_ASCII) } == "VALID\n") raw else ""
    } catch (_: Exception) { "" }
    finally { process?.takeIf { it.isAlive }?.destroyForcibly() }
}
// Owner-approved public verification pin, not an APK signing or publisher private key.
// An omitted property uses this exact pin. An explicit override can only repeat it.
// Missing/invalid validation is a build failure, never a silently keyless build.
val pinnedUpdatePublisherPublicSpki = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEyAvyT3+fI/pOCQ4abEBgNt2/WujY3WE3sSH8CRDYZcTkuyLd5yALcbdFCJJjhWCZZacL4cUStEt1KV7uiP/YbA=="
val requestedUpdatePublisherPublicSpki = findProperty("updatePublisherPublicSpki")
require(requestedUpdatePublisherPublicSpki == null || requestedUpdatePublisherPublicSpki == pinnedUpdatePublisherPublicSpki) {
    "Updater publisher verification pin override is not authorized"
}
val updatePublisherPublicSpki = validatedPublisherKey(pinnedUpdatePublisherPublicSpki)
require(updatePublisherPublicSpki == pinnedUpdatePublisherPublicSpki) {
    "Updater publisher verification pin validation failed"
}
// Screenshot-only stand-in for the CAN bus on an emulator: -PfakeSignals=true, off by default.
val fakeSignals: Boolean = (project.findProperty("fakeSignals") as String?)?.toBoolean() ?: false
// Speed the fake signals report, so two screenshots can show the streaks at two speeds.
val fakeSpeed: Int = (project.findProperty("fakeSpeed") as String?)?.toIntOrNull() ?: 47

// One APK name for every build, so a file on the car or on Drive always maps back to a commit:
// za002-launcher-v<versionName>-<abi>-<buildType>-<git sha>.apk
// Before this, Gradle wrote app-release.apk and whoever uploaded it renamed it by hand, so no two
// builds carried the same name and none of them said which commit they came from.
val appVersionName = "0.4.0" // x-release-please-version
val apkAbiTag: String = ((findProperty("abiFilters") as String?) ?: "arm64-v8a").replace(",", "+")
val sourceRevision: String = providers.exec { commandLine("git", "rev-parse", "HEAD") }
    .standardOutput.asText.get().trim()
val gitSha: String = providers.exec { commandLine("git", "rev-parse", "--short=7", "HEAD") }
    .standardOutput.asText.get().trim().ifEmpty { "nogit" }
// Use full main history for monotonic upgrades. Drive test builds reached versionCode 419.
val versionCodeOffset = 20
val gitCommitCount: Int = providers.exec { commandLine("git", "rev-list", "--count", "HEAD") }
    .standardOutput.asText.get().trim().toIntOrNull() ?: 1

android {
    namespace = "com.magicpro97.za002launcher"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.magicpro97.za002launcher"
        minSdk = 29
        targetSdk = 31
        versionCode = gitCommitCount + versionCodeOffset
        versionName = appVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "VIETMAP_APIKEY", "\"$vietmapApiKey\"")
        buildConfigField("String", "GOONG_APIKEY", "\"$goongApiKey\"")
        buildConfigField("String", "TOMTOM_APIKEY", "\"$tomtomApiKey\"")
        buildConfigField("boolean", "FAKE_SIGNALS", "$fakeSignals")
        buildConfigField("String", "UPDATE_PUBLISHER_PUBLIC_SPKI", "\"$updatePublisherPublicSpki\"")
        buildConfigField("String", "SOURCE_REVISION", "\"$sourceRevision\"")
        buildConfigField("int", "FAKE_SPEED", "$fakeSpeed")
        // Build native YUV/ADAS kernels only for the target ABI(s) (default arm64-v8a on ZA002).
        // -PabiFilters=arm64-v8a,x86_64 produces the emulator-installable variant.
        ndk {
            abiFilters += (findProperty("abiFilters") as String?)?.split(",") ?: listOf("arm64-v8a")
        }
        externalNativeBuild {
            cmake {
                cppFlags += "-std=c++17"
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    androidResources {
        // Keep the 4.2 MB model stored as-is: no inflate pass on every cold start.
        noCompress += "tflite"
        // Only the two locales the launcher actually shows; drops the other ~80 locale
        // tables that appcompat/material3 otherwise carry in resources.arsc.
        localeFilters += listOf("en", "vi")
    }

    packaging.resources.merges += listOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*")

    buildFeatures {
        compose = true
        // VIETMAP_APIKEY is a buildConfigField; no key in source.
        buildConfig = true
        // The AutoCan climate callback is an AIDL interface shipped by the vendor; its stubs are
        // generated from app/src/main/aidl exactly as the APK declares them.
        aidl = true
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // ponytail: debug key so the release build is installable for measurement; swap for a real
            // keystore when this ships.
            signingConfig = signingConfigs.getByName("debug")
            // AGP stores dex uncompressed at minSdk >= 28; compress it so the delivered
            // APK is smaller. Costs a little install-time decompression, saves ~1.7 MB.
            packaging {
                dex {
                    useLegacyPackaging = true
                }
            }
        }
        create("benchmark") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        // Side-loaded onto the car unit, not published on Play; targetSdk stays 31 because the real
        // device runs API 29 and the vendor services expect the old target.
        // QUERY_ALL_PACKAGES is required for a HOME launcher to enumerate installed apps, and
        // WRITE_SECURE_SETTINGS is used best-effort on system installs to enable freeform windows.
        disable += listOf(
            "ExpiredTargetSdkVersion",
            "QueryAllPackagesPermission",
            "ProtectedPermissions",
        )
    }

    testOptions {
        // android.jar's Log/Rect stubs throw unless defaulted; the log/mirror tests only touch them
        // for their side-effect-free calls, so zeroes are what they expect.
        unitTests.isReturnDefaultValues = true
    }
}

// Stamp the commit into the file name: two builds of different code never share a name, and a file
// found on the car can be traced back to the exact commit without guessing.
androidComponents {
    onVariants { variant ->
        val apkName = "za002-launcher-v$appVersionName-$apkAbiTag-${variant.buildType}-$gitSha.apk"
        variant.outputs.forEach { output -> output.outputFileName.set(apkName) }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// Stability reports (classes/composables .txt/.csv) under build/compose-reports; build output only.
// compose-stability.conf keeps the data/ models stable without data/ importing Compose (@Immutable).
composeCompiler {
    reportsDestination = layout.buildDirectory.dir("compose-reports")
    stabilityConfigurationFiles.add(layout.projectDirectory.file("compose-stability.conf"))
}

// Hilt 2.61's Javac aggregation step bundles kotlin-metadata-jvm 2.3.x (max metadata 2.4.0);
// force Kotlin 2.5.0's kotlin-metadata-jvm on every processor configuration so metadata 2.5.0 parses cleanly.
configurations.configureEach {
    resolutionStrategy.force("org.jetbrains.kotlin:kotlin-metadata-jvm:${libs.versions.kotlin.get()}")
}

dependencies {
    implementation("org.apache.sshd:sshd-core:2.21.0")
    implementation("net.i2p.crypto:eddsa:0.3.0")
    implementation("org.slf4j:slf4j-android:1.7.36")
    implementation(libs.androidx.appcompat)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.startup.runtime)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    ksp(libs.kotlin.metadata.jvm)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.leakcanary.android)
    // Object detection: plain TFLite interpreter (no Play Services on the car unit).
    implementation(libs.tensorflow.lite)
    // One pooled client for the five HTTP calls (weather, address, speed limits, probe): Ktor with
    // the OkHttp engine - connection pool, HTTP/2, gzip, disk cache. No ContentNegotiation plugin.
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    // VF3 CAN bus via ZA002 internal USB-Serial adapter (FTDI / Prolific PL2303, 19200 8N1).
    implementation(libs.usb.serial.android)

    testImplementation(libs.junit)
    // Real org.json for the JVM tests: android.jar's copy is a stub there, so parsing tests need it.
    testImplementation(libs.org.json)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.leakcanary.instrumentation)

    baselineProfile(project(":baselineprofile"))
}
