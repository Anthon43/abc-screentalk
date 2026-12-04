plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.abc.screentalk"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.abc.screentalk"
        minSdk = 26
        targetSdk = 34
        versionCode = 5
        versionName = "0.4"
    }

    signingConfigs {
        create("release") {
            val ksPath = System.getenv("KEYSTORE_PATH")
            if (ksPath != null) {
                storeFile = file(ksPath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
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
    // Kailangan para sa NotificationCompat at ActivityCompat/ContextCompat
    // na ginagamit ng update notification feature
    implementation("androidx.core:core-ktx:1.13.1")
}
