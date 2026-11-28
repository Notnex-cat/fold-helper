plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.notnex.gestureguard"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.notnex.gestureguard"
        minSdk = 34
        targetSdk = 36
        versionCode = 10
        versionName = "3.6"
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

    // Приложение только на русском: переводы библиотек на другие языки не нужны
    androidResources {
        localeFilters += listOf("ru")
    }

    buildFeatures {
        aidl = true
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // Compose только для экрана настроек: фоновые задачи его не загружают
    implementation(platform("androidx.compose:compose-bom:2025.07.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.10.1")

    // Доступ к скрытому IWindowManager: так DPI меняется без Shizuku
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:6.2")
    // Выполнить pm и dumpsys с правами shell (ссылки и аккумулятор)
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}
