# String TSID Schema Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 모든 엔티티와 사용자 식별 흐름을 13자리 String TSID로 통일하고 Flyway 초기 스키마를 생성한다.

**Architecture:** Hypersistence Utils의 Hibernate 6용 `@Tsid` 생성기를 엔티티 ID에 적용한다. TSID 문자열은 domain, application, JWT subject, presentation 전체에서 변환 없이 사용하고 PostgreSQL에는 `VARCHAR(13)` PK/FK로 저장한다.

**Tech Stack:** Kotlin 2.3.21, Spring Boot 3.5.16, Hibernate ORM 6.6.53.Final, Hypersistence Utils 3.15.4, PostgreSQL, Flyway, Kotest, JUnit 5

## Global Constraints

- `io.hypersistence:hypersistence-utils-hibernate-63:3.15.4`를 사용한다.
- 세 엔티티 ID와 사용자 FK는 `String`/`VARCHAR(13)`으로 통일한다.
- 모든 테스트 이름은 한글로 작성한다.
- 엔티티에 없는 cascade, 보조 인덱스, 계정 복합 unique는 추가하지 않는다.

---

### Task 1: TSID 영속성 계약 테스트

**Files:**
- Create: `src/test/kotlin/com/heymoa/common/infra/persistence/TsidEntityIntegrationTest.kt`
- Modify: `build.gradle.kts`

**Interfaces:**
- Consumes: `AbstractIntegrationTest`, `UserJpaRepository`, `AccountJpaRepository`, `SessionJpaRepository`
- Produces: 저장 시 13자리 String ID가 생성되고 FK가 같은 문자열을 유지한다는 회귀 테스트

- [ ] **Step 1: 실패하는 통합 테스트 작성** — `User`, `Account`, `Session`을 저장한 뒤 각 ID 길이가 13이고 자식의 `userId`가 사용자 ID와 같음을 검증한다.
- [ ] **Step 2: RED 확인** — `rtk ./gradlew test --tests '*TsidEntityIntegrationTest'`; 현재 숫자 ID 때문에 컴파일 또는 assertion이 실패해야 한다.
- [ ] **Step 3: 최소 의존성 추가** — `build.gradle.kts`에 Hypersistence Utils 3.15.4를 추가한다.

### Task 2: 전체 사용자 식별자 타입 변경

**Files:**
- Modify: `src/main/kotlin/com/heymoa/auth/domain/Account.kt`
- Modify: `src/main/kotlin/com/heymoa/auth/domain/Session.kt`
- Modify: `src/main/kotlin/com/heymoa/user/domain/User.kt`
- Modify: `src/main/kotlin/com/heymoa/**/*.kt`의 사용자 ID 계약과 저장소 타입
- Modify: `src/test/kotlin/com/heymoa/user/presentation/api/UserV1ControllerTest.kt`

**Interfaces:**
- Consumes: `@Tsid` String ID 생성기
- Produces: `String` 사용자 ID를 사용하는 저장소, JWT, principal, projection, API 응답

- [ ] **Step 1: 엔티티 최소 변경** — 각 `Long` ID와 `IDENTITY`를 `@Id @Tsid @Column(length = 13)` nullable String ID로 바꾸고 자식 `userId`를 String으로 바꾼다.
- [ ] **Step 2: 컴파일 오류를 따라 계약 변경** — repository generic, service/DAO 인자, projection, principal, token provider와 응답을 String으로 바꾼다. JWT subject는 그대로 문자열을 기록하고 검증 시 blank 여부만 확인한다.
- [ ] **Step 3: 기존 단위 테스트 기대값 변경** — 숫자 사용자 ID를 고정 13자리 TSID 문자열로 교체한다.
- [ ] **Step 4: GREEN 확인** — `rtk ./gradlew test --tests '*TsidEntityIntegrationTest' --tests '*UserV1ControllerTest'`가 통과해야 한다.

### Task 3: Flyway 초기 스키마

**Files:**
- Modify: `src/main/resources/db/migration/V1__init.sql`

**Interfaces:**
- Consumes: 엔티티의 `VARCHAR(13)` ID, nullable, unique 매핑
- Produces: `users`, `accounts`, `sessions` PostgreSQL 스키마와 두 사용자 FK

- [ ] **Step 1: DDL 작성** — users → accounts → sessions 순서로 생성하고 audit timestamp, unique email/token, 사용자 FK를 정의한다.
- [ ] **Step 2: 스키마 검증** — PostgreSQL 통합 테스트에서 Flyway 적용 및 Hibernate validate 성공을 확인한다.

### Task 4: 전체 회귀 검증

**Files:**
- Verify: 모든 변경 파일

**Interfaces:**
- Consumes: 완료된 String TSID 구현과 초기 스키마
- Produces: 컴파일, 포맷, 테스트 검증 결과

- [ ] **Step 1: 포맷 검사** — `rtk ./gradlew spotlessCheck`가 성공해야 한다.
- [ ] **Step 2: 전체 테스트** — `rtk ./gradlew test`가 실패 없이 성공해야 한다.
- [ ] **Step 3: 빌드 검사** — `rtk ./gradlew build`가 성공해야 한다.
- [ ] **Step 4: diff 검사** — `rtk git diff --check`와 변경 범위 검토를 수행한다.
