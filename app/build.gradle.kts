plugins {
    id("com.android.application")
}

android {
    namespace = "com.notnex.gestureguard"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.notnex.gestureguard"
        minSdk = 34
        targetSdk = 36
        versionCode = 3
        versionName = "2.1"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Приложение только для своего телефона: хватает отладочного ключа
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    // Без этого в APK попадают метаданные Kotlin и список зависимостей
    packaging {
        resources {
            excludes += setOf("kotlin/**", "**/*.kotlin_builtins", "DebugProbesKt.bin", "META-INF/**")
        }
    }
    dependenciesInfo {
        includeInApk = false
    }

    buildFeatures {
        aidl = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // Доступ к скрытому IWindowManager: так DPI меняется без Shizuku
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:6.2")
    // Выполнить pm и dumpsys с правами shell (ссылки и аккумулятор)
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}
