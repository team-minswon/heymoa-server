// 엔티티를 가진 모듈에 붙는 규약: KSP(Querydsl Q 타입 생성) · `kotlin-jpa` · allopen.
// 모듈 이름을 가정하지 않는다 — 엔티티를 임시로 가지는 모듈에도 그대로 붙인다.
plugins {
    id("heymoa.kotlin-conventions")
    id("org.jetbrains.kotlin.plugin.allopen")
    id("org.jetbrains.kotlin.plugin.jpa")
    id("com.google.devtools.ksp")
}

val catalog = extensions.getByType<VersionCatalogsExtension>().named("libs")

dependencies {
    implementation(catalog.findLibrary("querydsl-jpa").get())
    ksp(catalog.findLibrary("querydsl-ksp-codegen").get())
}

allOpen {
    annotation("jakarta.persistence.Entity")
    annotation("jakarta.persistence.MappedSuperclass")
    annotation("jakarta.persistence.Embeddable")
}
