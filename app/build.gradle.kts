plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val runNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()

android {
    namespace = "ci.aidibi.masarif"
    compileSdk = 34

    defaultConfig {
        applicationId = "ci.aidibi.masarif"
        minSdk = 29
        targetSdk = 34
        versionCode = runNumber
        versionName = "1.0.$runNumber"
    }

    // Personal signing key kept in the repo so every new build installs over the previous one.
    signingConfigs {
        create("mine") {
            storeFile = file("masarif.jks")
            storePassword = "masarif"
            keyAlias = "masarif"
            keyPassword = "masarif"
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("mine")
        }
        getByName("debug") {
            signingConfig = signingConfigs.getByName("mine")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}
