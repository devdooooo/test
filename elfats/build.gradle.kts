plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 나머지 설정은 맨 위 build.gradle.kts (두 앱 공통)
android {
    compileSdk = 36   // kadb 가 요구함. 앱 동작을 정하는 targetSdk 는 그대로
    defaultConfig {
        applicationId = "com.devdooooo.elfats"   // ⚠ 바꾸면 다른 앱이 되어 업데이트가 안 됨
    }
    packaging { resources.excludes += listOf("META-INF/versions/9/OSGI-INF/MANIFEST.MF", "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*") }
}

dependencies {
    // [키보드로 누르기]: 이 기기의 무선 디버깅에 연결 (코틀린 2.4 가 필요해 맨 위 코틀린 버전을 맞춤)
    implementation("com.flyfishxu:kadb:2.1.1")
    implementation("com.squareup.okio:okio:3.17.0")
}
