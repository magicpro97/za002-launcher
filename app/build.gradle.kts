plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("androidx.baselineprofile")
}

android {
    namespace = "com.magicpro97.za002launcher"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.magicpro97.za002launcher"
        minSdk = 29
        targetSdk = 31
        versionCode = 1
        versionName = "0.1"
    }

    buildFeatures {
        compose = true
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

    testImplementation("junit:junit:4.13.2")

    baselineProfile(project(":baselineprofile"))
}
