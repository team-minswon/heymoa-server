// 공통 설정은 `build-logic` 의 규약 플러그인에 있다. 이 모듈은 조립 모듈(루트)이라 엔티티가 없어 영속 규약은 붙이지 않는다(엔티티·Q 타입은 `persistence` 에 있다).
//   heymoa.kotlin-conventions       모든 Kotlin 모듈: 컴파일러 옵션 · toolchain · 포맷 · 테스트 환경 · 커버리지 · kotlin-spring · Boot BOM
//   heymoa.boot-jar-conventions     실행 jar (조립 모듈만)
plugins {
    id("heymoa.kotlin-conventions")
    id("heymoa.boot-jar-conventions")
}

group = "com.heymoa"
version = "0.0.1-SNAPSHOT"
description = "heymoa"

dependencies {
    // ── 모듈(APP-1000). 하위 모듈을 의존하는 것은 이 조립 모듈뿐이다 ────────────────────
    implementation(project(":core"))
    implementation(project(":persistence"))
    implementation(project(":infra"))
    // 조립 main 은 api 를 import 하지 않는다(APP-1003) — 컴파일에는 보이지 않고 test 소스만 본다
    runtimeOnly(project(":api"))
    testImplementation(project(":api"))
    // 컴파일에는 보이지 않는다 — 조립 main 소스가 realtime 을 import 하지 못하게 하는 것이 api↔realtime 컴파일 차단의 1차 기준이다(APP-1001).
    // 조립 test 소스가 쓰는 realtime 클래스(STOMP 시험 등)는 아래 `testImplementation` 으로만 본다
    runtimeOnly(project(":realtime"))
    testImplementation(project(":realtime"))
    // 커버리지 집계에 하위 모듈의 클래스를 넣는다 — 안 넣으면 소스가 모듈로 가는 순간 리포트(`build/reports/kover/report.xml`)에서 조용히 빠진다(APP-973)
    kover(project(":core"))
    kover(project(":persistence"))
    kover(project(":infra"))
    kover(project(":api"))
    kover(project(":realtime"))

    // ── 웹·HTTP ──────────────────────────────────────────────────────────────────
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    // Boot 4 모듈 분할: RestClient·RestClientCustomizer 가 web 스타터에서 빠졌다
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-websocket")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("tools.jackson.module:jackson-module-kotlin")
    // 메일 본문 템플릿 엔진. 템플릿은 `api/src/main/resources/templates/email/`
    implementation("org.springframework.boot:spring-boot-starter-thymeleaf")

    // ── 외부 에이전트 연결 (MCP, PRO-54) ───────────────────────────────────────────
    implementation(libs.mcp)

    // ── 나가는 호출의 회복력 ──────────────────────────────────────────────────────
    // 차단기는 `@CircuitBreaker` 애노테이션으로 겁니다. 그 애스펙트와 설정 바인딩, Micrometer
    // 등록이 전부 이 스타터에 들어 있습니다.
    implementation(libs.resilience4j.spring.boot4)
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
    implementation(libs.hypersistence.utils)
    // Querydsl(`querydsl-jpa`)은 `persistence` 가 `api` 로 노출한다
    runtimeOnly("org.postgresql:postgresql")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.springframework.boot:spring-boot-starter-data-redis")

    // ── AWS (S3 · SES · SQS · ECS · ELB) ───────────────────────────────────────────────
    implementation(platform(libs.aws.sdk.bom))
    implementation("software.amazon.awssdk:s3")
    implementation("software.amazon.awssdk:sesv2")
    // 태스크가 내려가는지를 제어면에 묻는다 — 메타데이터는 SIGTERM 무렵에야 안다
    implementation("software.amazon.awssdk:ecs")
    // 그리고 ALB 가 나를 뺐는지를 묻는다 — 빼기 전에 옮기면 새 소켓이 옛 태스크로 온다(APP-738)
    implementation("software.amazon.awssdk:elasticloadbalancingv2")
    implementation(platform(libs.spring.cloud.aws.bom))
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
    testImplementation(libs.kotest.runner.junit5)
    testImplementation(libs.kotest.assertions.core)
    testImplementation(libs.mockk)
    testImplementation(libs.springmockk)

    // ── 테스트: 모듈이 나눠 갖는 지원 코드(APP-955). 서버 전체 컨텍스트 기반 클래스·`@Import`·확장 목록은 이 조립 모듈 테스트에 그대로 있다 ──
    testImplementation(testFixtures(project(":core")))
    testImplementation(testFixtures(project(":api")))
    testImplementation(testFixtures(project(":persistence")))
    testImplementation(testFixtures(project(":realtime")))

    // ── 테스트: 바깥 흉내 (DB 컨테이너 · 외부 HTTP 목 · REST 호출) ───────────────
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation(libs.mockwebserver)
    testImplementation(libs.rest.assured)
    // 수신거부 경로의 스팬에서 토큰 쿼리를 지우는지 본다(UnsubscribeTokenTraceFilterTest, APP-1311). 버전은 Boot BOM
    testImplementation("io.opentelemetry:opentelemetry-sdk-testing")
}

// ── REST 계약 (`./gradlew clean openapi3`) ───────────────────────────────────────
// 스니펫(문서화 테스트)·생성·정규화는 api 모듈이 한다(APP-965). 여기서는 그 산출물을 기존 위치 `build/api-spec/openapi3.yml`
// (AGENTS.md 가 가리키는 경로)로 복사한다. `clean` 이 루트와 api 의 `build/` 를 함께 지워 삭제된 경로가 되살아나지 않는다.
tasks.register<Copy>("openapi3") {
    group = "documentation"
    description = "Copy the REST contract generated by :api to build/api-spec/openapi3.yml"
    dependsOn(":api:openapi3", ":api:normalizeOpenApi3")
    from(project(":api").layout.buildDirectory.file("api-spec/openapi3.yml"))
    into(layout.buildDirectory.dir("api-spec"))
}
