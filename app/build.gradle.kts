plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val appVersion = providers.gradleProperty("gainiacVersion").get()
val buildNumber = (System.getenv("GAINIAC_VERSION_CODE") ?: "1").toInt()
val keystorePath: String? = System.getenv("GAINIAC_KEYSTORE_FILE")?.takeIf { it.isNotBlank() }

android {
    namespace = "com.spazcat.gainiac"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.spazcat.gainiac"
        minSdk = 28
        targetSdk = 33
        versionCode = buildNumber
        versionName = appVersion
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // The one place the updater learns where releases live.
        buildConfigField("String", "UPDATE_REPO", "\"samschultzponsys/ganiac\"")
        buildConfigField("boolean", "PERMANENT_KEY", (keystorePath != null).toString())
    }

    signingConfigs {
        if (keystorePath != null) {
            create("permanent") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("GAINIAC_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("GAINIAC_KEY_ALIAS") ?: "gainiac"
                keyPassword = System.getenv("GAINIAC_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // Not minified: stack traces in saved logs stay readable.
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName(if (keystorePath != null) "permanent" else "debug")
        }
    }

    // Instrumented tests run against the exact build type that ships.
    testBuildType = "release"

    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint {
        // Deliberate choices: sideload only, targetSdk 33, and Play policy checks do not apply.
        disable += setOf("ExpiredTargetSdkVersion", "OldTargetApi", "QueryAllPackagesPermission", "BatteryLife", "ProtectedPermissions", "GradleDependency", "AndroidGradlePluginVersion")
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

// The changelog shown in the app is the repo's CHANGELOG.md.
abstract class CopyChangelog : DefaultTask() {
    @get:InputFile abstract val source: RegularFileProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty
    @TaskAction fun copy() {
        source.get().asFile.copyTo(outputDir.file("CHANGELOG.md").get().asFile, overwrite = true)
    }
}
val copyChangelog = tasks.register<CopyChangelog>("copyChangelog") {
    source.set(rootProject.file("CHANGELOG.md"))
}
androidComponents.onVariants { it.sources.assets?.addGeneratedSourceDirectory(copyChangelog, CopyChangelog::outputDir) }

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
