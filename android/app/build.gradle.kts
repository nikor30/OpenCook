plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

fun git(vararg args: String) = providers.exec { commandLine("git", *args) }.standardOutput.asText.get().trim()

android {
    namespace = "io.github.nikor30.opencook"
    compileSdk = 34

    defaultConfig {
        applicationId = "io.github.nikor30.opencook"
        // Built for one device: the cooker runs Android 10 and will not get anything newer.
        minSdk = 29
        targetSdk = 29
        // Counts the commits: Android refuses to put an older build over a newer one.
        versionCode = git("rev-list", "--count", "HEAD").toInt()
        versionName = "0.2.0-" + git("rev-parse", "--short", "HEAD")
    }
    buildTypes {
        release {
            // Optimised code matters on four Cortex-A53 cores; the debug key is enough for sideloading.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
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
    buildFeatures {
        compose = true
    }
    lint {
        disable += "ExpiredTargetSdkVersion" // see targetSdk
    }
    testOptions {
        unitTests.all { it.testLogging { events("failed"); showStandardStreams = true } }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
