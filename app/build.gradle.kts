plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.draftpad.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.draftpad.app"
        minSdk = 28
        targetSdk = 35
        versionCode = 4
        versionName = "0.3.1"
        resourceConfigurations += listOf("en", "tr")
    }

    signingConfigs {
        create("release") {
            storeFile = file("../keystore/draftpad-release.jks")
            storePassword = "draftpad2026"
            keyAlias = "draftpad"
            keyPassword = "draftpad2026"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
