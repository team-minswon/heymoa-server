// 엔티티를 가진 모듈에 붙는 규약: KSP(Querydsl Q 타입 생성) · `kotlin-jpa` · allopen.
// 모듈 이름을 가정하지 않는다 — 엔티티를 가진 모듈(persistence, 조립 모듈)에 붙인다.
plugins {
    id("heymoa.kotlin-conventions")
    id("org.jetbrains.kotlin.plugin.allopen")
    id("org.jetbrains.kotlin.plugin.jpa")
    id("com.google.devtools.ksp")
}

val catalog = extensions.getByType<VersionCatalogsExtension>().named("libs")

dependencies {
    // 생성된 Q 타입이 이 타입을 쓰므로 이 모듈을 의존하는 모듈에도 보여야 한다
    api(catalog.findLibrary("querydsl-jpa").get())
    ksp(catalog.findLibrary("querydsl-ksp-codegen").get())
}

allOpen {
    annotation("jakarta.persistence.Entity")
    annotation("jakarta.persistence.MappedSuperclass")
    annotation("jakarta.persistence.Embeddable")
}
