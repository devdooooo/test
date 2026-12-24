import com.android.build.api.dsl.ApplicationExtension
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.4.20" apply false
}

// 두 앱이 같이 쓰는 빌드 설정. 앱마다 다른 값(패키지 이름)은 앱 폴더의 build.gradle.kts
subprojects {
    plugins.withId("com.android.application") {
        extensions.configure<ApplicationExtension> {
            // 공통 코드가 앱 코드(App, Hunter, Prefs …)를 그대로 부를 수 있게 두 앱의 코드 패키지를 같게 둠.
            // 앱을 구분하는 applicationId 와는 별개
            namespace = "com.devdooooo.hunt"
            compileSdk = 35
            defaultConfig {
                minSdk = 26
                targetSdk = 35
                // versionCode = GitHub Actions 빌드 번호 (업데이트 비교용, 늘 증가)
                // versionName = 앱 폴더의 version.txt (메이저.마이너.패치 — 메이저: 전체 개편, 마이너: 기능 추가, 패치: 수정)
                val run = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
                versionCode = run
                versionName = file("version.txt").readText().trim().ifEmpty { "0.$run" }
                ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }   // 폰용만 (용량 줄이기)
            }
            sourceSets {
                getByName("main") {
                    java.srcDir(rootProject.file("common/src/main/java"))
                    res.srcDir(rootProject.file("common/src/main/res"))
                    assets.srcDir(rootProject.file("common/src/main/assets"))
                }
                getByName("test") { java.srcDir(rootProject.file("common/src/test/java")) }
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
                // 배포는 release 로만 (Doo 12/23). 서명 키는 debug 와 같은 고정 키 → 기존 앱 위에 그대로 업데이트.
                // 난독화(minify)는 끔 — 켜면 OpenCV·접근성 서비스가 깨질 수 있어 따로 확인 전까지 두지 않음
                getByName("release") {
                    isMinifyEnabled = false
                    if (ksPath != null) signingConfig = signingConfigs.getByName("fixed")
                }
            }
            compileOptions {
                sourceCompatibility = JavaVersion.VERSION_17
                targetCompatibility = JavaVersion.VERSION_17
            }
            testOptions.unitTests {
                isIncludeAndroidResources = true
                all { it.testLogging { showStandardStreams = true; exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL } }
            }
        }

        dependencies {
            "implementation"("androidx.core:core-ktx:1.13.1")
            // 사냥 순서(터치 → 대기 → 확인)를 순서대로 쓰기 위한 코루틴
            "implementation"("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
            // 버튼·글자·NPC 이미지 찾기 (템플릿 매칭)
            "implementation"("org.opencv:opencv:4.10.0")
            // 플로팅 바 상태 시험 (폰 없이 서비스 코드를 돌려 봄)
            "testImplementation"("org.robolectric:robolectric:4.14.1")
            "testImplementation"("junit:junit:4.13.2")
        }

        // 시험이 틀리면 APK 도 안 만듦 → 릴리즈되지 않음 (배포용 release 빌드 기준)
        tasks.matching { it.name == "assembleRelease" }.configureEach { dependsOn("testReleaseUnitTest") }
    }
    tasks.withType<KotlinCompile>().configureEach { compilerOptions.jvmTarget.set(JvmTarget.JVM_17) }
}
