plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.plait.shield"
    compileSdk = 36
    defaultConfig {
        applicationId = "app.plait.shield"
        minSdk = 31
        targetSdk = 36
        versionCode = 14
        versionName = "1.4"
    }
    packaging {
        // Only WireGuard's config parser and key generation are used; the tunnels themselves run in the system
        // (PlaitOS's plait-tunnels daemon), so its native backend stays out of the APK
        jniLibs { excludes += listOf("**/libwg*.so") }
    }
    buildTypes {
        create("screenshot") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".screenshot"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("debug")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    val composeBom = platform("androidx.compose:compose-bom:2026.03.01")
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("app.plait:design")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    // WireGuard configs: parsing and checking them, and making key pairs (pure Java; no tunnel runs in the app)
    implementation("com.wireguard.android:tunnel:1.0.20260102")
    testImplementation("junit:junit:4.13.2")
}

