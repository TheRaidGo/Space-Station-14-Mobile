plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "dev.spacestation14.launcher"
    compileSdk = 34
    ndkVersion = "27.0.12077973"
    // This is a sideloaded app that deliberately targets API 28 for the proot environment;
    // Google Play's target-API lint is not applicable here.
    lint {
        checkReleaseBuilds = false
    }

    defaultConfig {
        applicationId = "dev.spacestation14.launcher"
        minSdk = 26
        targetSdk = 28
        versionCode = 12
        versionName = "0.7.1 Hotfix"
        // Release name is a hotfix, but the launcher keeps its PurpleHeart codename in-app.
        buildConfigField("String", "DISPLAY_VERSION_NAME", "\"0.7.1 PurpleHeart\"")

        ndk {
            abiFilters += "arm64-v8a"
        }

        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=none")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    signingConfigs {
        getByName("debug") {
            // Use the stable per-user debug keystore explicitly. With XDG_CONFIG_HOME set,
            // AGP can otherwise create a fresh keystore per environment, breaking in-place
            // updates of the sideloaded release APK.
            storeFile = File(System.getProperty("user.home"), ".android/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            // Kept off: R8 (Compose + lifecycle 2.8) crashed at startup with
            // "CompositionLocal LocalLifecycleOwner not present". The real speed-up comes from a
            // non-debuggable, tooling-free build plus the UI/flow fixes below.
            isMinifyEnabled = false
            // Signed with the same key as previous debug-signed releases so updates install
            // cleanly, but non-debuggable and without debug-only Compose tooling: ART can AOT
            // compile it, which makes the launcher noticeably smoother on the phone.
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.2")
    implementation("androidx.navigation:navigation-compose:2.7.7")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("androidx.datastore:datastore-preferences:1.1.1")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.3")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.apache.commons:commons-compress:1.26.2")

    debugImplementation("androidx.compose.ui:ui-tooling")
}