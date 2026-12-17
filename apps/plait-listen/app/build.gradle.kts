import com.android.build.api.variant.HostTestBuilder

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "app.plait.listen"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.plait.listen"
        minSdk = 31
        targetSdk = 36
        versionCode = 29
        versionName = "0.23.0"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        abortOnError = true
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
}

androidComponents {
    beforeVariants(selector().withBuildType("release")) { variant ->
        variant.hostTests.getValue(HostTestBuilder.UNIT_TEST_TYPE).enable = true
    }
}

dependencies {
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    implementation("app.plait:design")
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    // Compose preview tooling is confined to the debug source set.
    debugImplementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    // Host-side implementation of XmlPullParser. Android supplies the production parser.
    testImplementation("net.sf.kxml:kxml2:2.3.0")
    // Android provides org.json at runtime. Host tests use its JVM implementation.
    testImplementation("org.json:json:20231013")
}

tasks.withType<Test>().configureEach {
    val absIntegration = providers.environmentVariable("ABS_TEST_URL").map { it.isNotBlank() }.orElse(false)
    inputs.property("absIntegrationEnabled", absIntegration)
    outputs.upToDateWhen { !absIntegration.get() }
}

tasks.withType<Test>().configureEach {
    val musicIntegration = providers.environmentVariable("JELLYFIN_TEST_URL").map { it.isNotBlank() }.orElse(false)
    val subsonicIntegration = providers.environmentVariable("SUBSONIC_TEST_URL").map { it.isNotBlank() }.orElse(false)
    inputs.property("jellyfinIntegrationEnabled", musicIntegration)
    inputs.property("subsonicIntegrationEnabled", subsonicIntegration)
    outputs.upToDateWhen { !musicIntegration.get() && !subsonicIntegration.get() }
}
