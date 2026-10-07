# 노트 토픽을 realtime 모듈로 — 구현 기록

- 이슈: APP-995 (PRO-57-I30). 선례: APP-973 (`docs/issues/APP-973-kernel-to-core-module/plan.md`)
- 기준 커밋: 프로젝트 브랜치 `85d2c72b`

## 바뀐 것

| 변경 | 내용 |
|---|---|
| 이동 10개 | `git mv src/main/kotlin/com/heymoa/… realtime/src/main/kotlin/com/heymoa/…` — `note/presentation/ws/` 의 `NoteSubscriptionRegistry`·`NoteTopicEventListener`·`NoteTopicGauges`·`NoteTopicMetrics`·`NoteTopicProperties`·`NoteTopicRelay`·`NoteTopicSubscriptionInterceptor`, `dto/` 의 `NoteSubscriptionRejectedMessage`·`NoteTopicMessage`, 그리고 노트 토픽이 쓰는 `transcription/presentation/ws/TranscriptionSocketRegistry`. 패키지·내용 불변(rename) |
| `realtime/build.gradle.kts` | `spring-boot-starter-websocket`·`spring-boot-starter-data-redis`·`tools.jackson.core:jackson-databind`·`micrometer-core`·`jackson-annotations` 를 implementation 으로. 전부 루트가 이미 같은 버전으로 선언(전이 포함)하는 것이라 새 라이브러리 없음. `kotlin-spring` 은 `heymoa.kotlin-conventions` 가 이미 적용 |
| `NoteTopicMetrics.Companion.classify` | `internal` → 공개. 조립 모듈에 남은 `NoteTopicMetricsTest` 가 쓴다. APP-1000 plan 「이동 전 테스트만 쓰는 것」 표에 이미 있는 항목(I30 이 연다) — **테스트가 realtime 으로 옮겨질 때(I35·I37) `internal` 로 되돌린다.** `NoteSubscriptionRegistry`·`gauge` 는 같은 패키지(같은 모듈)에서만 쓰여 `internal` 유지 |
| `harness/rules/architecture.md` | 모듈 절의 「소스가 있는 모듈은 core 뿐」을 core·realtime 으로 |

루트 `kover(project(":realtime"))`·`listeners.sh` 모듈 범위·`RepoLayout` 모듈 목록은 이미 반영돼 있어 손대지 않았다. `PackageLayoutTest`·`NoteTopicEventCoverageTest` 는 `RepoLayout.kotlinSources()` 로 모든 모듈 소스를 읽는다(풀 이름 정의는 루트 `TranscriptionStompConfig`, 사용은 realtime 인터셉터 — 통과).

## 증거

| 기준 | 결과 |
|---|---|
| `:realtime:compileKotlin` 이 core 만으로 통과 | 통과(조립 모듈·api import 없음) |
| 전체 `clean spotlessCheck build` | BUILD SUCCESSFUL 3m55s(`koverVerify`·`ContextInventoryIT`·`EventListenerTimingBaselineTest`·`RealtimeOwnershipRuleTest`·WebSocket 계약 테스트 포함) |
| 테스트 목록 대조(`test-results.sh compare`) | 기준선에서 사라지거나 상태가 바뀐 테스트 0건(클래스 단순 이름으로 맞대면 missing 0). 새 항목 104건은 형제 이슈가 늘린 테스트 |
| 계약 해시(`contract.sh`) | `계약 산출물: 차이 없음`, rc 0 |
| 리스너 목록(`listeners.sh compare`) | 차이는 형제 이슈의 것뿐(`MeetingAnalysisLifecycleLog`·`AppendWorkspaceInvitationNotificationOnInvitationCreated`·`@Order` 표기). 노트 토픽 줄은 변화 없음 |
| `docker build -f deploy/app/Dockerfile .` | 통과. 실행 jar 에 `BOOT-INF/lib/realtime.jar` 105003 바이트(이전엔 빈 모듈), `core.jar` 323040 |
| 허용 목록 | `realtime-violations.txt` 는 이미 비어 있음(삭제할 줄 0). `realtime-owned.txt` 는 I31 이 철거하므로 그대로 |

## 설계와 달라진 것

없습니다. 이슈 지시대로 테스트는 조립 모듈에 남겼다(I34~).

## 남은 위험·충돌 가능 파일

- 충돌 가능: `harness/rules/architecture.md` 모듈 절(APP-951 도 고침), `realtime/build.gradle.kts`(I31), 루트 `build.gradle.kts` 는 건드리지 않음
- 이동한 10개 파일을 내용 수정하는 형제 브랜치는 새 경로에서 해야 한다
- 이미지 교차 기동(이전·이후 컨테이너)은 이번에 하지 않았다 — 단일 jar 기동은 `@SpringBootTest` 컨텍스트(ContextInventoryIT)로 확인
