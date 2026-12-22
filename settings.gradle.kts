pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "DuduHunt"
// common 은 모듈이 아니라 두 앱에 같이 들어가는 소스 폴더 (build.gradle.kts 의 sourceSets)
include(":turnhunt", ":elfats")
