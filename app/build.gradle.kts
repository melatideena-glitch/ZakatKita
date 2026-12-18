import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.deenasty.zakatkita"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.deenasty.zakatkita"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"

        // ID Banner & App Open AdMob DEFAULT = Test ID resmi Google (AMAN untuk debug & closed testing).
        // Ganti dengan Ad Unit ID asli dari dashboard AdMob sebelum rilis produksi.
        resValue("string", "admob_banner_id", "ca-app-pub-3940256099945444/6300978111")
        resValue("string", "admob_app_open_id", "ca-app-pub-3940256099945444/9257395921")
    }

    // Signing rilis otomatis dari GitHub Secrets jika tersedia
    val keystoreFile = System.getenv("KEYSTORE_FILE")?.let { file(it) }
    val hasReleaseSigning = keystoreFile != null && keystoreFile.exists()

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = keystoreFile
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.0")
    implementation("androidx.work:work-runtime-ktx:2.11.0")
    implementation("com.google.android.gms:play-services-ads:25.3.0")
}
