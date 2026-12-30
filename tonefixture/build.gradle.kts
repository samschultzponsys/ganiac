plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Plays a steady tone and logs how loud the device output is, so emulator tests can prove that gain works.
android {
    namespace = "com.spazcat.gainiac.tone"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.spazcat.gainiac.tone"
        minSdk = 28
        targetSdk = 33
    }
    // Two apps with a known difference in loudness, for the calibration test.
    flavorDimensions += "level"
    productFlavors {
        create("loud") { manifestPlaceholders["label"] = "Loud app"; buildConfigField("double", "LEVEL_DB", "-24.0") }
        create("quiet") {
            manifestPlaceholders["label"] = "Quiet app"
            applicationIdSuffix = ".quiet"
            buildConfigField("double", "LEVEL_DB", "-33.0")
        }
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
