plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
}

android {
  namespace = "com.sujuan.archive"
  compileSdk = 36

  defaultConfig {
    applicationId = "com.sujuan.archive"
    minSdk = 26
    // 对齐参考软件 OK影视 / FongMi TVBox（targetSdk=28），允许第三方 TVBox Spider JAR 正常加载内置 native .so 解密器与动态 DEX
    @Suppress("ExpiredTargetSdkVersion")
    targetSdk = 28
    versionCode = 14
    versionName = "2.6.0"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  signingConfigs {
    getByName("debug") {
      val sharedKeystore = file("archive-selfsign.jks")
      if (sharedKeystore.exists()) {
        storeFile = sharedKeystore
        storePassword = "archive123"
        keyAlias = "archive_selfsign"
        keyPassword = "archive123"
      }
    }
  }

  buildTypes {
    release {
      isMinifyEnabled = false
      signingConfig = signingConfigs.getByName("debug")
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
    compose = true
    aidl = false
    buildConfig = false
    shaders = false
  }

  packaging {
    jniLibs {
      useLegacyPackaging = true
    }
    resources {
      excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
  }
}

kotlin {
  jvmToolchain(17)
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)
  androidTestImplementation(composeBom)

  // Core Android
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)

  // Compose UI
  implementation(libs.androidx.compose.foundation)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)

  // Coroutines & Serialization
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.serialization.json)

  // 书源网络抓取、HTML/CSS/XPath/JS 规则解析、防盗链封面与漫画图片加载
  implementation(libs.okhttp)
  implementation(libs.jsoup)
  implementation(libs.jsoup.xpath)
  implementation(libs.rhino)
  implementation(libs.coil.compose)
  // TVBox Spider JAR 宿主共享运行时依赖（对齐 FongMi/OK影视：Gson、ZXing 扫码二维码、RE2J 正则与 SLF4J）
  implementation("com.google.code.gson:gson:2.11.0")
  implementation("com.google.zxing:core:3.5.3")
  implementation("com.google.re2j:re2j:1.7")
  implementation("org.slf4j:slf4j-nop:2.0.16")

  // 影视放映室播放器（Media3 ExoPlayer + HLS/DASH + OkHttp 自定义防盗链请求头）
  implementation(libs.androidx.media3.exoplayer)
  implementation(libs.androidx.media3.exoplayer.hls)
  implementation(libs.androidx.media3.exoplayer.dash)
  implementation(libs.androidx.media3.datasource.okhttp)
  implementation(libs.androidx.media3.ui)

  // Preview Tooling
  debugImplementation(libs.androidx.compose.ui.tooling)
  debugImplementation(libs.androidx.compose.ui.test.manifest)

  // Unit & UI Tests
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.espresso.core)
}
