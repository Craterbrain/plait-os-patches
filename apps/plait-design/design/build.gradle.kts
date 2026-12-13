plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.compose.compiler)
}

android {
  namespace = "app.plait.design"
  compileSdk = 36

  defaultConfig {
    minSdk = 24   // Angel runs on Android 7; without wallpaper colours (before 12) PlaitTheme uses its own blue
    consumerProguardFiles("consumer-rules.pro")
  }

  buildFeatures { compose = true }
}

dependencies {
  api(platform(libs.androidx.compose.bom))
  api(libs.androidx.compose.ui)
  api(libs.androidx.compose.material3)
  implementation(libs.androidx.core.ktx)
}
