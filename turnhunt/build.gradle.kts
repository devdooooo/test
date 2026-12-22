plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 나머지 설정은 맨 위 build.gradle.kts (두 앱 공통)
android {
    defaultConfig {
        applicationId = "com.devdooooo.turnhunt"   // ⚠ 바꾸면 다른 앱이 되어 업데이트가 안 됨
    }
}
