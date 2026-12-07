plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    // Impersonates the vendor AutoCan package so the launcher's ComponentName/action bind resolves.
    namespace = "com.hcn.autocan"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.hcn.autocan"
        minSdk = 29
        targetSdk = 31
        versionCode = 1
        versionName = "0.1"
    }

    buildFeatures {
        compose = true
        aidl = true
    }

    // Reuse the launcher's vendor AIDL directly, so the registered callback interface and transaction
    // codes are the ones the launcher was compiled against. The AIR Parcelable Kotlin class is a copy
    // (see the header in Air.kt) held in sync by AirWireTest, because a Gradle source set can only add
    // a whole package root, not the single vendor package out of the app module.
    sourceSets["main"].aidl.srcDir("../app/src/main/aidl")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// Debug only: this APK is never signed for or installed on the car.
androidComponents {
    beforeVariants(selector().withBuildType("release")) { it.enable = false }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.core:core-ktx:1.13.1")

    testImplementation("junit:junit:4.13.2")
}
