plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.devdooooo.clan"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.devdooooo.clan"   // ⚠ 바꾸면 다른 앱이 되어 업데이트가 안 됨
        minSdk = 26
        targetSdk = 35
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = file("version.txt").readText().trim()
        // 서버 주소는 공개 저장소에 적지 않고 GitHub 비밀 값에서 빌드할 때만 넣음. 없으면 연결 안 되는 시험용 앱
        buildConfigField("String", "SERVER", "\"${(System.getenv("CLAN_SERVER") ?: "").trim()}\"")
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }
    buildFeatures { buildConfig = true }
    val ksPath = System.getenv("KS_PATH")
    signingConfigs {
        if (ksPath != null) create("fixed") {
            storeFile = file(ksPath); storePassword = System.getenv("KS_PASS"); keyAlias = "autotapper"; keyPassword = System.getenv("KS_PASS")
        }
    }
    // 나눠 주는 것은 배포용(release)만. 예전 개발용과 같은 키라 그대로 업데이트됨
    buildTypes { getByName("release") { isDebuggable = false; isMinifyEnabled = false; if (ksPath != null) signingConfig = signingConfigs.getByName("fixed") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    testOptions.unitTests {
        isIncludeAndroidResources = true
        all { it.testLogging { showStandardStreams = true; exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL } }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    // 화면의 한글 읽기 (폰 안에서만 처리, 인터넷으로 보내지 않음)
    implementation("com.google.mlkit:text-recognition-korean:16.0.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}

// 시험이 틀리면 APK 도 안 만듦
tasks.matching { it.name == "assembleRelease" }.configureEach { dependsOn("testDebugUnitTest") }
