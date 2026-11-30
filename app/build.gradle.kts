plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.simplemusic.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.simplemusic.app"
        minSdk = 24
        targetSdk = 35
        // CI ではビルド番号を使い、上書きインストールできるようにする
        val build = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionCode = build
        versionName = "1.0.$build"
    }

    // 毎回同じ鍵で署名し、新しい版を上書きインストールできるようにする（個人用の鍵）
    signingConfigs {
        create("app") {
            storeFile = file("signing.keystore")
            storePassword = "simplemusic"
            keyAlias = "simplemusic"
            keyPassword = "simplemusic"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("app")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("app")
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
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-session:1.5.1")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
}
