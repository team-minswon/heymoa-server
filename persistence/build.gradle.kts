// 영속 구현(Repository·Dao·투영 DTO·Flyway). 공용 계층만 의존하고, 이 모듈을 의존하는 것은 조립 모듈뿐이다.
// 엔티티를 가지므로 영속 규약을 붙인다 — 투영 DTO 의 Q 타입은 이 모듈의 KSP 가 만든다(`docs/issues/APP-1000-*/plan.md`).
plugins {
    id("heymoa.kotlin-conventions")
    id("heymoa.persistence-conventions")
}

dependencies {
    implementation(project(":core"))
}
