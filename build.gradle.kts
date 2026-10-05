plugins {
    kotlin("jvm") version "2.3.21"
    kotlin("plugin.spring") version "2.3.21"
    kotlin("plugin.jpa") version "2.3.21"

    id("org.springframework.boot") version "4.1.1"
    id("io.spring.dependency-management") version "1.1.7"

    id("com.google.devtools.ksp") version "2.3.12"
    id("com.diffplug.spotless") version "8.7.0"
    id("com.epages.restdocs-api-spec") version "0.20.1"
    id("org.jetbrains.kotlinx.kover") version "0.9.9"
}

group = "com.heymoa"
version = "0.0.1-SNAPSHOT"
description = "heymoa"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

repositories {
    mavenCentral()
}

val querydslVersion = "7.6"
val testcontainersVersion = "2.0.5"
val restassuredVersion = "6.0.1"
val kotestVersion = "6.2.5"
val mockkVersion = "1.14.11"
val springMockkVersion = "5.0.1"
val ktlintVersion = "1.8.0"
val hypersistenceUtilsVersion = "3.16.0"
val restdocsApiSpecVersion = "0.20.1"
val resilience4jVersion = "2.4.0"
val mockWebServerVersion = "5.5.0"
// spring-cloud-aws 4.1.1 의 BOM 이 핀하는 값과 같다. 둘이 다르면 Gradle 이 높은 쪽을
// 고르므로 눈에 안 보이게 올라간다 -- 여기서 맞춰 둔다
val awsSdkVersion = "2.54.3"
val springCloudAwsVersion = "4.1.1"
// MCP Java SDK. `mcp` 는 `mcp-core` + Jackson 3 매퍼라 Boot 4 의 `tools.jackson` 과 같은 줄이다.
// Spring AI 스타터를 쓰지 않는 이유는 ADR(PRO-54) — 코어의 상태 없는 서블릿 전송만으로 충분하다
val mcpSdkVersion = "2.0.1"

dependencies {
    // ── 웹·HTTP ──────────────────────────────────────────────────────────────────
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    // Boot 4 모듈 분할: RestClient·RestClientCustomizer 가 web 스타터에서 빠졌다
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-websocket")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("tools.jackson.module:jackson-module-kotlin")
    // 초대 메일 본문 템플릿 (`resources/templates/email/`)
    implementation("org.springframework.boot:spring-boot-starter-thymeleaf")

    // ── 외부 에이전트 연결 (MCP, PRO-54) ───────────────────────────────────────────
    implementation("io.modelcontextprotocol.sdk:mcp:$mcpSdkVersion")

    // ── 나가는 호출의 회복력 ──────────────────────────────────────────────────────
    // 차단기는 `@CircuitBreaker` 애노테이션으로 겁니다. 그 애스펙트와 설정 바인딩, Micrometer
    // 등록이 전부 이 스타터에 들어 있습니다.
    implementation("io.github.resilience4j:resilience4j-spring-boot4:$resilience4jVersion")
    // AOP 스타터는 Boot 4 에서 `spring-boot-starter-aspectj` 로 **개명**됐습니다. 선언하는 근거는
    // 마이그레이션 가이드의 기준 그대로입니다 -- 클래스패스에 `@Aspect` 사용자(resilience4j)가
    // 있고 r4j 의 POM 은 aspectj 를 선언하지 않습니다. 지금은 `starter-data-jpa → spring-aspects`
    // 가 weaver 를 같이 끌고 와서 이 줄을 빼도 즉시 죽지는 않지만, 남의 전이 의존에 기대지
    // 않습니다.
    implementation("org.springframework.boot:spring-boot-starter-aspectj")

    // ── 보안 ─────────────────────────────────────────────────────────────────────
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-client")
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-resource-server")
    // 외부 에이전트 OAuth 인가 서버(APP-885). 자동 구성은 application.yml 에서 빼고 켜졌을 때만 직접 올린다
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-authorization-server")

    // ── 데이터 ───────────────────────────────────────────────────────────────────
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("io.hypersistence:hypersistence-utils-hibernate-73:$hypersistenceUtilsVersion")
    implementation("io.github.openfeign.querydsl:querydsl-jpa:$querydslVersion")
    ksp("io.github.openfeign.querydsl:querydsl-ksp-codegen:$querydslVersion")
    runtimeOnly("org.postgresql:postgresql")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.springframework.boot:spring-boot-starter-data-redis")

    // ── AWS (S3 · SES · SQS · ECS · ELB) ───────────────────────────────────────────────
    implementation(platform("software.amazon.awssdk:bom:$awsSdkVersion"))
    implementation("software.amazon.awssdk:s3")
    implementation("software.amazon.awssdk:sesv2")
    // 태스크가 내려가는지를 제어면에 묻는다 — 메타데이터는 SIGTERM 무렵에야 안다
    implementation("software.amazon.awssdk:ecs")
    // 그리고 ALB 가 나를 뺐는지를 묻는다 — 빼기 전에 옮기면 새 소켓이 옛 태스크로 온다(APP-738)
    implementation("software.amazon.awssdk:elasticloadbalancingv2")
    implementation(platform("io.awspring.cloud:spring-cloud-aws-dependencies:$springCloudAwsVersion"))
    implementation("io.awspring.cloud:spring-cloud-aws-starter-sqs")

    // ── 관측 ─────────────────────────────────────────────────────────────────────
    implementation("org.springframework.boot:spring-boot-starter-actuator")

    // ── Kotlin ───────────────────────────────────────────────────────────────────
    implementation("org.jetbrains.kotlin:kotlin-reflect")

    // ── 테스트: Spring 슬라이스 ──────────────────────────────────────────────────
    // `spring-boot-starter-test` 는 안 적습니다 -- 아래 둘이 물고 옵니다.
    // Boot 4 모듈 분할: @WebMvcTest 가 spring-boot-test-autoconfigure 에서 빠졌다
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    // Boot 4 모듈 분할: `@WithSecurityContext` 계열이 제대로 돌려면 raw `spring-security-test`
    // 가 아니라 이 스타터가 필요하다고 마이그레이션 가이드가 못박는다. 리스너는 지금도
    // `spring-security-test` 의 `spring.factories` 에서 등록되지만, `@WebMvcTest` 슬라이스에
    // `SecurityFilterChain` 을 넣어 주는 것은 이쪽뿐이다 -- 지금은 `AbstractWebTest` 의
    // `@Import(SecurityConfig)` 가 우연히 그 자리를 대신하고 있다.
    testImplementation("org.springframework.boot:spring-boot-starter-security-test")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    // ── 테스트: 단언·목 ──────────────────────────────────────────────────────────
    testImplementation("io.kotest:kotest-runner-junit5:$kotestVersion")
    testImplementation("io.kotest:kotest-assertions-core:$kotestVersion")
    testImplementation("io.mockk:mockk:$mockkVersion")
    testImplementation("com.ninja-squad:springmockk:$springMockkVersion")

    // ── 테스트: 바깥 흉내 (DB 컨테이너 · 외부 HTTP 목 · REST 호출) ───────────────
    testImplementation("org.testcontainers:testcontainers-postgresql:$testcontainersVersion")
    testImplementation("com.squareup.okhttp3:mockwebserver:$mockWebServerVersion")
    testImplementation("io.rest-assured:rest-assured:$restassuredVersion")

    // ── 테스트: REST 계약 문서화 (`./gradlew clean openapi3`) ────────────────────
    testImplementation("org.springframework.restdocs:spring-restdocs-mockmvc")
    testImplementation("com.epages:restdocs-api-spec-mockmvc:$restdocsApiSpecVersion") {
        // 폐기된 `spring-boot-starter-web` 을 버전 없이 물고 온다. Boot 가 그 스타터를 지우는
        // 릴리스에서 테스트 해석이 깨지므로 미리 뗀다. 내용물이 `-webmvc` 의 부분집합이라 뺀다고
        // 빠지는 jar 는 없다
        exclude(group = "org.springframework.boot", module = "spring-boot-starter-web")
    }
    testImplementation("tools.jackson.dataformat:jackson-dataformat-yaml")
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

allOpen {
    annotation("jakarta.persistence.Entity")
    annotation("jakarta.persistence.MappedSuperclass")
    annotation("jakarta.persistence.Embeddable")
}

spotless {
    kotlin {
        target("src/**/*.kt")
        ktlint(ktlintVersion)
    }

    kotlinGradle {
        target("*.gradle.kts")
        ktlint(ktlintVersion)
    }
}

tasks.named<Test>("test") {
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
            }
        }
    }
}

openapi3 {
    setServer("/")
    title = "Heymoa API"
    description = "Heymoa 서버 REST API"
    version = "1.0.0"
    format = "yaml"
    outputDirectory = "build/api-spec"
    outputFileNamePrefix = "openapi3"
    snippetsDirectory = "build/generated-snippets"
}

val normalizeOpenApi3 by tasks.registering(JavaExec::class) {
    group = "documentation"
    description = "Normalize generated OpenAPI 3 YAML into the final contract"
    dependsOn(tasks.named("testClasses"))
    classpath = sourceSets["test"].runtimeClasspath
    mainClass = "com.heymoa.support.docs.OpenApi3Normalizer"
    args(
        layout.buildDirectory.file("api-spec/openapi3.yaml").get().asFile.absolutePath,
        layout.buildDirectory.dir("generated-snippets").get().asFile.absolutePath,
        layout.buildDirectory.file("api-spec/openapi3.yml").get().asFile.absolutePath,
    )
}

tasks.matching { it.name == "openapi3" }.configureEach {
    finalizedBy(normalizeOpenApi3)
}
