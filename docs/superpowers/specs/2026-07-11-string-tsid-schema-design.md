# String TSID 초기 스키마 설계

## 목표

현재 `User`, `Account`, `Session` 엔티티의 숫자 ID를 외부 API에서도 그대로 사용할 수 있는 13자리 TSID 문자열로 통일하고, 이를 반영한 Flyway 초기 스키마를 작성한다.

## 식별자 설계

- 세 엔티티의 기본 키 타입을 `Long`에서 nullable `String`으로 변경한다.
- Hypersistence Utils의 `@Tsid`가 영속화 전에 ID를 생성하도록 한다.
- 기존 `GenerationType.IDENTITY`는 제거한다.
- ID 컬럼은 PostgreSQL `VARCHAR(13)`을 사용한다.
- `Account.userId`와 `Session.userId`도 `String`으로 변경하고 `users.id`를 참조한다.
- API, application, persistence 계층은 별도 인코딩 없이 같은 TSID 문자열을 사용한다.

## 의존성과 매핑

현재 Hibernate ORM은 `6.6.53.Final`이므로 `io.hypersistence:hypersistence-utils-hibernate-63:3.15.4`를 사용한다. 각 ID에는 `@Id`, `@Tsid`, `@Column(length = 13, nullable = false, updatable = false)`를 선언한다.

## 초기 스키마

`V1__init.sql`은 `users`, `accounts`, `sessions` 순서로 테이블을 생성한다. 엔티티의 nullable 및 unique 정의를 그대로 반영하고, 다음 외래 키를 추가한다.

- `accounts.user_id` → `users.id`
- `sessions.user_id` → `users.id`

엔티티에 선언되지 않은 cascade 삭제, 보조 인덱스, 계정 복합 unique 제약은 이번 범위에 포함하지 않는다.

`Instant`는 PostgreSQL `TIMESTAMP(6) WITH TIME ZONE`, 일반 문자열은 Hibernate 기본 길이에 맞춘 `VARCHAR(255)`로 정의한다.

## 검증

- 컴파일로 Kotlin 타입 변경의 영향을 확인한다.
- 테스트를 실행해 기존 인증 및 사용자 흐름의 회귀를 확인한다.
- PostgreSQL 기반 애플리케이션 컨텍스트에서 Flyway 마이그레이션과 Hibernate `ddl-auto=validate`가 성공하는지 확인한다.
