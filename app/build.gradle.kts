plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.omnilab.touch"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.omnilab.touch"
        minSdk = 21
        targetSdk = 35
        versionCode = 7
        versionName = "2.3.0"
    }

    signingConfigs {
        create("consistentRelease") {
            val envPath = System.getenv("OMNITOUCH_KEYSTORE_PATH")
            storeFile = if (!envPath.isNullOrBlank()) file(envPath) else file("signing/omnitouch-signing.jks")
            storePassword = System.getenv("OMNITOUCH_KEYSTORE_PASS") ?: "omnitouch2026"
            keyAlias = System.getenv("OMNITOUCH_KEY_ALIAS") ?: "omnitouch"
            keyPassword = System.getenv("OMNITOUCH_KEY_PASS") ?: "omnitouch2026"
            enableV1Signing = true
            enableV2Signing = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Consistent project signing certificate across local & CI builds so Android updates in-place without uninstalling
            signingConfig = signingConfigs.getByName("consistentRelease")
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

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    // Zero external runtime library bloat! Pure Android SDK + Kotlin stdlib for minimal APK size and RAM/CPU usage.
    testImplementation("junit:junit:4.13.2")
}
