plugins {
    id("com.android.application")
}

android {
    namespace = "com.freeffmpegfriday.srtcamera"
    // StreamPack 3.2 requires compiling against API 37.
    compileSdk = 37

    defaultConfig {
        applicationId = "com.freeffmpegfriday.srtcamera"
        minSdk = 24
        targetSdk = 36
        versionCode = (System.getenv("VERSION_CODE") ?: "1").toInt()
        versionName = System.getenv("VERSION_NAME") ?: "1.0"
    }

    signingConfigs {
        // Optional release signing from CI secrets; without them the release
        // build falls back to the debug key so the APK is still installable.
        create("release") {
            val ks = System.getenv("ANDROID_KEYSTORE_FILE")
            if (!ks.isNullOrEmpty()) {
                storeFile = file(ks)
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ANDROID_KEY_ALIAS")
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (System.getenv("ANDROID_KEYSTORE_FILE").isNullOrEmpty())
                signingConfigs.getByName("debug") else signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    lint {
        checkReleaseBuilds = false
    }

    buildFeatures {
        viewBinding = true
    }
}

dependencies {
    val streampack = "3.2.1"
    implementation("io.github.thibaultbee.streampack:streampack-core:$streampack")
    implementation("io.github.thibaultbee.streampack:streampack-srt:$streampack")
    implementation("io.github.thibaultbee.streampack:streampack-ui:$streampack")

    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("androidx.core:core-ktx:1.19.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.0")
    implementation("com.google.android.material:material:1.14.0")
}
