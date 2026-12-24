plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.devdooooo.keytest"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.devdooooo.keytest"
        minSdk = 30          // 무선 디버깅은 안드로이드 11부터
        targetSdk = 35
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "0.1.$versionCode"
    }
    val ks = System.getenv("KS_PATH")
    signingConfigs {
        if (ks != null) create("fixed") {
            storeFile = file(ks)
            storePassword = System.getenv("KS_PASS")
            keyAlias = "autotapper"
            keyPassword = System.getenv("KS_PASS")
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            if (ks != null) signingConfig = signingConfigs.getByName("fixed")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging { resources.excludes += listOf("META-INF/versions/9/OSGI-INF/MANIFEST.MF", "META-INF/DEPENDENCIES") }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation("com.flyfishxu:kadb:2.1.5")
    implementation("com.flyfishxu:kadb-mdns:2.1.5")
    implementation("com.squareup.okio:okio:3.18.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
}
