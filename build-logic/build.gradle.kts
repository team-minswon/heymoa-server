plugins {
    `kotlin-dsl`
}

// 규약 플러그인이 `plugins { id(...) }` 로 쓰는 플러그인들을 이 빌드의 클래스패스에 올립니다.
// 버전은 버전 카탈로그의 [plugins] 에서만 옵니다 (플러그인 마커 좌표로 바꿔 선언합니다).
fun Provider<PluginDependency>.asDependency() = map { "${it.pluginId}:${it.pluginId}.gradle.plugin:${it.version}" }

dependencies {
    implementation(libs.plugins.kotlin.jvm.asDependency())
    implementation(libs.plugins.kotlin.spring.asDependency())
    implementation(libs.plugins.kotlin.jpa.asDependency())
    implementation(libs.plugins.spring.boot.asDependency())
    implementation(libs.plugins.spring.dependency.management.asDependency())
    implementation(libs.plugins.ksp.asDependency())
    implementation(libs.plugins.spotless.asDependency())
    implementation(libs.plugins.kover.asDependency())
    implementation(libs.plugins.restdocs.api.spec.asDependency())
}
