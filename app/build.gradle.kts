plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.mangacleaner"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.mangacleaner"
        minSdk = 29
        targetSdk = 35
        // GitHub builds number themselves, so each one installs over the last.
        versionCode = System.getenv("VERSION_CODE")?.toInt() ?: 3
        versionName = "0.3"
        ndk { abiFilters += "arm64-v8a" }
    }
    // One permanent key, kept out of this public repository, lets updates install over the old app.
    System.getenv("KEYSTORE_FILE")?.let { path ->
        signingConfigs.getByName("debug") {
            storeFile = file(path)
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    buildFeatures { buildConfig = true }
    androidResources { noCompress += "onnx" }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
    testImplementation("com.microsoft.onnxruntime:onnxruntime:1.32.0")
    testImplementation("junit:junit:4.13.2")
}

// Unit tests run on the computer, so they need the desktop runtime instead of the phone one.
configurations.matching { it.name.contains("UnitTest") }.configureEach {
    exclude(group = "com.microsoft.onnxruntime", module = "onnxruntime-android")
}
