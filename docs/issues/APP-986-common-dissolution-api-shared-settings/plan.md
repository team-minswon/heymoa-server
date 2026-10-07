# common 해체 2 — api 공용 · 설정의 소속 정리 — 구현 기록

- 이슈: APP-986 (PRO-57-I20). 정본은 docs `projects/PRO-57-…/docs/issues/PRO-57-I20-common-dissolution-api-config.md`
- 물리 모듈 이동 없음. 옮긴 것은 4파일(`git mv`, package·import 줄만 변경)이고 나머지는 **분류표**와 규칙 테스트다

## 변경

| 무엇 | 출발 | 도착 | 이유 |
|---|---|---|---|
| `AuthProperties` | `common.infra` | `shared.infra` | api 보안·realtime STOMP 설정·인증 application·JWT 가 함께 읽는다. api 소속이 아닌 한 곳 |
| `afterCommit` | `common.infra.persistence` | `shared.application` | application 이 쓰는 커밋 뒤 실행 보조 |
| `DbConstraint` | `common.infra.persistence` | `shared.application` | application 이 쓰는 제약 위반 판별(`DbConstraintNameIT` 가 마이그레이션과 대조하는 것은 그대로) |
| `Traffic`·`TestTraffic` | `common.infra` | `shared.application` | application 이 쓰는 트래픽 구분 |

- 분류표 `src/test/resources/boundary/common-ownership.txt` — `common` 아래 35파일의 소속(`shared`·`persistence`·`api`·`assembly`)과 소비자
- 규칙 테스트 `CommonOwnershipRuleTest`(Kotest, 컨텍스트 없음) — ① 표에 없는 파일·낡은 줄·틀린 소속·소비자 없는 조립 ② api 가 아닌 소속의 도메인 import ③ `application` 의 `common.infra` import ④ `AuthProperties` 가 `shared` 한 곳
- `ModuleBoundaryRuleTest` — `common/presentation` 이 api 소속 `common` 파일을 import 하는 것은 같은 api 소속 안이라 `presentation` 의 infra import 로 세지 않는다(`OAuth2LoginHttpClientConfig` → `OutboundHttpLoggingInterceptor`)
- `harness/rules/architecture.md` — `shared` 구조 그림과 `common` 문단에 위 내용 반영

## 분류 판단

| 대상 | 소속 | 근거 |
|---|---|---|
| 응답 봉투·전역 예외 핸들러·보안·검증·MDC 필터·`ClientIp` (`common/presentation/**`) | api | presentation 공용. 전역 예외 핸들러가 모든 도메인 예외를, 보안 핸들러가 도메인을 import 하는 것은 이 소속에서만 허용 |
| `infra/http/*` (로깅 인터셉터·지표·결과) | api | 소비자가 외부 클라이언트(agentchat·analysis·auth·diarization·integration)뿐이고 realtime 소속 파일이 `RestClient` 를 쓰지 않는다 |
| `infra/ai/*` | shared | analysis·project 의 infra 리더와 콜백 presentation 이 함께 읽는다(소비자 둘 이상 계층) |
| `infra/persistence/*` (`AuditableEntity`·`JpaConfig`·`QuerydslConfig`) | persistence | 모든 도메인 엔티티·조회가 쓴다(I27 도착지) |
| `infra/scheduling/MdcTaskDecorator` | shared | outbox 실행기만 쓰는 순수 보조 |
| `infra/scheduling/SchedulingConfig` | assembly (api, realtime) | 기본 스케줄러 풀과 `@EnableScheduling` 을 api 스케줄러와 realtime(전사 드레인·리스·워치독) 이 함께 기댄다 |
| `infra/clock/ClockConfig` | assembly (shared, api, realtime) | 시계 빈을 공용 계층·api·realtime 이 쓴다 |

realtime 소속은 `realtime-owned.txt` 로 판정했다 — `common` 파일은 그 목록에 없고(테스트가 겹침을 막는다), realtime 소속 `TranscriptionStompConfig`·`TranscriptionDrainScheduler`·`TranscriptionLeaseScheduler` 가 `AuthProperties`·스케줄러 풀·시계를 읽는 것이 소비자 근거다.

## 문자열 참조 점검

`rg '"[^"]*com\.heymoa\.common' src` 결과가 옮긴 타입을 가리키는 곳 없음(JPQL·`select new`·`@Convert` 없음). 로거를 선언한 `common` 클래스(`OutboundHttpLoggingInterceptor`)는 옮기지 않았다. 옮긴 4파일에 로거 없음. 인벤토리의 빈 이름 한 줄(`auth-…AuthProperties`)만 패키지 이름이 바뀐다.

## 허용 목록 변화

`presentation-infra-imports.txt` 35 → 28줄(**7줄 삭제**, 추가 0): `common/presentation` 의 `AuthProperties` 4줄과 `OutboundHttpLoggingInterceptor` 1줄(I20), `AuthCookieWriter`·`TranscriptionStompConfig` 의 `AuthProperties` 2줄(I19 몫이었으나 `shared.infra` 로 옮겨 해소). 다른 목록은 변화 없음.

## 설계와 달라진 것

없습니다. 다만 초안은 「옮긴 뒤 소속을 분류」로 읽혀 `AuthProperties` 의 도착지를 `shared.infra`(기존 Properties 자리)로, application 도구를 `shared.application` 으로 정했다.

## 완료 기준 증거

| 기준 | 증거 |
|---|---|
| 분류에 없는 파일 추가 시 실패 | `CommonOwnershipRuleTest` 「표에 없는 파일…」(자체 시험)과 실제 표 대조 |
| presentation 밖 `common` 파일의 도메인 import 없음 | `rg 'import com\.heymoa\.(?!common\|shared)' -P` 로 `common` 의 비 presentation 파일 0건, 규칙 테스트 통과 |
| `rg -l 'import com[.]heymoa[.]common[.]infra' src/main/kotlin/com/heymoa/*/application` | 결과 없음 |
| `AuthProperties` 한 위치·api 소속 아님 | 소비자 전부 `com.heymoa.shared.infra.AuthProperties`, 규칙 테스트 「인증 설정 위치」 |
| 스케줄러 풀·`@EnableScheduling`·시계 빈 assembly 와 소비자 기록 | 분류표 두 줄, 소비자 비면 실패 |
| 예외 매핑 소스 스캔·전역 예외 핸들러 시험 | `BaseExceptionMappingTest`·`GlobalExceptionHandler*` 통과(전체 build) |

## 기준선 대조

`./gradlew spotlessCheck build` BUILD SUCCESSFUL.

- `test-results.sh compare`: 줄어든 것·이름이 바뀐 것 0건. 늘어난 101줄은 `CommonOwnershipRuleTest` 7·`ModuleBoundaryRuleTest` 1(새 자체 시험)과 프로젝트 브랜치가 이미 가진 선행 이슈 테스트
- `contract.sh`: openapi3 `2f7b0792…`, asyncapi `56b8892c…` 기준과 동일
- `listeners.sh compare`: 차이는 APP-957(초대 알림 리스너)·종료 순서 `@Order` 등 선행 이슈 몫이고, `afterCommit` 줄은 변화 없음
- `inventory.sh`: 이 이슈가 만든 차이는 `auth-com.heymoa.common.infra.AuthProperties` → `shared.infra` 한 줄이다(나머지는 선행 이슈의 빈 추가·Properties 이동)

## 남은 위험과 충돌 가능 파일

- 형제 APP-980(I19)이 `presentation-infra-imports.txt` 를 같이 줄인다 — 이 이슈가 지운 `AuthCookieWriter`·`TranscriptionStompConfig` 줄은 둘 다 지운 것이 정답
- `common/presentation/api/security/**` import 블록(AuthProperties 줄), `architecture.md` `shared` 절, `ModuleBoundaryRuleTest.kt` 가 충돌 후보
- `http` 를 api 로 분류한 판단은 realtime 에 `RestClient` 소비자가 생기면 assembly 로 바꿔야 한다
- 분류표는 I31(모듈 이동)에서 파일이 모듈로 갈릴 때 지워진다
