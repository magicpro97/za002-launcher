pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven { url = uri("https://jitpack.io") }
    }
}

rootProject.name = "za002-launcher"
include(":app")
include(":baselineprofile")
// Test-only AutoCan stand-in, built/installed on emulators only; never shipped to the car.
include(":autocan-sim")
