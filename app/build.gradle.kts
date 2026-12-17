import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
}

val ksPropsFile = rootProject.file("keystore.properties")
val ksProps = Properties().apply {
  if (ksPropsFile.exists()) {
    ksPropsFile.inputStream().use { load(it) }
  }
}

android {
  namespace = "com.pure.clicker"
  compileSdk = 36

  defaultConfig {
    applicationId = "com.pure.clicker"
    minSdk = 24
    targetSdk = 35
    versionCode = 11
    versionName = "1.0.10"
  }

  signingConfigs {
    create("release") {
      if (ksPropsFile.exists()) {
        storeFile = file(ksProps.getProperty("storeFile"))
        storePassword = ksProps.getProperty("storePassword")
        keyAlias = ksProps.getProperty("keyAlias")
        keyPassword = ksProps.getProperty("keyPassword")
      }
      enableV1Signing = true
      enableV2Signing = true
      enableV3Signing = true
    }
  }

  buildTypes {
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      signingConfig = if (ksPropsFile.exists()) {
        signingConfigs.getByName("release")
      } else {
        signingConfigs.getByName("debug")
      }
      proguardFiles(
        getDefaultProguardFile("proguard-android-optimize.txt"),
        "proguard-rules.pro"
      )
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }

  buildFeatures {
    aidl = true
    buildConfig = false
    resValues = false
    shaders = false
  }

  packaging {
    resources {
      excludes += setOf(
        "/META-INF/{AL2.0,LGPL2.1}",
        "/META-INF/*.kotlin_module",
        "/META-INF/version-control-info.textproto",
        "DebugProbesKt.bin",
        "kotlin/**"
      )
    }
  }
}

dependencies {
  implementation(libs.shizuku.api)
  implementation(libs.shizuku.provider)
  testImplementation(libs.junit)
}
