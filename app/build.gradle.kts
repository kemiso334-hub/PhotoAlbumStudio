import java.io.File

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.photoalbumstudio"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.photoalbumstudio"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }

    signingConfigs {
        create("release") {
            val ksPath = System.getenv("PHOTO_ALBUM_RELEASE_KEYSTORE")
                ?: "${System.getProperty("user.home")}/.android/release-keys/photoalbum/photoalbum-release.jks"
            if (File(ksPath).exists()) {
                storeFile = File(ksPath)
                storePassword = System.getenv("PHOTO_ALBUM_RELEASE_STORE_PASSWORD") ?: "photoalbum"
                keyAlias = System.getenv("PHOTO_ALBUM_RELEASE_KEY_ALIAS") ?: "photoalbum-release"
                keyPassword = System.getenv("PHOTO_ALBUM_RELEASE_KEY_PASSWORD") ?: "photoalbum"
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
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
    implementation(libs.core.ktx)
    implementation(libs.core)
    implementation(libs.appcompat)
    implementation(libs.activity)
    implementation(libs.material)
    implementation(libs.exifinterface)
    implementation(libs.viewpager2)
    implementation(libs.recyclerview)
    implementation(libs.cardview)
}
