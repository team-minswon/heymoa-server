plugins {
    `kotlin-dsl`
}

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
