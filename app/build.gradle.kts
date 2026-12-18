plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "vault.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "vault.app.idcards"
        minSdk = 30
        targetSdk = 35
        versionCode = (findProperty("buildNumber") as String?)?.toInt() ?: 1
        versionName = "0.1"
        // Practically every phone that runs Android 11+ is 64-bit ARM; the other CPU types tripled the size.
        ndk { abiFilters += "arm64-v8a" }
    }
    // The key comes from the environment (GitHub secrets); it is never stored in the repository.
    val keystore = System.getenv("KEYSTORE_FILE")
    signingConfigs {
        if (keystore != null) create("release") {
            storeFile = file(keystore)
            storeType = "PKCS12"
            storePassword = System.getenv("KEYSTORE_PASSWORD")
            keyAlias = "idvault"
            keyPassword = System.getenv("KEYSTORE_PASSWORD")
        }
    }
    buildTypes {
        release {
            if (keystore != null) signingConfig = signingConfigs.getByName("release")
            // Removes the unused parts of the libraries (most of BouncyCastle, Compose, ML Kit).
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    packaging {
        resources.excludes += listOf("META-INF/versions/9/OSGI-INF/MANIFEST.MF", "org/bouncycastle/**", "META-INF/*.kotlin_module")
    }
}

dependencies {
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2025.06.00"))
    implementation("androidx.compose.material3:material3")
    implementation("sh.calvin.reorderable:reorderable:2.4.3") // drag to sort the card grid
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.camera:camera-camera2:1.4.1")
    implementation("androidx.camera:camera-lifecycle:1.4.1")
    implementation("androidx.camera:camera-view:1.4.1")
    // Text reader that lives in Google Play services; Play services downloads it once, the app stays offline.
    implementation("com.google.android.gms:play-services-mlkit-text-recognition:19.0.1")
}
