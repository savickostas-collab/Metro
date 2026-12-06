import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.kosta.clamshell"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.kosta.clamshell"
        minSdk = 30
        targetSdk = 35
        // CI sets VERSION_CODE (run number + 1); hand-built APKs are build 1.
        val code = (System.getenv("VERSION_CODE") ?: "1").toInt()
        versionCode = code
        versionName = "1.22 (build $code)"
    }

    signingConfigs {
        // The key is never committed: CI writes it from the CLAMSHELL_KEYSTORE_B64 secret,
        // local builds use ../clamshell.jks. Same key every time, so updates install in place.
        create("rel") {
            storeFile = file(System.getenv("CLAMSHELL_KEYSTORE") ?: "../clamshell.jks")
            storePassword = System.getenv("CLAMSHELL_KEY_PASSWORD") ?: "clamshell"
            keyAlias = "clamshell"
            keyPassword = System.getenv("CLAMSHELL_KEY_PASSWORD") ?: "clamshell"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("rel")
        }
        debug {
            signingConfig = signingConfigs.getByName("rel")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
}
