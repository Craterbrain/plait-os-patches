plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "app.plait.music"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.plait.music"
        minSdk = 31
        targetSdk = 36
        versionCode = 10
        versionName = "1.5.4"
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
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    implementation("app.plait:design")
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
}

// Run the dependency-free JVM regression tests alongside the Android unit-test task.
val debugRegressions = tasks.register<JavaExec>("runDebugRegressionTests") {
    mainClass.set("app.plait.music.RegressionTests")
    classpath = files(
        { tasks.named<Test>("testDebugUnitTest").get().testClassesDirs },
        { tasks.named<Test>("testDebugUnitTest").get().classpath },
    )
}
tasks.withType<Test>().configureEach {
    if (name == "testDebugUnitTest") {
        dependsOn(debugRegressions)
        exclude("**/RegressionTests*.class")
        failOnNoDiscoveredTests.set(false)
    }
}
