import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
}

fun resolveGitSha(): String = try {
  val proc = ProcessBuilder("git", "rev-parse", "--short=7", "HEAD")
    .directory(rootProject.projectDir)
    .redirectErrorStream(true)
    .start()
  val sha = proc.inputStream.bufferedReader().readText().trim()
  proc.waitFor()
  val dirtyProc = ProcessBuilder("git", "status", "--porcelain")
    .directory(rootProject.projectDir)
    .redirectErrorStream(true)
    .start()
  val dirty = dirtyProc.inputStream.bufferedReader().readText().trim().isNotEmpty()
  dirtyProc.waitFor()
  if (sha.matches(Regex("[0-9a-fA-F]{7,}"))) {
    if (dirty) "$sha-dirty" else sha
  } else {
    "nogit"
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
    versionCode = 36
    versionName = "1.0.35"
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
