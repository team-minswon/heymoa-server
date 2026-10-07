// 모든 Kotlin 모듈에 붙는 규약. 새 모듈은 이 플러그인 하나로 컴파일러 옵션·toolchain·포맷·테스트 환경·
// 커버리지 필터·Boot BOM 을 같이 받는다. `kotlin-spring` 도 여기 있다 — 스프링 빈을 가진 클래스가
// 프록시를 쓰려면 열려 있어야 하고, 빠지면 컴파일은 되고 기동에서 실패한다.
plugins {
    // `api` 구성 — 포트 시그니처에 나오는 라이브러리 타입을 소비 모듈에 보이게 한다(안 보이면 `Cannot access class`)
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

// 같은 Boot BOM 을 모든 모듈에 건다. 한 모듈에만 걸면 버전 없는 선언을 쓰는 다른 모듈이 해석에 실패한다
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
        // `-Xemit-jvm-type-annotations` 가 없으면 `List<@Valid T>` 의 `@Valid` 가 바이트코드에 안 실려
        // Hibernate Validator 가 원소 검증을 **조용히** 건너뛴다. `ProjectSummaryResultRequestTest` 가
        // 이 플래그를 지킨다 (APP-681).
        freeCompilerArgs.addAll(
            "-Xjsr305=strict",
            "-Xannotation-default-target=param-property",
            "-Xemit-jvm-type-annotations",
        )
    }
}

val ktlintVersion = catalog.findVersion("ktlint").get().requiredVersion

// 루트는 `build-logic` 도 검사한다 — 규약 플러그인이 포맷 규칙의 원본이라 자기는 안 지키면 안 된다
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

    // **안 주면 Gradle 워커가 512m 을 박는다.** 빈 프로젝트로 재현해 확인했다. 이 스위트는
    // Spring 컨텍스트를 여러 벌 캐시하고 그것들이 JVM 이 끝날 때까지 안 닫히므로, 클래스패스가
    // 조금만 늘어도 컨텍스트를 하나 더 만들다 OutOfMemoryError 로 죽는다.
    // `-XX:MaxRAMPercentage` 로는 안 된다 -- 워커가 주는 `-Xmx` 가 이긴다.
    maxHeapSize = "2g"

    // WebSocket 계약 테스트가 루트 asyncapi.yml을 직접 읽는다. 입력으로 선언하지 않으면
    // 계약만 고쳤을 때 :test가 UP-TO-DATE로 건너뛰어, 정작 필요한 순간에 안 돈다.
    inputs.file(rootProject.file("asyncapi.yml")).withPropertyName("asyncApiContract")

    // 운영 이미지와 같은 로캘로 돈다(`deploy/app/Dockerfile` 의 베이스가 en_US.UTF-8). OS 소켓 오류 문구가 로캘을 따라가는데,
    // 한국어 로캘에서는 "상대편이 연결을 끊음" 이 되어 끊김 판정(영문 문구 대조)이 빗나가 운영과 다른 결과가 난다
    environment("LANG", "en_US.UTF-8")
    environment("LC_ALL", "en_US.UTF-8")
}

kover {
    reports {
        filters {
            excludes {
                classes("com.heymoa.Application", "com.heymoa.ApplicationKt")
                annotatedBy("com.querydsl.core.annotations.Generated")
                // 모듈의 testFixtures(`support/…` 지원 코드)가 집계에 섞이지 않게 한다(APP-955). 기준선 리포트에 이 패키지 클래스는 없었다
                classes("com.heymoa.support.**")
            }
        }
    }
}
