import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
}

base.archivesName.set("Wayfinder")

android {
  namespace = "com.droid.wayfinder"
  compileSdk = 37
  defaultConfig {
    applicationId = "com.droid.wayfinder"
    minSdk = 30
    targetSdk = 36
    // Bump every release. Google Play already has 13 (the Play build of v2.1), so releases continue monotonically.
    versionCode = 63
    versionName = "5.5.3"
    // Target 64-bit ARM devices (Android 11+ / minSdk 30) to avoid shipping unused x86/x86_64/32-bit TFLite native libs (~22 MB saved).
    ndk {
      abiFilters += listOf("arm64-v8a")
    }
  }

  androidResources {
    noCompress += "tflite"
  }

  signingConfigs {
    val keystorePath = providers.environmentVariable("WAYFINDER_KEYSTORE_PATH").orNull?.takeIf { it.isNotBlank() }
    val keystorePassword = providers.environmentVariable("WAYFINDER_KEYSTORE_PASSWORD").orNull?.takeIf { it.isNotBlank() }
    val keyAliasName = providers.environmentVariable("WAYFINDER_KEY_ALIAS").orNull?.takeIf { it.isNotBlank() }
    val keyPass = providers.environmentVariable("WAYFINDER_KEY_PASSWORD").orNull?.takeIf { it.isNotBlank() }
    val keystoreFile = keystorePath?.let(::file)?.takeIf { it.isFile }
    if (keystoreFile != null && keystorePassword != null && keyAliasName != null && keyPass != null) {
      create("release") {
        storeFile = keystoreFile
        storePassword = keystorePassword
        keyAlias = keyAliasName
        keyPassword = keyPass
      }
    }
  }

  buildTypes {
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfigs.findByName("release")?.let { signingConfig = it }
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  buildFeatures {
    compose = true
    aidl = false
    buildConfig = false
    shaders = false
  }
  testOptions {
    unitTests.isReturnDefaultValues = true
    unitTests.isIncludeAndroidResources = true
    val roboRepoUrl = providers.systemProperty("robolectric.dependency.repo.url")
      .orElse("https://maven-central.storage-download.googleapis.com/maven2/")
    val roboRepoId = providers.systemProperty("robolectric.dependency.repo.id")
      .orElse("mavenCentralGcsMirror")
    unitTests.all { testTask ->
      testTask.maxHeapSize = "1536m"
      // Point Robolectric's runtime android-all SDK fetcher at the GCS Maven Central mirror
      // instead of repo1.maven.org so CI runners avoid shared-IP HTTP 429 rate limits.
      testTask.systemProperty("robolectric.dependency.repo.url", roboRepoUrl.get())
      testTask.systemProperty("robolectric.dependency.repo.id", roboRepoId.get())
    }
  }
  bundle {
    language {
      // Keep all packaged locale resources inside the base AAB so Android 13+ per-app language switching works offline.
      enableSplit = false
    }
  }
  packaging {
    jniLibs {
      // Compress native .so libraries (TFLite / GPU delegate) inside the APK (~4 MB saved).
      useLegacyPackaging = true
    }
    dex {
      // Compress DEX bytecode inside the APK.
      useLegacyPackaging = true
    }
    resources {
      excludes += "/META-INF/{AL2.0,LGPL2.1,DEPENDENCIES,INDEX.LIST,LICENSE*,NOTICE*}"
      excludes += "META-INF/versions/**"
      excludes += "META-INF/*.kotlin_module"
    }
  }
}

kotlin {
  compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)

  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)

  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  implementation("androidx.compose.material:material-icons-extended")
  debugImplementation(libs.androidx.compose.ui.tooling)

  implementation("io.coil-kt.coil3:coil-compose:3.3.0")
  implementation("io.coil-kt.coil3:coil-video:3.3.0")
  implementation(libs.androidx.media3.exoplayer)
  implementation(libs.androidx.media3.inspector)
  implementation(libs.androidx.media3.ui.compose)
  implementation(libs.androidx.exifinterface)

  implementation("com.hierynomus:smbj:0.14.0")
  implementation("com.rapid7.client:dcerpc:0.12.0")
  // dcerpc drags in guava 18 (CVE-2018-10237, CVE-2020-8908, CVE-2023-2976); it only uses stable io/base APIs.
  implementation("com.google.guava:guava:33.7.2-android")
  // 1.80 is affected by CVE-2025-14813 (fixed in 1.80.2 / 1.81.1+).
  implementation("org.bouncycastle:bcprov-jdk18on:1.86")
  implementation("org.slf4j:slf4j-nop:1.7.36")
  // WebDAV (PROPFIND/GET/PUT/MKCOL/MOVE/DELETE) and FTP/FTPS network locations.
  implementation("com.squareup.okhttp3:okhttp:4.12.0")
  implementation("commons-net:commons-net:3.13.0")
  implementation("org.apache.commons:commons-compress:1.27.1")
  // SFTP / SSH client (pure Java, modern Ed25519/ECDSA/RSA) for SFTP mounts and SSH terminal drawer.
  implementation("com.github.mwiede:jsch:0.2.21")
  // Expanded archive formats: .7z (LZMA/LZMA2 via commons-compress + xz) and .rar (pure Java junrar).
  implementation("org.tukaani:xz:1.10")
  implementation("com.github.junrar:junrar:7.5.5")
  // Shizuku privileged access (for /Android/data, /Android/obb, and system files without root).
  implementation("dev.rikka.shizuku:api:13.1.5")
  implementation("dev.rikka.shizuku:provider:13.1.5")
  // One UI 9 in-app backdrop glass & progressive edge veils (compatible with compileSdk 36 / AGP 9.0.1).
  implementation("dev.chrisbanes.haze:haze:1.6.10")
  // On-device neural vision models via Google Play Services LiteRT (auto-accelerated on Snapdragon NPU & MediaTek NeuroPilot APU).
  implementation("com.google.android.gms:play-services-mlkit-subject-segmentation:16.0.0-beta1")
  implementation("com.google.android.gms:play-services-mlkit-face-detection:17.1.0")
  implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.10.2")
  // LiteRT (TensorFlow Lite) runtime for Qualcomm AI Hub SegFormer-Base ADE20K neural Sky Segmentation.
  implementation("com.google.ai.edge.litert:litert:1.4.0")
  implementation("com.google.ai.edge.litert:litert-gpu:1.4.0")

  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  // Real XmlPullParser implementation for the WebDAV multistatus parser tests (android.jar only has stubs).
  testImplementation("net.sf.kxml:kxml2:2.3.0")
  // QA: headless Robolectric + Compose UI tests, WebDAV (MockWebServer) and FTP (embedded Apache FtpServer) integration tests.
  testImplementation(composeBom)
  testImplementation("org.robolectric:robolectric:4.16")
  testImplementation("androidx.test:core-ktx:1.7.0")
  testImplementation("androidx.test.ext:junit:1.3.0")
  testImplementation("androidx.compose.ui:ui-test-junit4")
  debugImplementation("androidx.compose.ui:ui-test-manifest")
  testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
  testImplementation("org.apache.ftpserver:ftpserver-core:1.2.0")
}

configurations.all {
  // dcerpc drags in an old BouncyCastle that clashes with bcprov-jdk18on.
  exclude(group = "org.bouncycastle", module = "bcprov-jdk15on")
  // guava 18 (via dcerpc) already contains ListenableFuture.
  exclude(group = "com.google.guava", module = "listenablefuture")
}
