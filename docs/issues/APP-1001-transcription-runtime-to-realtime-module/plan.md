# 전사 런타임을 realtime 모듈로 — 구현 기록

- 이슈: APP-1001 (PRO-57-I31, M1 = api↔realtime 1차 컴파일 차단). 선례: APP-973 (`docs/issues/APP-973-kernel-to-core-module/plan.md`), APP-995 (`docs/issues/APP-995-note-topic-to-realtime-module/plan.md`)
- 기준 커밋: 프로젝트 브랜치 `77daf750`(APP-958 병합 뒤). 작업은 `bc9eb312` 위에서 시작해 마지막에 rebase 했다

## 바뀐 것

| 변경 | 내용 |
|---|---|
| 이동 34개 | `realtime-owned.txt`(APP-993)가 realtime 소속으로 판정한 파일 중 조립 모듈에 남아 있던 것 전부를 `git mv src/main/kotlin/com/heymoa/… realtime/src/main/kotlin/com/heymoa/…`(패키지·내용 불변, rename). 전사 STOMP(`TranscriptionStompConfig`·`TranscriptionStompController`·`ws/dto` 3개), 스트림 런타임(`TranscriptionStreamHandler`·`TranscriptionAttachment(Sink)`·`ChunkRouter`·`HandoverSender`·`HandoverReceiver`·`TranscriptionHandoverHandler`·`UtteranceWriter`·`UtteranceAccumulator`·`StreamClock`·`SonioxBranch`·`DurableAudioWriter`·`LateUtterancePolicy`·`TranscriptGapRecorder`·`PersistTranscriptSegmentHandler` 와 dto 4개), 스케줄러(`TranscriptionLeaseScheduler`·`TranscriptionDrainScheduler`·`AudioStoreWarmup`)와 리스 전용 풀 설정 `TranscriptionLeaseSchedulerConfig`, Soniox 클라이언트 5개, `EcsTaskMetadataClient`. 목록과 컴파일 결과가 어긋난 것은 없었다 — 이동 직후 `:realtime:compileKotlin` 은 AWS SDK 의존만 빠져 있었고 core 의 포트·커널만으로 통과했다(영속 구현·외부 어댑터를 core 포트로 푼 것 없음) |
| `realtime/build.gradle.kts` | `platform(libs.aws.sdk.bom)`·`awssdk:ecs`·`awssdk:elasticloadbalancingv2`. 루트가 같은 BOM·같은 버전으로 이미 선언하는 것이라 새 라이브러리 없음 |
| 루트 `build.gradle.kts` | `implementation(project(":realtime"))` → **`runtimeOnly(project(":realtime"))` + `testImplementation(project(":realtime"))`**. 조립 main 소스는 realtime 클래스를 import 할 수 없고(1차 기준), test 소스만 본다. `kover(project(":realtime"))` 은 그대로 |
| 가시성(아래 표) | 이동 전 테스트가 쓰는 `internal` 선언을 공개로 열었다. 변경 줄은 이것뿐(내용 변경 5개 파일, 선언 키워드만) |
| 규칙 테스트 | `RealtimeOwnershipRuleTest`·`realtime-owned.txt`·`realtime-violations.txt` 철거. 금지 패키지 규칙은 `ModuleBoundaryRuleTest` 의 `realtime 금지 의존`(realtime **모듈 소스**가 분석·프로젝트·제안·화자 분리·인증·연동·에이전트와 `presentation/api`·`common/presentation` 을 import 하면 실패, 허용 목록 없음)으로 옮겼다. `같은-모듈-내` 표시 확인은 목록 대신 파일이 속한 모듈로 판정하게 고쳤고, `CommonOwnershipRuleTest` 의 「realtime 소속 파일이 표에 없다」(목록 기반)는 지웠다. `common-ownership.txt`·`presentation-infra-imports.txt` 주석의 목록 언급을 고쳤다 |
| 문서 | `harness/rules/architecture.md` 모듈 절·소속 문단, `AGENTS.md` 경로 표 |
| 이 폴더 | `compile-block.sh`(루트 main ↔ realtime 양방향 차단), `rehearse.sh`(APP-973 의 교차 기동 스크립트를 이 이슈 이름으로) |

### 열어 둔 `internal` — 테스트가 realtime 으로 옮겨질 때(I35·I37) 되돌린다

APP-1000 plan 표의 I31 항목 전부. 공개 선언 시그니처가 `internal` 타입을 노출하면 컴파일이 막아 **연쇄로 더 열었다**(표에 없던 것).

| 선언 | 쓰는 테스트 | 비고 |
|---|---|---|
| `ChunkRouter.kt` 의 `Arrival`, `arrivedAtNanos` | `ChunkRouterTest` | 표대로 |
| `HandoverSender.kt` 의 `CutFacts`, `decideCut`, `cutDeadlines`, `CutDeadlines`, `successorHeard`, `EndpointScan`, `scanForCut` | `HandoverSenderTest` | `CutDeadlines` 는 `cutDeadlines` 반환 타입이라 표보다 하나 더 |
| `HandoverReceiver.kt` 의 `HoldVerdict`, `holdVerdict`, `forceRelease` | `HandoverReceiverTest` | 표대로 |
| `HandoverReceiver` 클래스 | `TranscriptionStreamHandlerHandoverTest`(`HandoverReceiver::class` 리터럴) | 표대로 |
| `UtteranceWriter` 클래스 | `UtteranceWriterTest` | 표대로 |
| `TranscriptionAttachment`, `AttachmentContext`, `ChunkRouter`, `HandoverSender` 클래스 | (직접 쓰는 테스트 없음) | **연쇄.** `HandoverReceiver` 의 공개 생성자가 `TranscriptionAttachment` 를 받고, 그것이 `AttachmentContext`·`ChunkRouter`·`HandoverSender` 를 시그니처에 낸다 |

남긴 것: `SAME_AXIS`, `AudioLedger`, `SonioxRealtimeTranscriptionConnection` 의 `internal constructor`, `NoteSubscriptionRegistry` 는 같은 모듈에서만 쓰여 `internal` 그대로다. `TranscriptionWaits` 의 `millisSince` 등은 APP-993 이 이미 영구로 열었다.

## 증거

| 기준 | 결과 |
|---|---|
| 1차 차단 양방향 | `compile-block.sh`: `차단 확인: . → realtime (Importer.kt:3:26 Unresolved reference 'RealtimeOnly'.)`, `차단 확인: realtime → . (… 'AssemblyOnly'.)`, `되돌린 뒤 통과`, 종료 0 (루트 main 에 realtime 클래스 / realtime 에 루트 클래스를 일부러 import) |
| 클래스패스 | `dependencies --configuration compileClasspath`(루트)에서 `realtime` grep → 없음(rc 1). `runtimeClasspath`·`testCompileClasspath` 에는 `project :realtime`. `:realtime:dependencies` 는 compile·runtime 모두 `project :core` 하나뿐(api 모듈 없음). `bootJar` 의 `BOOT-INF/lib/realtime.jar` 404433 바이트(APP-995 때 105003), `core.jar` 포함 |
| 금지 규칙 | realtime 소스 `UtteranceWriter.kt` 에 `import com.heymoa.analysis.application.Foo` 를 임시로 넣고 `cleanTest test --tests '*ModuleBoundaryRuleTest'` → `realtime 금지 의존 … FAILED`. 되돌려 diff 는 가시성 한 줄뿐 (컴파일도 `Unresolved reference 'analysis'` 로 막힌다) |
| 전체 `clean spotlessCheck build` | 마지막 항목 참고 |
| 단일 jar 기동·WebSocket | 이미지 교차 기동 아래 |
| STOMP 핸드셰이크 인증 시험 | 이동하지 않았다. 조립 모듈의 전체 컨텍스트 시험으로 그대로 있고 `testImplementation` 으로 realtime 클래스를 본다. 이동 전후 같은 결과(전체 build 통과) |
| `docker build -f deploy/app/Dockerfile .` | 이전·이후 둘 다 통과 |

### 이미지 교차 기동

절차는 APP-973 `rehearse.sh` 와 같다(PostgreSQL 18.4·Valkey 9.1 컨테이너, `AWS_SQS_LISTENER_ENABLED=false`, `OTEL_SDK_DISABLED=true`, APP-996 의 `ws-check.py`). 이전 = `bc9eb312`, 이후 = 이 변경(rebase 전 트리). 같은 DB 로 이전→이후→이전→이후 순서로 번갈아 띄웠다.

| 순서 | 이미지 | ws-check | ERROR·Exception 로그 줄 |
|---|---|---|---|
| 1 | before | 쿠키 없음 401 / 쿠키 있음 101 / STOMP CONNECTED, rc 0 | 0 |
| 2 | after | 같음, rc 0 | 0 |
| 3 | before | 같음, rc 0 | 0 |
| 4 | after | 같음, rc 0 | 0 |

**기록의 한계.** health 줄과 기동 시간은 이 표에 없다 — 출력을 `tail` 로 잘라 놓쳤고, 같은 점검을 다시 돌렸을 때는 컨테이너 쪽 문제로 health 가 안 잡혀(원인 미규명, 스크립트·이미지 수정 없음) 이미 지운 뒤라 재현하지 못했다. `ws-check.py` 는 health UP 을 먼저 확인하므로 rc 0 이 그 증거를 겸한다. 못 한 것은 APP-973 과 같다(lab·ECS, 실제 `healthCheck`, SQS·S3·SES 경로, 오디오 프레임 흐름, 로그 키).

### 기준선 대조 (rebase 뒤 전체 build 기준)

rebase(`77daf750` = APP-951·958 병합 위) 뒤 `clean spotlessCheck build` **BUILD SUCCESSFUL 4m 2s**. 비교는 전체 build 직후 기록한 값이다.

| 대조 | 결과 |
|---|---|
| 테스트 목록(`test-results.sh gen` 을 기준선과 클래스 단순 이름·케이스 이름으로 맞댐) | 기준 2915건 → 지금 3012건, **사라진 것 0·상태가 바뀐 것 0**, 전부 PASSED(3021줄 중 실패·건너뜀 0). 새 97건은 형제 이슈·이 이슈의 테스트(`ModuleBoundaryRuleTest` 의 `realtime 금지 의존` 2건) |
| ACK 불변식(Q13)·`TranscriptionAcceptanceTest`·STOMP 핸드셰이크(`TranscriptionStompControllerApiTest`) | 전부 PASSED. 테스트는 옮기지 않았고 단언도 안 바꿨다 |
| `ChunkRouterTest`·`HandoverSenderTest`·`HandoverReceiverTest`·`UtteranceWriterTest`·`NoteTopicEventCoverageTest`·`EventListenerTimingBaselineTest` | 전부 PASSED |
| 계약 해시(`contract.sh build` → `compare baseline/contract.sha256`) | `계약 산출물: 차이 없음`, 종료 0 |
| 리스너(`listeners.sh compare`) | 차이는 형제 이슈의 것뿐 — `MeetingAnalysisLifecycleLog`·`ProjectAnalysisLifecycleLog`, `AppendWorkspaceInvitationNotificationOnInvitationCreated`, `@Order` 표기(`AgentChatStreamPump`·`TranscriptionDrainScheduler#onShutdown`, 이동 전 트리에서도 같다). `TranscriptionStompController#disconnect` 등 이 이슈가 옮긴 클래스의 줄은 변화 없음 |
| 인벤토리(`inventory.sh compare`) | 차이는 형제 이슈의 것뿐(설정 `Properties` 가 `shared.infra` 로 간 이름 변화, 워크스페이스 초대 알림 리스너, 포트 구현 빈 8개). `@Scheduled`·`pools` 줄은 변화 없음 |
| kover(`koverXmlReport`) | `report.xml` 에 `ChunkRouter`·`EcsTaskMetadataClient`·`TranscriptionStompController` 클래스가 들어 있다 |

## 안 한 것

- 테스트 이동(I34~)과 `internal` 복원, api 모듈 분리와 최종 차단 기준(I33)
- realtime 을 별도 프로세스로 띄우는 일
- 영속 구현·외부 어댑터를 core 포트로 푸는 일 — 필요하지 않았다

## 설계와 달라진 것

- 이슈에 없던 **연쇄 공개 4개**(`TranscriptionAttachment`·`AttachmentContext`·`ChunkRouter`·`HandoverSender`). 위 표 참고. 이유: 공개 `HandoverReceiver` 가 시그니처로 노출한다
- 이슈에 없던 `CommonOwnershipRuleTest` 의 목록 기반 케이스 삭제 — 목록이 사라져 대체물이 없다(realtime 모듈 소스는 `common/` 아래에 파일이 없다)
- 소속 판정이 「위치」로 바뀌었다: 같은-모듈-내 표시는 realtime 모듈 안이면 `realtime`, 그 밖은 `api` 로 본다

## 남은 위험·충돌 가능 파일

- 충돌 가능: `harness/rules/architecture.md` 모듈 절, `AGENTS.md` 경로 표(APP-951·958 과 이미 한 번 풀었다), 루트 `build.gradle.kts` 의 realtime 줄, `realtime/build.gradle.kts`
- 이동한 34개 파일을 수정하는 형제 브랜치는 새 경로에서 해야 한다
- `ModuleBoundaryRuleTest` 의 realtime 규칙은 import 줄만 읽는다(전체 이름 표기·와일드카드 밖은 컴파일이 막는다). 컴파일이 이미 막는 것을 한 번 더 지키는 안전망이다
- `test` 태스크는 소스 파일을 입력으로 선언하지 않아, 규칙 테스트만 `--tests` 로 돌릴 때 소스만 바꾸면 up-to-date 로 건너뛴다(`cleanTest` 를 붙인다). 기존 성질이다
- 이미지 교차 기동은 health·기동 시간 기록이 없다(위)
