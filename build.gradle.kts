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

    // 조립 main 은 Boot 진입점과 공용 설정만 씁니다. 웹·보안·외부 클라이언트는 사용하는 모듈이 선언합니다.
    implementation("org.springframework.boot:spring-boot-starter")
    // 마이그레이션 실행·DB 드라이버·운영 관측은 조립 모듈이 얹습니다.
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")
    implementation("org.springframework.boot:spring-boot-starter-actuator")

    // 조립 테스트가 직접 쓰는 라이브러리입니다. api·realtime 의 runtime 의존에 기대지 않습니다.
    testImplementation("org.springframework.boot:spring-boot-starter-websocket") // SimpMessagingTemplate·메시지 채널
    testImplementation("org.springframework.boot:spring-boot-starter-restclient") // RestClientAutoConfiguration
    testImplementation("org.springframework.boot:spring-boot-starter-validation") // Validator·HibernateValidator
    testImplementation("org.springframework.boot:spring-boot-starter-data-jpa") // EntityManager·Hibernate·JdbcTemplate
    testImplementation("org.springframework.boot:spring-boot-starter-data-redis") // Redis 템플릿·Lettuce
    testImplementation("org.springframework.boot:spring-boot-starter-security-oauth2-client")
    testImplementation("org.springframework.boot:spring-boot-starter-security-oauth2-resource-server")
    testImplementation("org.springframework.boot:spring-boot-starter-security-oauth2-authorization-server")
    testImplementation("tools.jackson.core:jackson-databind")
    testImplementation("tools.jackson.module:jackson-module-kotlin")
    testImplementation("io.micrometer:micrometer-core")
    testImplementation(libs.hypersistence.tsid)
    testImplementation(libs.querydsl.jpa) // NoteQueryDaoAssemblyTest(JPAQueryFactory)
    testImplementation(libs.resilience4j.spring.boot4) // CircuitBreakerAutoConfiguration·Registry
    testImplementation(platform(libs.aws.sdk.bom))
    testImplementation("software.amazon.awssdk:s3")
    testImplementation(platform(libs.spring.cloud.aws.bom))
    testImplementation("io.awspring.cloud:spring-cloud-aws-starter-sqs") // SQS 클라이언트·리스너 컨테이너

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
