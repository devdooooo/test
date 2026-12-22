plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.devdooooo.turnhunt"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.devdooooo.turnhunt"
        minSdk = 26
        targetSdk = 35
        // versionCode = GitHub Actions 빌드 번호 (업데이트 비교용, 늘 증가)
        // versionName = 저장소 맨 위 version.txt (메이저.마이너.패치 — 메이저: 전체 개편, 마이너: 기능 추가, 패치: 수정)
        val run = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionCode = run
        versionName = rootProject.file("version.txt").takeIf { it.exists() }?.readText()?.trim()?.ifEmpty { null } ?: "0.$run"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }   // 폰용만 (용량 줄이기)
    }
    // 빌드 서버에서는 고정 키(KS_PATH)로 서명 → 지우지 않고 업데이트 가능
    val ksPath = System.getenv("KS_PATH")
    signingConfigs {
        if (ksPath != null) create("fixed") {
            storeFile = file(ksPath)
            storePassword = System.getenv("KS_PASS")
            keyAlias = "autotapper"
            keyPassword = System.getenv("KS_PASS")
        }
    }
    buildTypes {
        getByName("debug") { if (ksPath != null) signingConfig = signingConfigs.getByName("fixed") }
        release { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    testOptions.unitTests {
        isIncludeAndroidResources = true
        all { it.testLogging { showStandardStreams = true; exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL } }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    // 턴 순서(터치 → 대기 → 확인)를 순서대로 쓰기 위한 코루틴
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    // 버튼·글자·NPC 이미지 찾기 (템플릿 매칭)
    implementation("org.opencv:opencv:4.10.0")
    // 플로팅 바 상태 시험 (폰 없이 서비스 코드를 돌려 봄)
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("junit:junit:4.13.2")
}

// 시험이 틀리면 APK 도 안 만듦 → 릴리즈되지 않음
tasks.matching { it.name == "assembleDebug" }.configureEach { dependsOn("testDebugUnitTest") }
