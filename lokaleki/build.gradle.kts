plugins { alias(libs.plugins.android.library) }

android {
  namespace = "com.example.lokaleki"
  compileSdk { version = release(36) { minorApiLevel = 1 } }
  defaultConfig { minSdk = 24 }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
}

dependencies {
  // 0.17.0 und neuer brauchen Kotlin 2.3. Bibliothek und Modellfassung (`Modelldatei.kt`) gehören zusammen: nur gemeinsam erneuern.
  implementation("com.google.ai.edge.litertlm:litertlm-android:0.16.1")
  implementation(libs.kotlinx.coroutines.android)
}
