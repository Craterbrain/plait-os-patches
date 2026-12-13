plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
}

android {
  namespace = "app.plait.design.sample"
  compileSdk = 36

  defaultConfig {
    applicationId = "app.plait.design.sample"
    minSdk = 34
    targetSdk = 35
    versionCode = 2
    versionName = "0.2"
  }

  buildFeatures { compose = true }
}

dependencies {
  implementation(project(":design"))
  implementation(project(":views"))
  implementation(libs.androidx.activity.compose)
}
