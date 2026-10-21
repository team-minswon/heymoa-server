// 영속 구현(Repository·Dao·투영 DTO·Flyway). 공용 계층만 의존하고, 이 모듈을 의존하는 것은 조립 모듈뿐이다.
// 엔티티를 가지므로 영속 규약을 붙인다 — Q 타입은 이 모듈의 KSP 가 만든다.
plugins {
    id("heymoa.kotlin-conventions")
    // 여러 모듈의 테스트가 함께 쓰는 지원 코드(APP-955). 조립 모듈 테스트가 testFixtures 를 testImplementation 으로 본다
    `java-test-fixtures`
    id("heymoa.persistence-conventions")
}

dependencies {
    implementation(project(":core"))
    // 엔티티·Repository·Q 타입이 쓴다. 공용 계층이 들고 있던 것을 영속 모듈이 직접 선언한다(I46). 새 라이브러리 없음
    api("org.springframework.boot:spring-boot-starter-data-jpa")
    api(libs.hypersistence.utils)
    // UserConsentRepositoryImpl: 네이티브 INSERT 라 @Tsid 생성기를 안 거쳐 TSID 를 직접 만든다
    implementation(libs.hypersistence.tsid)
    // ToolApprovalRepositoryImpl: 승인 카드를 네이티브 INSERT 의 jsonb 인자로 직렬화한다. 조립 모듈이 이미 같은 버전을 쓴다
    implementation("tools.jackson.core:jackson-databind")
}

// testFixtures: 엔티티 저장 fixture(`Fixtures`)와 컨테이너 초기화·데이터 정리(`support/postgres`·`support/valkey`).
// 모듈 클래스 중 core 와 이 모듈만 import 한다.
dependencies {
    testFixturesImplementation(project(":core"))
    testFixturesImplementation("org.springframework.boot:spring-boot-starter-test")
    // ValkeyDataCleanupExtension(StringRedisTemplate)
    testFixturesImplementation("org.springframework.boot:spring-boot-starter-data-redis")
    testFixturesImplementation("org.testcontainers:testcontainers-postgresql")
}
