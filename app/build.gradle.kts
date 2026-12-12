import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("androidx.baselineprofile")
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
// Screenshot-only stand-in for the CAN bus on an emulator: -PfakeSignals=true, off by default.
val fakeSignals: Boolean = (project.findProperty("fakeSignals") as String?)?.toBoolean() ?: false
// Speed the fake signals report, so two screenshots can show the streaks at two speeds.
val fakeSpeed: Int = (project.findProperty("fakeSpeed") as String?)?.toIntOrNull() ?: 47

android {
    namespace = "com.magicpro97.za002launcher"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.magicpro97.za002launcher"
        minSdk = 29
        targetSdk = 31
        versionCode = 1
        versionName = "0.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "VIETMAP_APIKEY", "\"$vietmapApiKey\"")
        buildConfigField("String", "GOONG_APIKEY", "\"$goongApiKey\"")
        buildConfigField("String", "TOMTOM_APIKEY", "\"$tomtomApiKey\"")
        buildConfigField("boolean", "FAKE_SIGNALS", "$fakeSignals")
        buildConfigField("int", "FAKE_SPEED", "$fakeSpeed")
    }

    androidResources {
        // Keep the 4.2 MB model stored as-is: no inflate pass on every cold start.
        noCompress += "tflite"
        // Only the two locales the launcher actually shows; drops the other ~80 locale
        // tables that appcompat/material3 otherwise carry in resources.arsc.
        localeFilters += listOf("en", "vi")
    }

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
            // The car is arm64; the extra ABIs only carry libandroidx.graphics.path.so here.
            // -PabiFilters=arm64-v8a,x86_64 produces the emulator-installable variant.
            ndk {
                abiFilters += (findProperty("abiFilters") as String?)?.split(",") ?: listOf("arm64-v8a")
            }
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

    androidResources {
        // Only the two locales the launcher actually shows; drops the other ~80 locale
        // tables that appcompat/material3 otherwise carry in resources.arsc.
        localeFilters += listOf("en", "vi")
    }

    lint {
        // Side-loaded onto the car unit, not published on Play; targetSdk stays 31 because the real
        // device runs API 29 and the vendor services expect the old target.
        disable += "ExpiredTargetSdkVersion"
    }

    testOptions {
        // android.jar's Log/Rect stubs throw unless defaulted; the log/mirror tests only touch them
        // for their side-effect-free calls, so zeroes are what they expect.
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    debugImplementation("androidx.compose.ui:ui-tooling")
    // Object detection: plain TFLite interpreter (no Play Services on the car unit).
    implementation("org.tensorflow:tensorflow-lite:2.16.1")
    // One pooled client for the five HTTP calls (weather, address, speed limits, probe): Ktor with
    // the OkHttp engine - connection pool, HTTP/2, gzip, disk cache. No ContentNegotiation plugin.
    implementation("io.ktor:ktor-client-core:3.6.2")
    implementation("io.ktor:ktor-client-okhttp:3.6.2")

    testImplementation("junit:junit:4.13.2")
    // Real org.json for the JVM tests: android.jar's copy is a stub there, so parsing tests need it.
    testImplementation("org.json:json:20240303")

    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")

    baselineProfile(project(":baselineprofile"))
}
