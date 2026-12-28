plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The page that class links open. It is the docs folder of this repo, served by GitHub Pages, so its
// address follows the repo's name. GitHub fills in GITHUB_REPOSITORY when it builds.
val repo = (System.getenv("GITHUB_REPOSITORY") ?: "shyamun/Shruti-Transopse").split("/")
val linkPage = "https://${repo[0].lowercase()}.github.io/${repo[1]}/"

android {
    namespace = "app.shruticall"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.shruticall"
        minSdk = 26
        targetSdk = 35
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "0.1.$versionCode"
        buildConfigField("String", "LINK_PAGE", "\"$linkPage\"")
        buildConfigField("String", "TOKEN_SERVER", "\"\"") // Empty means LiveKit Cloud's own.
        manifestPlaceholders["cleartext"] = "false"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    signingConfigs {
        // Shared test key, so every test build installs over the last one.
        // Make a private key and keep it out of the repo before publishing on Play Store.
        create("test") {
            storeFile = file("test-signing.jks")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("test")
        }
        debug {
            signingConfig = signingConfigs.getByName("test")
        }
        // The release app pointed at a LiveKit server on the test machine. See ci/check_app.py.
        create("check") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            buildConfigField("String", "TOKEN_SERVER", "\"http://10.0.2.2:8080\"")
            manifestPlaceholders["cleartext"] = "true"
            ndk { abiFilters += "x86_64" }
        }
        // The same again under another name, so that both ends of a class fit on one emulator.
        create("checkTeacher") {
            initWith(getByName("check"))
            matchingFallbacks += "release"
            applicationIdSuffix = ".teacher"
            ndk { abiFilters += "x86_64" }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    lint { checkReleaseBuilds = false }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

dependencies {
    implementation("io.livekit:livekit-android:2.32.0")
    // LiveKit brings this along itself, but the app has to see it to check that a message was encrypted.
    compileOnly("com.google.protobuf:protobuf-javalite:3.25.9")

    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")

    testImplementation("junit:junit:4.13.2")
}
