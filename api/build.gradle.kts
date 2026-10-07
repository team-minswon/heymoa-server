// api 은 공용 계층만 의존한다. api 와 realtime 은 서로를 의존하지 않는다 — 어느 쪽이든 import 하면 컴파일이 실패해야 한다.
// 영속·외부 어댑터 모듈(`persistence`·`infra`)도 의존하지 않는다 — 구현은 조립 모듈이 모은다.
plugins {
    id("heymoa.kotlin-conventions")
}

dependencies {
    implementation(project(":core"))
    // 옮겨 온 api 소속 어댑터(APP-990)가 쓴다. 전부 루트가 이미 같은 버전으로 선언하는 것이라 새 의존성이 아니다
    implementation("org.springframework.boot:spring-boot-starter-restclient") // ai 클라이언트·연동 토큰 클라이언트(RestClient)
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-thymeleaf") // 초대 메일 본문 템플릿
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
}
