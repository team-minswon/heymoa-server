# Java 25 · Spring Boot 4 마이그레이션 — 구현 순서

- 이슈: [APP-659](https://linear.app/minswon/issue/APP-659)
- spec: docs `origin/main:projects/_미분류/APP-659/spec.md` @ `650ecc2`
- 프로젝트 브랜치: 없음 (미분류)
- APP 브랜치: `chore/app-659/java25-boot4` ← `dev`
- 병합: APP → `dev` 는 squash (PR)
- 검증: `./gradlew spotlessCheck build`

> **이 plan 은 구현 뒤에 쓰였다.** 조사가 이슈보다 먼저 있었고, 그 조사 과정이 곧 구현이었다.
> 여기 적은 순서는 실제 커밋 순서이고, 각 단계의 검증은 실제로 돌린 것이다. 지어낸 순서가 아니다.

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | **어긋나지 않는다.** `clean openapi3` 재생성본을 파싱해 정규화 비교 — `paths`·`info`·`servers`·`tags` 동일, `components.schemas` 는 이름 집합 103개와 각 내용까지 동일. 차이는 스키마 **순서**뿐이고 그건 `dcb2bf66` 이 의도한 고정이다. 미러(`contracts/specs/openapi3-server.yml`)는 docs `650ecc2` 로 **먼저 올렸다** |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | 잰 것이다. 빈 325 · 스케줄 8 은 JMX 덤프 대조, 경로 매칭 20/20 은 실제 요청, 타임아웃은 소켓, 인체공학은 플래그 덤프. **안 잰 것은 spec 「범위 밖」에 그렇게 적었다**(HikariCP 7 거동, Hibernate 7 SQL 성능, 트래픽 있는 상태의 Redis 스팬) |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | 확인했다. `@Type(JsonType::class)` 은 `OutboxEvent.payload` **한 곳**뿐이었고 나머지 7곳은 이미 네이티브 매핑이었다. 토큰 복호 경로는 `GetToolAccessTokenHandler` 하나. 테스트 더블은 okhttp 5.5.0 에서 **변경 0건으로 컴파일**된다(`mockwebserver` 가 옛 API 를 호환 유지) |
| 되돌리기 | 복구 비용은 얼마인가 | **한 방향이다.** class file major 69 라 JDK 21 기동 불가 — 이미지 태그 롤백만 가능하고, 롤백하면 `tool_connections` 를 다시 비우고 다시 재연동해야 한다 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | **`tool_connections` 삭제를 승인받고 실행했다**(4행, 덤프 후 `DELETE 4`). okhttp 를 이번 이슈에 포함하는 것도 확인받았다. CI·Loki 두 질문은 **배포해야 답이 나서 열린 채로 둔다** |

## 건드리는 것

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `build.gradle.kts` | Java 21 · Boot 3.5.16 · Jackson 2 · 옛 스타터 이름 · mockwebserver 4 | Java 25 · Boot 4.1.1 · Jackson 3 · `webmvc`/`security-oauth2-*`/`restclient` · hypersistence `-73` · mockwebserver 5 |
| `.github/workflows/ci.yml` | `java-version: 21` | `25` |
| `deploy/app/Dockerfile` | JDK 21 베이스 | JDK 25 베이스 |
| `common/infra/http/OutboundHttpLoggingConfig.kt` | 구현 자동 선택 | JDK `HttpClient` 고정 |
| `src/main/resources/application.yml` | `spring.http.client`(단수) | `spring.http.clients`(복수) |
| `outbox/domain/OutboxEvent.kt` | `@Type(JsonType::class)` | `@JdbcTypeCode(SqlTypes.JSON)` |
| `analysis/application/AnalysisCandidateLedgerSnapshotFactory.kt` | 알파벳 정렬만 켬 | `SORT_CREATOR_PROPERTIES_FIRST` 를 명시적으로 끔 |
| `integration/infra/TokenEncryptor.kt` | `Encryptors.delux()` | `AesGcmBytesEncryptor` + `Hex` |
| `.../AnalysisCandidateLedgerSnapshotFactoryTest.kt` | (신규) | Jackson 2 판에서 뽑은 고정 해시 |
| 테스트 다수 | Jackson 2 API · deprecated 이름 | Jackson 3 API · 대체 이름 |

## 순서

각 단계가 그 자리에서 검증된다.

### 1. 툴체인과 BOM 올리기

- 바꾸는 것: `build.gradle.kts` 툴체인·Boot 버전, CI `java-version`, Dockerfile 베이스
- 검증: `./gradlew compileKotlin` — 여기서 나오는 컴파일 오류가 2단계의 목록이 된다
- 되돌리기: 이 커밋만 revert 하면 원상복구

### 2. 모듈 분할로 옮겨간 클래스 따라가기

- 바꾸는 것: Boot 4 에서 패키지가 갈린 클래스들의 import
- 검증: `./gradlew compileKotlin compileTestKotlin`
- 되돌리기: 가능

### 3. Jackson 3 으로 옮기기

- 바꾸는 것: `com.fasterxml.jackson` → `tools.jackson`, 매퍼 조립을 빌더로
- 검증: `./gradlew test --tests '*Json*' --tests '*Codec*'`
- 되돌리기: 가능

### 4. outbox payload 를 네이티브 JSON 매핑으로

- 바꾸는 것: `OutboxEvent.payload` 의 `@Type` → `@JdbcTypeCode`
- 검증: `./gradlew test` — 여기서 `entityManagerFactory` 실패가 풀린다. 컬럼 정의가 같아 **마이그레이션 없음**
- 되돌리기: 가능. 스키마를 안 건드린다

### 5. 나가는 HTTP 구현 고정

- 바꾸는 것: `OutboundHttpLoggingConfig`, `application.yml` 의 `spring.http.clients`
- 검증: 소켓을 열어 타임아웃이 실제로 걸리는지 잰다 (`./gradlew test --tests '*OutboundHttp*'` 는 배선만 본다)
- 되돌리기: 가능

### 6. 계약 스키마 순서 고정

- 바꾸는 것: 계약 생성의 스키마 정렬
- 검증: `./gradlew clean openapi3` 두 번 돌려 같은 바이트가 나오는지
- 되돌리기: 가능

### 7. 스타터·hypersistence 모듈 이름

- 바꾸는 것: `build.gradle.kts` 의 스타터 셋과 hypersistence `-73`
- 검증: `./gradlew build`
- 되돌리기: 가능

### 8. Jackson 3 생성자 정렬이 해시를 바꾸는 것 막기

- 바꾸는 것: 매퍼 설정 + 고정 해시 검사 **신규**
- 검증: **검사를 먼저 빨갛게 본다.** 기대값은 Jackson 2 판에서 뽑는다 — 구현을 보고 적으면 거울이 된다
- 되돌리기: 가능

### 9. 토큰 암호기 교체

- 바꾸는 것: `TokenEncryptor` + 호환 불가를 단언하는 검사
- 검증: 검사를 먼저 빨갛게 본 뒤 교체. 왕복·비결정성·옛 암호문 복호 실패를 단언
- 되돌리기: **코드는 가능. 데이터는 불가** — 배포 뒤 생긴 암호문은 옛 코드가 못 읽는다

### 10. deprecated 이름 정리

- 바꾸는 것: 경고만 나던 자리들
- 검증: `./gradlew spotlessCheck build --rerun-tasks` 로 **경고 0건** 확인. `--rerun-tasks` 없이는 증분 컴파일이 경고를 숨긴다
- 되돌리기: 가능

### 11. okhttp 5.5.0

- 바꾸는 것: `mockWebServerVersion` 한 줄
- 검증: `./gradlew compileTestKotlin --rerun-tasks` → **소스 변경 0건으로 통과**
- 되돌리기: 가능

## 마지막 관문

`./gradlew spotlessCheck build --rerun-tasks` 를 통째로 한 번. `--rerun-tasks` 가 붙는 이유는 10단계에 적었다.

이어서 `./gradlew clean openapi3` 결과를 미러와 정규화 비교한다. CI 가 PR 에서 `spotlessCheck build` 를 다시 돌린다.

## 안 하는 것

spec 「범위 밖」과 같다. 배포 뒤 관측하고 필요하면 별도 이슈로 연다.

- Hibernate 7 생성 SQL 의 성능, HikariCP 7 운영 거동, 트래픽 있는 상태의 Redis 스팬
- 선언형 HTTP 클라이언트 전환, Compact Object Headers, AOT 캐시
- Gradle·spotless 패치 버전

## 배포

`tool_connections` 는 **이미 비웠다**(4행 삭제, 덤프 보관). 배포 전에 한 번 더 세어 그 사이에 생긴 행이 없는지 본다 — 있으면 지우고 배포한다.

순서는 머지 → `ci.yml` 이 SHA 태그 이미지를 ECR 에 올림 → `deploy.yml --ref dev -f sha=<40자>`. `ci.yml` 완료 전에 `deploy.yml` 을 돌리면 ECR 에 이미지가 없어 바로 실패한다.
