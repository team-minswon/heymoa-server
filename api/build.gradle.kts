// api 은 공용 계층만 의존한다. api 와 realtime 은 서로를 의존하지 않는다 — 어느 쪽이든 import 하면 컴파일이 실패해야 한다.
// 영속·외부 어댑터 모듈(`persistence`·`infra`)도 의존하지 않는다 — 구현은 조립 모듈이 모은다.
plugins {
    id("heymoa.kotlin-conventions")
    // 조립 모듈 테스트가 쓰는 api 소속 지원 코드(`LargeJsonController`)를 둔다(APP-965)
    `java-test-fixtures`
    // REST 계약 생성: 이 모듈의 문서화 테스트가 스니펫을 만들고 `openapi3` 가 `build/api-spec/openapi3.yml` 로 모은다(APP-965). 루트가 그 산출물을 루트 `build/` 로 복사한다
    id("heymoa.contract-conventions")
}

dependencies {
    implementation(project(":core"))
    // AgentOAuthStorageConfig(JdbcTemplate). 예전엔 공용 계층의 data-jpa 가 끌어왔다
    implementation("org.springframework:spring-jdbc")
    implementation(libs.hypersistence.tsid) // TSID(TranscriptionStreamHandler·TsidValidator)
    // 옮겨 온 api 소속 어댑터(APP-990)가 쓴다. 전부 루트가 이미 같은 버전으로 선언하는 것이라 새 의존성이 아니다
    implementation("org.springframework.boot:spring-boot-starter-restclient") // ai 클라이언트·연동 토큰 클라이언트(RestClient)
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-thymeleaf") // 초대 메일 본문 템플릿
    implementation("org.springframework.boot:spring-boot-starter-aspectj") // 에이전트 내부 경로 가드 @Aspect
    implementation("org.springframework.boot:spring-boot-starter-data-redis") // 에이전트 채팅 스트림, 데스크톱 로그인 허용 제어
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-authorization-server")
    // 보안 체인·OAuth2 로그인·쿠키 토큰 해석(APP-982). 루트가 이미 같은 버전으로 선언하는 것이라 새 의존성이 아니다
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-client")
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-resource-server")
    implementation("org.springframework.boot:spring-boot-starter-webmvc") // 컨트롤러·예외 핸들러·필터
    implementation("tools.jackson.core:jackson-databind")
    implementation("tools.jackson.module:jackson-module-kotlin")
    implementation(libs.mcp) // 외부 에이전트 MCP 서버(APP-987). 루트가 같은 버전으로 선언하는 것이라 새 의존성이 아니다
    implementation(libs.resilience4j.spring.boot4)
    implementation(platform(libs.aws.sdk.bom))
    implementation("software.amazon.awssdk:s3")
    implementation("software.amazon.awssdk:sesv2")
    implementation(platform(libs.spring.cloud.aws.bom))
    implementation("io.awspring.cloud:spring-cloud-aws-starter-sqs")
    // 수신거부 경로의 서버 스팬에서 토큰 쿼리를 지운다(APP-1311). 버전은 Boot BOM, 실행 중 구현은 OTel 자바 에이전트가 잇는다
    implementation("io.opentelemetry:opentelemetry-api")
}

// ── 테스트: 문서화·MVC 슬라이스 (APP-965). 서버 전체 컨텍스트가 아니라 `@WebMvcTest` 한 벌이라 DB·컨테이너가 필요 없다 ──
dependencies {
    // Boot 4 모듈 분할: @WebMvcTest 가 spring-boot-test-autoconfigure 에서 빠졌다. `spring-boot-starter-test` 는 이것이 물고 온다
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    // `@WithSecurityContext` 계열과 `@WebMvcTest` 슬라이스의 `SecurityFilterChain` 에 필요하다
    testImplementation("org.springframework.boot:spring-boot-starter-security-test")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    // `SecurityConfig` 의 actuator 체인(`EndpointRequest`)이 기동 때 읽는다. 서버에서는 조립 모듈이 actuator 스타터를 얹는다
    testRuntimeOnly("org.springframework.boot:spring-boot-starter-actuator")
    // 이 모듈 소스를 대상으로 하는 단위 테스트(Kotest·MockK)와 외부 HTTP 목
    testImplementation(libs.kotest.runner.junit5)
    testImplementation(libs.kotest.assertions.core)
    testImplementation(libs.mockk)
    testImplementation(libs.springmockk)
    testImplementation(libs.mockwebserver)
    // 수신거부 경로의 스팬에서 토큰 쿼리를 지우는지 본다(UnsubscribeTokenTraceFilterTest, APP-1311). 버전은 Boot BOM
    testImplementation("io.opentelemetry:opentelemetry-sdk-testing")
    testImplementation(testFixtures(project(":core")))
    testImplementation("org.springframework.restdocs:spring-restdocs-mockmvc")
    testImplementation(libs.restdocs.api.spec.mockmvc) {
        // 폐기된 `spring-boot-starter-web` 을 버전 없이 물고 온다. 내용물이 `-webmvc` 의 부분집합이라 뺀다고 빠지는 jar 는 없다
        exclude(group = "org.springframework.boot", module = "spring-boot-starter-web")
    }
    testImplementation("tools.jackson.dataformat:jackson-dataformat-yaml")
}

// 슬라이스는 조립 모듈의 `application.yml`·`ValidationMessages.properties` 를 그대로 읽는다 — 값이 두 벌이 되지 않게 복사해 온다.
// 서버가 뜰 때와 같은 기본값(쿠키·토큰 수명 등)과 같은 검증 메시지로 문서 스니펫이 만들어진다
tasks.named<ProcessResources>("processTestResources") {
    from(rootProject.layout.projectDirectory.dir("src/main/resources")) {
        include("application.yml", "ValidationMessages*.properties")
    }
}

// testFixtures: 검사 전용 엔드포인트 `LargeJsonController` — 서버 전체 컨텍스트(조립 모듈 테스트)와 이 모듈의 슬라이스가 함께 스캔한다. `AppResponse` 를 쓰므로 api 소속이다
dependencies {
    testFixturesImplementation("org.springframework.boot:spring-boot-starter-webmvc")
}
