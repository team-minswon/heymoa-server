// 둘 이상의 모듈이 쓰는 외부 어댑터(오디오 저장소 S3). 공용 계층만 의존하고, 이 모듈을 의존하는 것은 조립 모듈뿐이다.
// 한 모듈만 쓰는 어댑터(ai·SQS·SES·pyannote …)는 그 모듈에 있다(`harness/rules/architecture.md` 의 「모듈 의존 방향」).
plugins {
    id("heymoa.kotlin-conventions")
}

dependencies {
    implementation(project(":core"))
    // @Component·@PreDestroy. 예전엔 공용 계층의 data-jpa 가 끌어왔다. 루트가 이미 같은 버전으로 선언하는 것이라 새 의존성이 아니다
    implementation("org.springframework.boot:spring-boot-starter")
    // S3AudioObjectStore 가 쓴다(APP-990). 루트가 이미 같은 버전으로 선언하는 것이라 새 의존성이 아니다
    implementation(platform(libs.aws.sdk.bom))
    implementation("software.amazon.awssdk:s3")
    // PostHogProductEventSender 가 주입받은 RestClient 로 보낸다(APP-1071). Boot BOM 이 관리하는 같은 버전이라 새 의존성이 아니다
    implementation("org.springframework:spring-web")
    // ValkeyUserEventHintPublisher 가 힌트를 Valkey 로 보낸다(APP-1331). 루트·realtime 이 이미 같은 버전으로 선언하는 것이라 새 의존성이 아니다
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    implementation("tools.jackson.core:jackson-databind")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation(libs.mockk)
    testImplementation(testFixtures(project(":core")))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}
