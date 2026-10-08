rootProject.name = "build-logic"

dependencyResolutionManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
    versionCatalogs {
        // 루트와 같은 파일입니다. 플러그인 버전이 한 곳에서만 정해집니다
        create("libs") {
            from(files("../gradle/libs.versions.toml"))
        }
    }
}
