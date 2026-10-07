// 영속 구현(Repository·Dao·투영 DTO·Flyway). 공용 계층만 의존하고, 이 모듈을 의존하는 것은 조립 모듈뿐이다.
// 엔티티를 가지므로 영속 규약을 붙인다 — 투영 DTO 의 Q 타입은 이 모듈의 KSP 가 만든다(`docs/issues/APP-1000-*/plan.md`).
plugins {
    id("heymoa.kotlin-conventions")
    // 여러 모듈의 테스트가 함께 쓰는 지원 코드(APP-955). 조립 모듈 테스트가 testFixtures 를 testImplementation 으로 본다
    `java-test-fixtures`
    id("heymoa.persistence-conventions")
}

dependencies {
    implementation(project(":core"))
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
