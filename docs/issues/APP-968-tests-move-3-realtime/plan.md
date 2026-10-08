# 테스트 이동 3 — realtime 모듈 — 구현 기록

- 이슈: APP-968 (PRO-57-I37). 정본: docs `projects/PRO-57-…/docs/issues/PRO-57-I37-tests-realtime.md`, 같은 폴더 위 `docs/architecture.md`·`docs/qa.md`
- 기준: 이동 직전 HEAD `e34b9a60`([APP-955] #404)을 별도 워크트리에서 같은 방법(`clean spotlessCheck build`)으로 빌드해 맞댔다(아래 증거)
- 테스트 내용은 바꾸지 않았다. `git mv` 로 rename 이 남고 패키지도 그대로다(클래스 이름 불변)

## 이동한 것 (realtime/src/test)

realtime 소스를 대상으로 하고 Spring 전체 컨텍스트를 쓰지 않는 33개 파일(397건)과 `AsyncApi*` 계약 시험 셋 + `JsonSchemaAssertion`, 계약 안내 `AGENTS.md`.

| 분류 | 파일 | 근거 |
|---|---|---|
| 전사 스트림 단위 | `ChunkRouterTest` `HandoverSenderTest` `HandoverReceiverTest` `UtteranceWriterTest` `LateUtterancePolicyTest` `SonioxBranchTest` `TranscriptGapRecorderTest` `TranscriptionStreamHandler{,Drain,Handover,MeetingAxis,Metrics,Reattach}Test` + `TranscriptionStreamHandlerTestSupport` `HandoverSpliceTest` `UtteranceAccumulatorTest` | 대상이 realtime main, 목(MockK)만 쓴다 |
| 전사 STOMP·스케줄러 단위 | `TranscriptionStompConfigTest` `TranscriptionStompControllerTest` `TranscriptionSocketRegistryTest` `TranscriptionDrainSchedulerTest` `AudioStoreWarmupTest` | 같음 (`TranscriptionStompConfigTest` 도 스프링 컨텍스트를 올리지 않는다) |
| Soniox·ECS | `SonioxRealtimeMessageCodecTest` `SonioxRealtimeTranscriptionClientIT` `EcsTaskMetadataClientIT` | `MockWebServer`·`MockSonioxRealtimeServer` 소켓만, DB 없음 (rule 「통합 (소켓만)」) |
| 노트 토픽 단위 | `NoteTopicEventListenerFailureTest` `NoteTopicMessageWireFixtureTest` `NoteTopicMetricsTest` `NoteTopicSubscriptionInterceptorTest` `NoteTopicEventCoverageTest` `NoteTopicMessageSerdeTest` | 대상이 realtime main |
| 계약 | `AsyncApiContractTest` `AsyncApiMessageCoverageTest` `NoteTopicWebSocketDocsTest` `TranscriptionWebSocketDocsTest` (+ `AsyncApiContract` `JsonSchemaAssertion`) | `asyncapi.yml` 직렬화 계약 |

### 조립 모듈에 남긴 것과 이유

| 시험 | 이유 |
|---|---|
| `TranscriptionAcceptanceTest`, `TranscriptionStompControllerApiTest`(핸드셰이크 인증·ACK 불변식 Q13), `NoteTopicSubscriptionInterceptorApiTest`, `NoteTopicRelayIT`, `NoteTopicMetricsIT`, `PersistTranscriptSegmentHandlerIT`, `TranscriptGapRecorderIT`, `TranscriptionSessionLifecycleHandlerIT` | 서버 전체 컨텍스트(`AbstractIntegrationTest`·`AbstractApiTest`) |
| `ShutdownListenerOrderTest` | `agentchat` 의 api 클래스(`AgentChatStreamPump`)를 같이 조립 |
| `SonioxConfigMessageSnapshotTest` | 루트 `application.yml` 을 읽는 `ApplicationYamlTest` 의 `documents()` 를 쓴다 |
| **`NoteTopicEventListenerTest`** | **api 응답 DTO 를 아직 쓴다**(아래 「설계와 달라진 것」) |
| `TranscriptionWaitsTest` | 대상 `TranscriptionWaits` 가 **core** 소스다. core 테스트 이동 이슈(APP-960) 몫이라 두었다 |

## 변경

- Gradle: `realtime/build.gradle.kts` 에 test 의존(kotest·mockk·mockwebserver·`starter-test`·`jackson-dataformat-yaml`·`awssdk:s3`(`AudioStoreWarmupTest`)·`testFixtures(core)`)과 `tasks.test { inputs.file(rootProject.file("asyncapi.yml")) }`. 전부 루트가 이미 같은 버전으로 선언하던 것이라 새 라이브러리는 없다. api 모듈은 의존하지 않는다 — api 클래스를 import 하면 컴파일이 실패한다
- **`asyncapi.yml` 입력 선언**: `heymoa.kotlin-conventions` 가 모든 모듈 test 에 걸던 `inputs.file` 을 거기서 지우고 realtime 으로 옮겼다. 루트 test 에는 `asyncapi.yml` 을 읽는 시험이 남지 않아(`RepoLayoutTest` 는 임시 저장소를 쓴다) 루트 선언은 둘 이유가 없다
- 공용 지원 코드를 core testFixtures 로: `support/RepoLayout`, `support/metrics/MeterCapture`, `support/log/{LogCapture,StackLogCapture}` — realtime 과 조립 모듈 시험이 같이 쓴다(패키지 불변). core 에 `testFixturesApi(micrometer-core, spring-boot-starter-logging)`. 리소스 `note-topic/messages.jsonl` 은 쓰는 시험(`NoteTopicMessageWireFixtureTest`)과 함께 realtime test 리소스로 옮겼다. `openapi/proposal-schemas.yml` 은 APP-955 가 둔 core testFixtures 에서 클래스패스로 읽는다(코드 변경 없음)
- **`internal` 복원**(APP-1000 plan 「이동 전 테스트만 쓰는 것」, APP-1001·APP-995 가 연 것): `ChunkRouter`·`Arrival`·`arrivedAtNanos`, `HandoverReceiver`·`HoldVerdict`·`holdVerdict`·`forceRelease`, `HandoverSender`·`CutFacts`·`decideCut`·`CutDeadlines`·`cutDeadlines`·`successorHeard`·`EndpointScan`·`scanForCut`, `AttachmentContext`·`TranscriptionAttachment`(연쇄로 열었던 것), `UtteranceWriter`, `NoteTopicMetrics.Companion.classify`. 모두 realtime main 과 realtime test 에서만 쓰여 컴파일로 확인했다(조립 모듈 test 포함 전체 `compileTestKotlin` 통과). 영구로 열린 `TranscriptionWaits` 의 선언은 건드리지 않았다
- 기준선 스크립트: `test-results.sh` 의 xml 기본 폴더에 `*/build/test-results/test` 를 더했다(APP-960 이 같은 확장을 하고 있다 — 같은 문장이라 먼저 병합된 쪽 채택)
- 문서: `harness/rules/testing.md`(realtime 시험 절·testFixtures 표), `api-contract.md`(계약 시험 위치·`:realtime:test` 입력), `AGENTS.md` 읽을 문서 표 경로, `support/docs/AGENTS.md`·`asyncapi/AGENTS.md`(경로·`:realtime:test` 명령)

## 증거

모두 `e34b9a60` 워크트리(기준)와 이 브랜치에서 `clean spotlessCheck build` 뒤 같은 방법으로 뽑았다.

| 기준 | 기준선 | 이 브랜치 |
|---|---|---|
| 전체 build | 통과 | 통과 |
| 테스트 목록(`test-results.sh gen`, 클래스·이름·결과) | 3024건, 실패 0 | 3024건, 실패 0, `diff` 0줄(이름 변경·감소 0). realtime 모듈 33파일 397건 + 루트 나머지 |
| XML 파일 수 | 441 | 441 (모듈 합) |
| 컨텍스트 기동 수(`Started … in … seconds` 가 있는 XML) | 4 | 4, 같은 클래스 |
| 컨테이너 | postgres·valkey·ministack·ryuk 각 1 | 같음 (realtime 단위 시험은 컨테이너를 쓰지 않는다: realtime XML 에 `Creating container` 0건) |
| 계약 해시 | openapi3 `2f7b0792…a7f276`, asyncapi `56b8892c…b0a53` | `계약 산출물: 차이 없음`. `asyncapi.yml` sha256 도 같다 |
| 리스너(`listeners.sh gen`) | 66줄 | 66줄, `diff` 0 |
| 컨텍스트 인벤토리(`build/baseline/inventory.txt`) | — | 기준 빌드 산출물과 `cmp` 동일 |
| kover 클래스 | 1750 | 1750, 이름 목록 `diff` 0 (`ChunkRouter` 등 realtime 클래스 계측) |
| `asyncapi.yml` 입력 | — | `:realtime:test` 를 두 번 돌리면 UP-TO-DATE. `asyncapi.yml` 1행에 공백을 넣으면 `:realtime:test` 가 다시 실행(공백이 YAML 을 깨 FAILED, 계약 시험이 실제로 읽는다는 증거). `git checkout` 으로 원복 뒤 다시 실행·통과 |
| `npx --yes @asyncapi/cli validate asyncapi.yml` | — | 통과 (0 errors) |
| realtime 시험의 api import | — | `realtime/src/test` 에 `…presentation.api` import 0건, api 의존 없음(컴파일) |
| `docker build -f deploy/app/Dockerfile .` | — | 통과 |

## 설계와 달라진 것

- **`NoteTopicEventListenerTest` 를 옮기지 못했다.** 후보 변경 event 한 케이스(`REST와 같은 13개 field message로 바꾼다`)가 `ProposalRevisionResponse`(api)와 JSON 을 맞댄다. 이슈는 「I17 에서 이미 바뀌어 있어야 한다」고 했지만 APP-970 은 `NoteTopicMessage` 만 분리했고 이 단언은 남겼다. 테스트 내용을 바꾸지 않는 이슈라 파일째 조립 모듈에 두었다. 와이어 형태 자체는 옮긴 `NoteTopicMessageWireFixtureTest`(동결 JSON)가 지킨다. 후속: 그 케이스를 api 쪽 시험으로 떼어 내면 파일을 옮길 수 있다
- 이슈에 없던 것: 공용 지원 코드(`RepoLayout`·`MeterCapture`·`LogCapture`)를 core testFixtures 로 올림, `note-topic/messages.jsonl` 이동, `TranscriptionWaitsTest` 는 core 소속이라 남김

## 남은 위험·충돌 가능 파일

- `build.gradle.kts` 는 건드리지 않았다. 충돌 가능: `realtime/build.gradle.kts`, `core/build.gradle.kts`(APP-960 이 testFixtures 를 같이 만진다), `harness/rules/testing.md`, `AGENTS.md`, `test-results.sh`, `MeterCapture`·`LogCapture`(APP-960 도 core testFixtures 로 같은 이동 — 같은 rename)
- `heymoa.kotlin-conventions` 에서 `asyncapi.yml` 입력을 뺐다: 다른 모듈(api 등)로 WebSocket 계약 시험이 가면 그 모듈 build 에서 다시 선언해야 한다
