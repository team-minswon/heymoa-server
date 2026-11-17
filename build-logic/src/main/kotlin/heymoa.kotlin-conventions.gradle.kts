plugins {
    `java-library`
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.spring")
    id("io.spring.dependency-management")
    id("com.diffplug.spotless")
    id("org.jetbrains.kotlinx.kover")
}

val catalog = extensions.getByType<VersionCatalogsExtension>().named("libs")

repositories {
    mavenCentral()
}

val bootBom = catalog.findLibrary("spring-boot-bom").get().get()

dependencyManagement {
    imports {
        mavenBom("${bootBom.module}:${bootBom.versionConstraint.requiredVersion}")
    }
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

kotlin {
    compilerOptions {
        allWarningsAsErrors.set(true)
        // `-Xemit-jvm-type-annotations` 가 없으면 `List<@Valid T>` 의 `@Valid` 가 바이트코드에 안 실려 Hibernate Validator 가 원소 검증을 조용히 건너뛴다.
        freeCompilerArgs.addAll(
            "-Xjsr305=strict",
            "-Xannotation-default-target=param-property",
            "-Xemit-jvm-type-annotations",
        )
    }
}

val ktlintVersion = catalog.findVersion("ktlint").get().requiredVersion

val isRoot = project == rootProject
val kotlinTargets = listOf("src/**/*.kt") + if (isRoot) listOf("build-logic/src/**/*.kt") else emptyList()
val scriptTargets =
    listOf("*.gradle.kts") +
        if (isRoot) listOf("build-logic/*.gradle.kts", "build-logic/src/**/*.gradle.kts") else emptyList()

spotless {
    kotlin {
        target(kotlinTargets)
        ktlint(ktlintVersion)
    }

    kotlinGradle {
        target(scriptTargets)
        ktlint(ktlintVersion)
    }
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()

    // 안 주면 Gradle 워커가 512m 을 박아, 캐시된 Spring 컨텍스트가 쌓이다 OutOfMemoryError 로 죽는다. `-XX:MaxRAMPercentage` 는 워커의 `-Xmx` 에 진다.
    maxHeapSize = "2g"

    // 운영 이미지와 같은 en_US.UTF-8 로 돈다. 한국어 로캘이면 OS 소켓 오류 문구가 달라져 끊김 판정(영문 문구 대조)이 빗나간다.
    environment("LANG", "en_US.UTF-8")
    environment("LC_ALL", "en_US.UTF-8")
}

kover {
    reports {
        filters {
            excludes {
                classes("com.heymoa.Application", "com.heymoa.ApplicationKt")
                annotatedBy("com.querydsl.core.annotations.Generated")
                classes("com.heymoa.support.**")
            }
        }
    }
}
