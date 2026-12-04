plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "app.plait.calendar"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.plait.calendar"
        minSdk = 31
        targetSdk = 36
        versionCode = 11
        versionName = "1.7.1"
    }

    buildFeatures { compose = true }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
}

dependencies {
    implementation("app.plait:design")
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.coroutines.android)
}
