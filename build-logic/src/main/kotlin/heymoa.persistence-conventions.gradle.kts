plugins {
    id("heymoa.kotlin-conventions")
    id("org.jetbrains.kotlin.plugin.allopen")
    id("org.jetbrains.kotlin.plugin.jpa")
    id("com.google.devtools.ksp")
}

val catalog = extensions.getByType<VersionCatalogsExtension>().named("libs")

dependencies {
    api(catalog.findLibrary("querydsl-jpa").get())
    ksp(catalog.findLibrary("querydsl-ksp-codegen").get())
}

allOpen {
    annotation("jakarta.persistence.Entity")
    annotation("jakarta.persistence.MappedSuperclass")
    annotation("jakarta.persistence.Embeddable")
}
