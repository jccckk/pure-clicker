import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
}

fun resolveGitSha(): String = try {
  // Use Gradle's process environment so empty Git configuration values survive on Windows.
  fun git(vararg args: String): String = providers.exec {
    workingDir(rootProject.projectDir)
    commandLine("git", *args)
  }.standardOutput.asText.get().trim()

  val sha = git("rev-parse", "--short=7", "HEAD")
  when {
    !sha.matches(Regex("[0-9a-fA-F]{7,}")) -> "nogit"
    git("status", "--porcelain").isNotEmpty() -> "$sha-dirty"
    else -> sha
  }
} catch (_: Exception) {
  "nogit"
}

val buildGitSha = resolveGitSha()
val buildTimestamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())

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
    versionCode = 39
    versionName = "1.0.38"
    buildConfigField("String", "BUILD_GIT_SHA", "\"$buildGitSha\"")
    buildConfigField("String", "BUILD_TIME", "\"$buildTimestamp\"")
  }

  signingConfigs {
    create("release") {
      if (ksPropsFile.exists()) {
        storeFile = file(ksProps.getProperty("storeFile"))
        storePassword = ksProps.getProperty("storePassword")
        keyAlias = ksProps.getProperty("keyAlias")
        keyPassword = ksProps.getProperty("keyPassword")
      }
      enableV1Signing = false
      enableV2Signing = true
      enableV3Signing = true
    }
  }

  buildTypes {
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      vcsInfo {
        include = false
      }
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
    buildConfig = true
    resValues = false
    shaders = false
  }

  dependenciesInfo {
    includeInApk = false
    includeInBundle = false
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
