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
        // GitHub Actions 빌드 번호로 버전 자동 증가 (업데이트 설치 가능하게)
        val run = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionCode = run
        versionName = "0.$run"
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
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    // 턴 순서(터치 → 대기 → 확인)를 순서대로 쓰기 위한 코루틴
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    // 버튼·글자·NPC 이미지 찾기 (템플릿 매칭)
    implementation("org.opencv:opencv:4.10.0")
}
