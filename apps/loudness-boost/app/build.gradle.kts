plugins {
  alias(libs.plugins.android.application)
}

android {
  namespace = "app.loudness"
  compileSdk = 36

  defaultConfig {
    applicationId = "app.loudness"
    // The shared colour roles (plait-design) are API 34+
    minSdk = 34
    targetSdk = 35
    versionCode = 7
    versionName = "1.6"
  }

  buildTypes {
        create("screenshot") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".screenshot"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("debug")
        }
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
      // Personal sideloaded tool: signed with the local debug key
      signingConfig = signingConfigs.getByName("debug")
    }
  }
}

dependencies {
  implementation("app.plait:views")
}

// Run the JVM regression checks using the Android unit-test classpath and the existing dependencies.
val runSettingsTests by tasks.registering(JavaExec::class) {
    group = "verification"
    mainClass = "app.loudness.SettingsTest"
    val unitTest = tasks.named<Test>("testDebugUnitTest").get()
    classpath(unitTest.testClassesDirs, unitTest.classpath)
}

tasks.withType<Test>().configureEach {
    exclude("**/SettingsTest*.class")
    failOnNoDiscoveredTests = false
    if (name == "testDebugUnitTest") dependsOn(runSettingsTests)
}
