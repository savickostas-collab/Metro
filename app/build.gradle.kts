plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.savickostas.dualscreen"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.savickostas.dualscreen"
        minSdk = 26
        targetSdk = 35
        // CI sets VERSION_CODE (run number + 1); hand-built APKs are version 1.
        val code = (System.getenv("VERSION_CODE") ?: "1").toInt()
        versionCode = code
        versionName = "build $code"
    }

    // Same key on every build, so new APKs install over old ones without uninstalling.
    signingConfigs {
        getByName("debug") {
            storeFile = file("dualscreen.keystore")
            storePassword = "dualscreen"
            keyAlias = "dualscreen"
            keyPassword = "dualscreen"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
}
