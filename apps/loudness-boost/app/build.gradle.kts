import com.android.build.api.variant.HostTestBuilder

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

androidComponents {
  beforeVariants(selector().withBuildType("release")) { variant ->
    variant.hostTests.getValue(HostTestBuilder.UNIT_TEST_TYPE).enable = true
  }
}

dependencies {
  implementation("app.plait:views")
}

// Run the dependency-free checks on each variant's Android unit-test classpath.
for (variant in listOf("Debug", "Release")) {
    val settingsTests = tasks.register<JavaExec>("run${variant}SettingsTests") {
        group = "verification"
        mainClass = "app.loudness.SettingsTest"
        val unitTest = tasks.named<Test>("test${variant}UnitTest").get()
        classpath(unitTest.testClassesDirs, unitTest.classpath)
    }
    tasks.withType<Test>().configureEach {
        if (name == "test${variant}UnitTest") dependsOn(settingsTests)
    }
}

tasks.withType<Test>().configureEach {
    exclude("**/SettingsTest*.class")
    failOnNoDiscoveredTests = false
}
