# 공용 계층의 JPA 임시 허용 제거와 경계 허용 목록 비우기 — 구현 기록

- 이슈: APP-950 (PRO-57-I46). 기준: `eadd1e18`(APP-991 병합 뒤 프로젝트 브랜치)

## 변경

| 무엇 | 어떻게 |
|---|---|
| `core` 의 `AuditableEntity` | 삭제. `entity-declarations.txt` 마지막 줄, `common-ownership.txt` 의 줄도 삭제(2줄) |
| `core/build.gradle.kts` | `heymoa.persistence-conventions`(KSP·Querydsl·kotlin-jpa·allopen)·`api(starter-data-jpa)`·`api(hypersistence-utils)` 제거 |
| TSID | `libs.hypersistence.tsid`(2.1.4, 예전에 utils 가 끌어오던 같은 버전)를 카탈로그에 더해 `core`·`api`·`realtime`(과 core testFixtures)이 직접 선언 |
| `persistence/build.gradle.kts` | 공용 계층이 `api` 로 내주던 `starter-data-jpa`·`hypersistence-utils` 를 직접 선언(Q 타입 KSP 는 이미 이 모듈 몫) |
| 전이 의존 보충 | `core`: `api(spring-tx)`(`@Transactional`·`TransactionTemplate`), `infra`: `starter-boot`(`@Component`·`@PreDestroy`), `api`: `spring-jdbc`(`AgentOAuthStorageConfig`). 전부 Boot BOM 의 같은 버전 |
| `DbConstraint.violates` | `core` 의 마지막 Hibernate import. 원인 사슬에서 `getConstraintName()` 을 가진 예외의 값을 읽는다(실제로는 Hibernate `ConstraintViolationException`) |
| core 단위 시험 3건 | Hibernate 예외 생성을 시험 지원 `NamedConstraintViolation` 으로 바꿈(단언 불변). 진짜 예외 경로는 조립 모듈 `*IT` 가 봄 |
| `ModuleBoundaryRuleTest` | `core-infra-imports.txt` 삭제(주석뿐이었다) — 허용 목록 없는 정식 규칙 |
| `CoreEntityOpenTest` | "AuditableEntity 가 있다" → "core 에 엔티티·MappedSuperclass 가 없다"(개명 1) |
| KDoc | core 의 `@QueryProjection` 언급 6곳을 풀어 씀(완료 기준의 rg) |
| 규칙 | `architecture.md` 의 core 임시 허용 문장 5곳을 현재형으로 고침 |

## 증거

- `rg 'jakarta.persistence|org.hibernate|io.hypersistence.utils|com.querydsl|@QueryProjection|AuditableEntity' core/src api/src realtime/src infra/src` 결과 0
- `clean spotlessCheck build` 통과, 테스트 3072건 실패 0
- 테스트 목록: 기준 3024건 대비 감소 0(개명만): 앞선 이슈의 3건 + 이 이슈의 2건(위 `CoreEntityOpenTest`, `ModuleBoundaryRuleTest` 의 규칙 이름)
- 계약 해시 `openapi3.yml`·`asyncapi.yml` 기준과 동일, 리스너 목록 동일

## 판단·남은 위험

- `getConstraintName()` 리플렉션은 Hibernate 가 메서드 이름을 바꾸면 위반을 못 알아본다(409 대신 500). 동시성 `*IT` 가 잡는다.
- 충돌 가능 파일: `harness/rules/architecture.md`, `gradle/libs.versions.toml`, `src/test/resources/boundary/*.txt`.
