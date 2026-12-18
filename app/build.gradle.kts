plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.dosebox.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.dosebox.app"
        minSdk = 26
        targetSdk = 34
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "1.0." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0")
    }

    // One fixed key so each new build installs over the last one.
    signingConfigs {
        create("dosebox") {
            storeFile = rootProject.file("keystore/dosebox-release.jks")
            storePassword = "doseboxkey"
            keyAlias = "dosebox"
            keyPassword = "doseboxkey"
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("dosebox")
        }
        getByName("debug") {
            signingConfig = signingConfigs.getByName("dosebox")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
}
