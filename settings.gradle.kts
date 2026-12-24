pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google(); mavenCentral()
        // kadb(요정사냥의 [키보드로 누르기])가 쓰는 spake2-java 만 여기서 받음
        maven("https://jitpack.io") { content { includeGroup("com.github.Flyfish233") } }
    }
}
rootProject.name = "DuduHunt"
// common 은 모듈이 아니라 두 앱에 같이 들어가는 소스 폴더 (build.gradle.kts 의 sourceSets)
include(":turnhunt", ":elfats")
