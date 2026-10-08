// 공용 계층. 모든 모듈이 의존하는 유일한 모듈이고 다른 모듈을 의존하지 않는다. JPA·Querydsl·Hibernate 를 모른다(I46, APP-950).
plugins {
    id("heymoa.kotlin-conventions")
    // 여러 모듈의 테스트가 함께 쓰는 지원 코드(APP-955). 조립 모듈 테스트가 testFixtures 를 testImplementation 으로 본다
    `java-test-fixtures`
}

dependencies {
    // 외부 식별자 TSID(영속 유틸이 아니라 TSID 라이브러리). 시그니처에는 안 나온다
    implementation(libs.hypersistence.tsid)
    // @Transactional·TransactionTemplate·DataIntegrityViolationException. 예전엔 data-jpa 가 끌어왔다. 같은 버전(Boot BOM)이라 새 의존성이 아니다
    api("org.springframework:spring-tx")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    // 옮겨 온 코드가 쓴다(APP-973). 루트가 이미 같은 버전으로 끌어오는 것이라 새 의존성이 아니다
    implementation("io.micrometer:micrometer-core")
    implementation("com.fasterxml.jackson.core:jackson-annotations")
    // 옮겨 온 유스케이스·공용 타입이 쓴다(APP-951). 조립 모듈이 이미 같은 버전으로 선언하던 것이라 새 의존성이 아니다
    implementation("tools.jackson.core:jackson-databind") // HeymoaAiJson·AiResultReading
    implementation("org.springframework.boot:spring-boot-starter-validation") // AiResultReading(Validator)
    // GetAuthSessionService(JwtDecoder)
    implementation("org.springframework.security:spring-security-oauth2-jose")
    // StartToolConnectionService·DesktopConnectionClaim(UriComponentsBuilder)
    implementation("org.springframework:spring-web")
    // 옮겨 온 유스케이스가 쓴다(APP-958). 조립 모듈이 이미 같은 버전으로 선언하던 것이라 새 의존성이 아니다
    implementation("tools.jackson.module:jackson-module-kotlin") // AppendRelationEventsService(readValue)
    // AssemblyFailure·RecoverStaleDiarizationJobsService(CallNotPermittedException)
    implementation(libs.resilience4j.spring.boot4)
    // 옮겨 온 아웃바운드 HTTP 로깅 구성이 쓴다(APP-990). RestClientCustomizer 가 이 모듈(Boot 4 분할)에 있다
    implementation("org.springframework.boot:spring-boot-restclient")

    // 지원 코드(MeterCapture)가 쓴다(APP-960). 조립 모듈이 이미 같은 버전으로 선언하던 것이라 새 의존성이 아니다
    testFixturesImplementation("io.micrometer:micrometer-core")
}

// 순수 단위 테스트(Spring 컨텍스트 없음, APP-960). 조립 모듈이 이미 같은 버전으로 선언하던 것이라 새 의존성이 아니다
dependencies {
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation(libs.kotest.runner.junit5)
    testImplementation(libs.kotest.assertions.core)
    testImplementation(libs.mockk)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

// 모듈이 나눠 쓰는 시험 지원 코드(`RepoLayout`·`MeterCapture`·`LogCapture`)가 쓴다(APP-968). 새 라이브러리 없음
dependencies {
    testFixturesApi("io.micrometer:micrometer-core")
    testFixturesApi("org.springframework.boot:spring-boot-starter-logging")
}

// testFixtures: 문서 응답 상수(`DocsFixtures`), 테스트 프로필 설정(`application-test.yml`), 분석 응답 빌더(`MeetingAnalysisResponses`).
dependencies {
    testFixturesImplementation("tools.jackson.core:jackson-databind") // MeetingAnalysisResponses(ObjectMapper)
    testFixturesImplementation(libs.hypersistence.tsid) // TestTsid
}
