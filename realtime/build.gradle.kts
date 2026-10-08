// realtime 은 공용 계층만 의존한다. api 와 realtime 은 서로를 의존하지 않는다 — 어느 쪽이든 import 하면 컴파일이 실패해야 한다.
plugins {
    id("heymoa.kotlin-conventions")
    // 여러 모듈의 테스트가 함께 쓰는 지원 코드(APP-955). 조립 모듈 테스트가 testFixtures 를 testImplementation 으로 본다
    `java-test-fixtures`
}

dependencies {
    implementation(project(":core"))
    implementation(libs.hypersistence.tsid) // TSID(TranscriptionStreamHandler·TsidValidator)
    // 옮겨 온 노트 토픽 코드가 쓴다(APP-995). 전부 루트가 이미 같은 버전으로 선언하는 것이라 새 의존성이 아니다
    implementation("org.springframework.boot:spring-boot-starter-websocket")
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    implementation("tools.jackson.core:jackson-databind")
    implementation("io.micrometer:micrometer-core")
    implementation("com.fasterxml.jackson.core:jackson-annotations")
    // ECS 메타데이터 클라이언트가 쓴다(APP-1001). 루트가 이미 같은 버전(BOM)으로 선언하는 것이라 새 의존성이 아니다
    implementation(platform(libs.aws.sdk.bom))
    implementation("software.amazon.awssdk:ecs")
    implementation("software.amazon.awssdk:elasticloadbalancingv2")
}

// 전사 STOMP 시험 클라이언트(`support/stomp`)와 Soniox realtime 목(`support/soniox`).
dependencies {
    testFixturesImplementation("org.springframework.boot:spring-boot-starter-test")
    testFixturesImplementation("org.springframework.boot:spring-boot-starter-websocket")
    testFixturesImplementation("tools.jackson.core:jackson-databind")
    // MockSonioxRealtimeServer(jacksonObjectMapper)
    testFixturesImplementation("tools.jackson.module:jackson-module-kotlin")
    testFixturesImplementation(libs.mockwebserver)
}

// realtime 단위·STOMP·계약 시험(APP-968). 서버 전체 컨텍스트를 쓰는 시험은 조립 모듈에 남는다 — 포트 구현이 persistence·infra 에 있어 realtime 만으로는 기동하지 않는다.
// 전부 루트가 이미 같은 버전으로 선언하는 것이라 새 의존성이 아니다
dependencies {
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation(libs.kotest.runner.junit5)
    testImplementation(libs.kotest.assertions.core)
    testImplementation(libs.mockk)
    testImplementation(libs.mockwebserver)
    testImplementation("tools.jackson.module:jackson-module-kotlin")
    // AsyncApiContract(asyncapi.yml 읽기)
    testImplementation("tools.jackson.dataformat:jackson-dataformat-yaml")
    // AudioStoreWarmupTest(S3Exception)
    testImplementation("software.amazon.awssdk:s3")
    testImplementation(testFixtures(project(":core")))
}

// WebSocket 계약 시험(`AsyncApi*`·`*WebSocketDocsTest`)이 루트 asyncapi.yml 을 직접 읽는다(APP-968). 입력으로 선언하지 않으면
// 계약만 고쳤을 때 :realtime:test 가 UP-TO-DATE 로 건너뛰어, 정작 필요한 순간에 안 돈다. 이 시험은 realtime 에만 있다
tasks.test {
    inputs.file(rootProject.file("asyncapi.yml")).withPropertyName("asyncApiContract")
}
