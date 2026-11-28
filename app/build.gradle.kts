import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
  alias(libs.plugins.kotlin.serialization)
}

android {
  // 保持与现有 Kotlin 源码中 R / BuildConfig 的包名一致，切勿随意改动
  namespace = "com.example"
  compileSdk = 36

  defaultConfig {
    applicationId = "com.lntano.geminicard"
    minSdk = 26
    targetSdk = 36
    versionCode = 10 + (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1)
    versionName =
      System.getenv("RELEASE_VERSION")?.removePrefix("v")?.takeIf { it.isNotBlank() }
        ?: System.getenv("GITHUB_SHA")?.take(7)?.let { "1.0.0-dev-$it" }
        ?: "1.0.0"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  // 双轨签名配置：同时兼容 GitHub Actions Secrets 与 Google AI Studio 环境变量
  signingConfigs {
    create("release") {
      val keystorePath =
        System.getenv("SIGNING_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }
          ?: System.getenv("KEYSTORE_FILE")?.takeIf { it.isNotBlank() }
          ?: System.getenv("KEYSTORE_PATH")?.takeIf { it.isNotBlank() }
          ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword =
        System.getenv("SIGNING_STORE_PASSWORD")?.takeIf { it.isNotBlank() }
          ?: System.getenv("KEYSTORE_PASSWORD")?.takeIf { it.isNotBlank() }
          ?: System.getenv("STORE_PASSWORD")
      keyAlias =
        System.getenv("SIGNING_KEY_ALIAS")?.takeIf { it.isNotBlank() }
          ?: System.getenv("KEY_ALIAS")?.takeIf { it.isNotBlank() }
          ?: "upload"
      keyPassword =
        System.getenv("SIGNING_KEY_PASSWORD")?.takeIf { it.isNotBlank() }
          ?: System.getenv("KEY_PASSWORD")
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      signingConfig = signingConfigs.getByName("debugConfig")
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }

  buildFeatures {
    compose = true
    buildConfig = true
  }

  testOptions { unitTests { isIncludeAndroidResources = true } }

  lint {
    checkReleaseBuilds = false
    abortOnError = false
  }

  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  ignoreList.add("FIREBASE_APPCHECK_DEBUG_TOKEN")
}

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

dependencies {
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.kotlinx.serialization.json)

  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)

  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)

  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
}
