plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val runNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()

android {
    namespace = "se.rob.glastangent"
    compileSdk = 35

    defaultConfig {
        applicationId = "se.rob.glastangent"
        minSdk = 31
        targetSdk = 35
        versionCode = runNumber + 2   // two versions were built by hand
        versionName = "1.0.${runNumber + 2}"
        ndk { abiFilters += listOf("arm64-v8a") }   // Galaxy S24: keeps ML Kit's native libraries small
    }

    signingConfigs {
        create("release") {
            storeFile = file("../signing/release.jks")
            storePassword = "pixelpanel"
            keyAlias = "pixelpanel"
            keyPassword = "pixelpanel"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
        debug { signingConfig = signingConfigs.getByName("release") }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    androidResources { noCompress += "txt" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("com.google.android.material:material:1.12.0")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.mlkit:translate:17.0.3")
    implementation("com.google.mlkit:language-id:17.0.6")
}
