import java.io.File

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.motibank"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.motibank"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "3.0.1"

    }

    androidResources {
        // GGUF 被 zip 压缩后必须解压到内存才能读，直接不压缩
    }

    signingConfigs {
        create("ci") {
            val ks = System.getenv("KEYSTORE_FILE")
            val ksFile = File(ks ?: "")
            if (!ks.isNullOrBlank() && ksFile.exists()) {
                storeFile = ksFile
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS") ?: "motibank"
                keyPassword = System.getenv("KEY_PASSWORD") ?: System.getenv("KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // 配了 KEYSTORE_FILE（GitHub Secrets 提供）就用固定证书签名；否则退回 debug 签名
            signingConfig = if (!System.getenv("KEYSTORE_FILE").isNullOrBlank())
                signingConfigs.getByName("ci") else signingConfigs.getByName("debug")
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
