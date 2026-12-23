plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// In CI every run gets a growing versionCode, so a new APK installs over the old one.
val buildNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()

android {
    namespace = "com.ytob.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.ytob.app"
        minSdk = 30
        targetSdk = 35
        versionCode = buildNumber
        versionName = "0.1.$buildNumber"
    }

    signingConfigs {
        // One fixed key for every build, so updates install over each other without uninstalling.
        create("ytob") {
            storeFile = rootProject.file("keystore/ytob-release.jks")
            storePassword = System.getenv("YTOB_STORE_PASSWORD") ?: "ytobapp"
            keyAlias = "ytob"
            keyPassword = System.getenv("YTOB_KEY_PASSWORD") ?: "ytobapp"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("ytob")
        }
        debug {
            signingConfig = signingConfigs.getByName("ytob")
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
        buildConfig = true
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.webkit:webkit:1.12.1")

    testImplementation("junit:junit:4.13.2")
}
