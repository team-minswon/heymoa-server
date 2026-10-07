# 테스트 이동 1 — core 순수 단위 테스트 — 구현 기록

- 이슈: APP-960 (PRO-57-I35). 정본: docs `projects/PRO-57-…/docs/issues/PRO-57-I35-tests-core-pure-unit.md`, 같은 폴더 위 `docs/architecture.md`·`docs/qa.md`
- 기준: 이동 직전 HEAD `e34b9a60`([APP-955] #404)을 별도 워크트리(`--detach`)에서 `clean spotlessCheck build` 로 빌드해 같은 방법으로 맞댔다

## 변경

- Spring 컨텍스트를 쓰지 않는 단위 테스트 **100 파일**을 `git mv` 로 `core/src/test/kotlin/…` 으로 옮겼다(같은 패키지 경로, 내용 변경 0줄). 판정은 아래 표
- `core/build.gradle.kts`: 테스트 의존 `spring-boot-starter-test`·`kotest-runner-junit5`·`kotest-assertions-core`·`mockk`·`junit-platform-launcher`(루트가 이미 같은 버전으로 쓰는 것, 새 라이브러리 없음). 규약 플러그인에 올리지 않았다 — 지금 쓰는 모듈이 core 하나이고 형제 이슈(APP-965·968)가 같은 파일을 건드려 충돌이 커진다. 모듈이 셋 이상 되면 그때 올린다
- 옮긴 테스트가 쓰는 지원 코드를 `core/src/testFixtures/` 로 옮겼다(조립 모듈 테스트도 `testFixtures(project(":core"))` 로 계속 쓴다): `support/metrics/MeterCapture`, `support/log/{LogCapture,StackLogCapture}`, `ManualExecutor`(diarization 단위 테스트 3개와 api 소속 `DiarizationSchedulerTest` 가 같이 쓴다. 패키지를 `com.heymoa.support.diarization` 으로 바꿔 kover 제외 필터 `com.heymoa.support.**` 에 걸리게 했다 — 세 테스트와 `DiarizationSchedulerTest` 의 import 한 줄만 바뀐다). testFixtures 에 `micrometer-core` 를 더했다(루트가 이미 쓰는 것)
- 기준선 대조 스크립트: `test-results.sh` 는 xml 폴더를 안 주면 `build/test-results/test` 와 `*/build/test-results/test` 를 함께 읽는다. `inventory.sh` 는 `cleanTest test --tests` 가 모든 모듈에 걸려 core 에서 「일치하는 테스트 없음」으로 실패해 `:cleanTest :test` 로 루트만 가리킨다
- 문서: `harness/rules/testing.md` 에 「단위 테스트는 대상 소스가 있는 모듈에 둡니다」 절을 더하고 core testFixtures 행을 고쳤다. `AGENTS.md` 경로 표에 `core/src/test/kotlin/` 한 줄

## `internal` 되돌리기

I22(APP-1000)의 「이동 전 테스트만 쓰는 것」 목록(`Arrival`·`decideCut`·`HoldVerdict`·`UtteranceWriter`·`NoteTopicMetrics.classify`·`S3AudioObjectStore` 생성자)은 **전부 realtime·infra 소속**이라 이 이슈에서 옮긴 core 테스트가 쓰는 것이 없다. 되돌릴 선언 0건이고 목록은 그대로다(I37 이 realtime 몫을 되돌린다). core main 의 `internal` 선언은 `ProjectKnowledgePaging.toKnowledgePage` 하나이고 원래 `internal` 이며 같은 모듈 테스트가 쓴다.

## 판정 기준

1. `AbstractIntegrationTest`·`AbstractApiTest`·`AbstractAcceptanceTest`·`AbstractWebTest`·`AbstractDocsTest`·`@Import`·`@Autowired` 등 Spring 컨텍스트를 쓰면 **남긴다**(영속 `infra/persistence` 통합 포함, 영속 전용 컨텍스트 없음)
2. 여러 모듈의 소스·설정·계약 파일을 읽는 테스트는 남긴다
3. 컨텍스트가 없는 단위 테스트는 대상·import 가 전부 core 에 있을 때만 옮긴다. 후보를 스크립트로 뽑고(`import` 와 같은 패키지 main 클래스의 모듈), 실제로 `:core:compileTestKotlin` 에서 해석되는지로 확정했다. api·realtime·infra·루트 main 클래스에 닿는 것(예: `ChunkRouterTest`·`SchedulingConfigTest` 는 컴파일 실패)은 되돌렸다
4. `OutboundHttpClientFactoryTest` 는 대상(`OutboundHttpClientFactory`)이 core 에 있지만 「클래스패스에 Apache 가 있으면 JDK 고정이 필요하다」는 **실행 클래스패스**를 전제한다. core 테스트 클래스패스에는 Apache 가 없어 단언이 깨지므로 조립 모듈에 둔다(의존을 더해 억지로 옮기지 않았다)

## 증거

모두 `e34b9a60` 워크트리(기준)와 이 브랜치에서 `./gradlew clean spotlessCheck build` 뒤 같은 방법으로 뽑았다.

| 기준 | 기준선 | 이 브랜치 |
|---|---|---|
| 전체 build | 통과 (4m 36s) | 통과 (4m 22s, 마지막 clean build) |
| 테스트 목록(`test-results.sh gen`, 루트 + 모듈 결과) | 3024건, 실패 0 | 3024건, 실패 0, `diff` 0줄(이름 변경·감소 0) |
| 테스트 JVM | 루트 441 XML | 루트 338 + core 103 XML(합 441) |
| 컨텍스트 기동 수(`Started … in … seconds` 줄이 있는 XML) | 4 | 4, 같은 클래스(`AgentChatAcceptanceTest`·`AgentChatControllerDocsTest`·`MeetingAnalysisAcceptanceTest`·`OutboxCommitKickIT`). core 에서는 0 |
| 컨테이너(`Creating container for image` 를 모든 XML 에서 합산) | postgres 1 · valkey 1 · ministack 1 · ryuk 1 | 같음. core 테스트 JVM 은 컨테이너를 쓰지 않는다 |
| 계약 해시(`contract.sh`) | openapi3 `2f7b0792…a7f276`, asyncapi `56b8892c…b0a53` | 같음 (`계약 산출물: 차이 없음`) |
| 리스너 목록(`listeners.sh gen`) | 66줄 | 66줄, `diff` 0 |
| 컨텍스트 인벤토리(`inventory.sh gen`) | 1473줄 | 1473줄, `diff` 0 |
| kover 클래스 수 | 1750 | 1750, 이름 목록 `diff` 0 (`ManualExecutor` 를 `support` 패키지로 옮기기 전에는 1751 이었다) |
| 옮긴 모듈 test 소스의 `@SpringBootTest`·`AbstractIntegrationTest` 검색 | — | `core/src/test` 0건 |

- `docker events` 로 센 값: 다른 이슈의 빌드가 같은 Docker 를 동시에 쓰고 도구 호출이 끝나며 이벤트 수집이 끊겨 믿을 수 있는 값을 못 얻었다. 위 XML 합산(두 번째 방법)이 기준선과 같다
- 커버리지: 모듈 테스트가 core 클래스를 계측한다(`kover(project(":core"))` 는 APP-973 이 이미 걸었다)

## 이동 판정표 (테스트 클래스 → 대상 소스 모듈 → 이동 여부)

표의 「대상 소스 모듈」은 import 와 같은 패키지 main 클래스에서 스크립트로 뽑은 값이라 패키지가 여러 모듈에 걸치면 여럿으로 나온다. 확정은 컴파일 결과이다.

| 테스트 | 대상 소스 모듈 | 이동 | 사유 |
|---|---|---|---|
| `acceptance/AgentChatAcceptanceTest.kt` | (없음) | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `acceptance/DiarizationAcceptanceTest.kt` | (없음) | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `acceptance/InvitationEmailAcceptanceTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `acceptance/MeetingAnalysisAcceptanceTest.kt` | (없음) | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `acceptance/NoteAcceptanceTest.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `acceptance/ProposalDeliveryAcceptanceTest.kt` | (없음) | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `acceptance/ProposalRecoveryAcceptanceTest.kt` | (없음) | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `acceptance/ToolIntegrationAcceptanceTest.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `acceptance/TranscriptionAcceptanceTest.kt` | (없음) | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `acceptance/WorkspaceInvitationAcceptanceTest.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `acceptance/WorkspaceMembershipAcceptanceTest.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentchat/AgentChatTimeoutInvariantsTest.kt` | api | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `agentchat/application/AgentChatEventParserTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `agentchat/application/AgentChatMetricsTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `agentchat/application/AgentChatTurnConcurrencyIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentchat/application/AgentChatTurnMetricsTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `agentchat/application/CancelAgentChatTurnServiceIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentchat/application/CreateAgentChatServiceIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentchat/application/DispatchAgentChatHandlerTest.kt` | api, core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `agentchat/application/FailStaleAgentChatTurnsServiceIT.kt` | api, core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentchat/application/FailStaleAgentChatTurnsServiceTest.kt` | api, core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `agentchat/application/GetAgentChatMessagesServiceIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentchat/application/GetAgentChatsServiceIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentchat/application/ScopeAccessHandlerIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentchat/application/ScopeRefResolverTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `agentchat/application/SendAgentChatMessageServiceTest.kt` | api, core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `agentchat/application/SettleAgentChatTurnHandlerIT.kt` | api, core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentchat/application/SettleAgentChatTurnHandlerTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `agentchat/application/StaleTurnsTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `agentchat/application/StartAgentChatTurnHandlerIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentchat/application/StartAgentChatTurnHandlerTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `agentchat/application/ToolApprovalGateTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `agentchat/application/ToolApprovalResolutionHandlerIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentchat/application/ToolApprovalResolutionHandlerTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `agentchat/application/ToolApprovalsIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentchat/application/ToolApprovalsTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `agentchat/application/TurnFramesTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `agentchat/application/TurnObservationTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `agentchat/application/TurnRowsTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `agentchat/application/TurnSettleDecisionsTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `agentchat/application/dto/StreamFrameTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `agentchat/application/dto/ToolCredentialsResultTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `agentchat/domain/AgentChatMessageTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `agentchat/domain/AgentChatTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `agentchat/domain/AgentChatTurnStatusTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `agentchat/domain/ScopeMarkersTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `agentchat/domain/ToolApprovalTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `agentchat/infra/AgentChatExecutorConfigTest.kt` | api | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `agentchat/infra/ai/AgentChatAiClientIT.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentchat/infra/ai/AgentChatCircuitBreakerIT.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentchat/infra/persistence/AgentChatPersistenceBehaviorIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentchat/infra/persistence/AgentChatTurnRepositoryIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentchat/infra/redis/AgentChatStreamReaderIT.kt` | api | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentchat/infra/redis/AgentChatStreamWriterIT.kt` | api | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentchat/presentation/api/AgentChatControllerApiTest.kt` | api, core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentchat/presentation/api/AgentChatControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentchat/presentation/api/AgentChatStreamPumpTest.kt` | api, core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `agentchat/presentation/api/AgentChatTurnEventsControllerApiTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentchat/presentation/api/AgentChatTurnEventsControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentcontext/application/GetInternalNoteContextServiceIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentcontext/application/GetInternalTranscriptSegmentsServiceIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentcontext/application/GetInternalTranscriptUpdatesServiceIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentcontext/application/GetInternalWorkspaceNotesServiceIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentcontext/infra/persistence/InternalTranscriptSyncQueryDaoImplIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentcontext/presentation/api/InternalAgentContextControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentcontext/presentation/api/InternalTranscriptSyncControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentdelegation/application/AgentTranscriptSpeakerTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `agentdelegation/application/ApproveAgentOAuthConsentServiceIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentdelegation/application/CleanupAgentOAuthStorageServiceIT.kt` | api, core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentdelegation/application/CreateAgentDelegationServiceIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentdelegation/application/DenyAgentOAuthConsentServiceIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentdelegation/application/GetAgentDelegationUsagesServiceIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentdelegation/application/GetAgentDelegationsServiceIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentdelegation/application/GetAgentOAuthConsentServiceIT.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentdelegation/application/ResolveAgentDelegationHandlerIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentdelegation/application/RevokeAgentDelegationServiceIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentdelegation/application/RevokeAgentDelegationsOnMembershipEndedIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentdelegation/domain/AgentDelegationTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `agentdelegation/infra/oauth/AgentOAuthStorageIT.kt` | api | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentdelegation/presentation/api/AgentDelegationControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentdelegation/presentation/api/AgentOAuthConsentControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentdelegation/presentation/mcp/AgentTokenAuthenticationFilterIT.kt` | api, core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentdelegation/presentation/mcp/AgentTokenAuthenticationFilterTest.kt` | api, core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `agentdelegation/presentation/mcp/McpToolsIT.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentdelegation/presentation/mcp/MeetingToolsIT.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentdelegation/presentation/mcp/ProjectKnowledgeToolsApiTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentdelegation/presentation/mcp/ScreenToolsIT.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentdelegation/presentation/oauth/AgentOAuthAuthorizationServerIT.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `agentdelegation/presentation/oauth/AgentOAuthClientRulesTest.kt` | api | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `agentdelegation/presentation/oauth/AgentOAuthDisabledTest.kt` | api | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `agentdelegation/presentation/oauth/AgentOAuthTokenFlowIT.kt` | api, core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `analysis/application/AnalysisCandidateLedgerSnapshotFactoryTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `analysis/application/AssigneeHandlerIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `analysis/application/CaptureMeetingAnalysisRequestHandlerTest.kt` | api, core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `analysis/application/CreateMeetingReviewHandlerIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `analysis/application/EndMeetingServiceIT.kt` | core | 남김 | Spring 통합 기반 클래스 또는 실제 소켓 통합 — 조립 모듈 |
| `analysis/application/EndMeetingServiceSealIT.kt` | core | 남김 | Spring 통합 기반 클래스 또는 실제 소켓 통합 — 조립 모듈 |
| `analysis/application/FlowLadderTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `analysis/application/GetLatestAnalysisServiceIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `analysis/application/GetMeetingAnalysisRequestBodyServiceTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `analysis/application/MeetingAnalysisRequestedDispatcherTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `analysis/application/MeetingAnalysisSourceMatchHandlerTest.kt` | api, core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `analysis/application/MeetingReviewIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `analysis/application/MeetingReviewSuggestionHandlerIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `analysis/application/MeetingReviewSuggestionHandlerTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `analysis/application/MeetingReviewSummaryFactoryTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `analysis/application/ReadMeetingAnalysisFlowHandlerIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `analysis/application/ReadMeetingAnalysisFlowHandlerTest.kt` | api, core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `analysis/application/ReadMeetingAnalysisSourceHandlerIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `analysis/application/ReceiveMeetingAnalysisCallbackServiceIT.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `analysis/application/RecordExpiredAnalysisRequestsHandlerIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `analysis/application/ReplacementTargetHandlerIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `analysis/application/RequestMeetingAnalysisHandlerIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `analysis/application/RequestMeetingAnalysisOnMeetingSettledTest.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `analysis/application/RequestMeetingAnalysisServiceIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `analysis/application/SettleTimedOutMeetingAudioHandlerIT.kt` | core | 남김 | Spring 통합 기반 클래스 또는 실제 소켓 통합 — 조립 모듈 |
| `analysis/domain/MeetingAnalysisRequestIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `analysis/infra/MeetingAnalysisLifecycleLogTest.kt` | api | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `analysis/infra/ai/MeetingAnalysisPayloadFactoryTest.kt` | api, core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `analysis/infra/ai/MeetingAnalysisRequestReaderTest.kt` | api | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `analysis/infra/persistence/AnalysisJobQueryDaoIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `analysis/infra/persistence/MeetingAnalysisRequestRepositoryImplIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `analysis/infra/persistence/MeetingAnalysisSourceQueryDaoIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `analysis/infra/persistence/MeetingReviewPersistenceBehaviorIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `analysis/presentation/api/AnalysisControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `analysis/presentation/api/InternalMeetingAnalysisControllerApiTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `analysis/presentation/api/InternalMeetingAnalysisControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `analysis/presentation/api/MeetingAnalysisCallbackControllerApiTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `analysis/presentation/api/MeetingAnalysisCallbackControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `analysis/presentation/api/MeetingAnalysisCallbackReaderTest.kt` | api, core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `analysis/presentation/api/MeetingAnalysisExchangeApiTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `analysis/presentation/api/MeetingAnalysisResultBoundaryApiTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `analysis/presentation/api/MeetingReviewControllerApiTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `analysis/presentation/api/MeetingReviewControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `auth/application/DesktopAuthExpiryTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `auth/application/DesktopAuthHandlerIT.kt` | api, core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `auth/application/GetAuthSessionServiceTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `auth/application/LogoutServiceTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `auth/application/OAuth2LoginServiceIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `auth/application/OAuth2LoginServiceTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `auth/application/ProvisionGoogleUserHandlerTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `auth/application/RefreshTokensServiceTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `auth/domain/SessionTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `auth/infra/DesktopLoginAdmissionIT.kt` | api, core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `auth/infra/persistence/AccountRepositoryIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `auth/presentation/api/AuthControllerApiTest.kt` | api, core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `auth/presentation/api/AuthControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `auth/presentation/api/AuthSessionApiTest.kt` | api, core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `auth/presentation/api/DesktopAuthControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `auth/presentation/api/DesktopLoginAdmissionTest.kt` | api, core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `auth/presentation/api/security/DesktopBrowserAuthHandlerTest.kt` | api, core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `common/infra/http/OutboundCallMetricsIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `common/infra/http/OutboundHttpClientFactoryTest.kt` | core | 남김 | 실행 클래스패스(Apache 클라이언트)를 전제 — 조립 모듈 |
| `common/infra/http/OutboundHttpLoggingInterceptorTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `common/infra/http/OutboundHttpLoggingWiringIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `common/infra/resilience/OutboundCircuitBreakerIT.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `common/infra/scheduling/SchedulingConfigTest.kt` | core, src/main | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `common/presentation/api/BaseExceptionMappingTest.kt` | 여러 모듈·설정·계약 | 남김 | 경로·설정·계약 파일을 읽는 테스트 — 조립 모듈(계약은 I36·I37) |
| `common/presentation/api/ClientIpTest.kt` | api | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `common/presentation/api/GlobalExceptionHandlerApiTest.kt` | api | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `common/presentation/api/GlobalExceptionHandlerDisconnectTest.kt` | api | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `common/presentation/api/GlobalExceptionHandlerIT.kt` | api | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `common/presentation/api/GlobalExceptionHandlerLevelTest.kt` | api, core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `common/presentation/api/ValidationErrorDetailsTest.kt` | api | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `common/presentation/api/logging/MdcRequestFilterTest.kt` | api | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `common/presentation/api/security/ActuatorChainProfileTest.kt` | api | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `common/presentation/api/security/CookieBearerTokenResolverTest.kt` | api, core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `common/presentation/api/security/InternalTokenAuthenticationFilterIT.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `common/presentation/api/security/oauth2/ConcurrentOAuthFlowTest.kt` | api, core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `common/presentation/api/security/oauth2/HttpCookieOAuth2AuthorizationRequestRepositoryTest.kt` | api | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `common/presentation/api/security/oauth2/OAuth2AuthenticationFailureHandlerLogTest.kt` | api, core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `common/presentation/api/security/oauth2/OAuth2AuthenticationSuccessHandlerTest.kt` | api, core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `common/presentation/api/security/oauth2/OAuth2LoginHttpClientConfigIT.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `common/presentation/api/validation/NormalizedNotBlankTest.kt` | api, core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `config/ApplicationYamlTest.kt` | 여러 모듈·설정·계약 | 남김 | 경로·설정·계약 파일을 읽는 테스트 — 조립 모듈(계약은 I36·I37) |
| `config/ContextInventoryIT.kt` | 여러 모듈·설정·계약 | 남김 | 경로·설정·계약 파일을 읽는 테스트 — 조립 모듈(계약은 I36·I37) |
| `config/DbConstraintNameIT.kt` | 여러 모듈·설정·계약 | 남김 | 경로·설정·계약 파일을 읽는 테스트 — 조립 모듈(계약은 I36·I37) |
| `config/DrainSignalIT.kt` | 여러 모듈·설정·계약 | 남김 | 경로·설정·계약 파일을 읽는 테스트 — 조립 모듈(계약은 I36·I37) |
| `config/HealthProbeGroupTest.kt` | 여러 모듈·설정·계약 | 남김 | 경로·설정·계약 파일을 읽는 테스트 — 조립 모듈(계약은 I36·I37) |
| `config/IndexCoverageIT.kt` | 여러 모듈·설정·계약 | 남김 | 경로·설정·계약 파일을 읽는 테스트 — 조립 모듈(계약은 I36·I37) |
| `config/ShutdownListenerOrderTest.kt` | 여러 모듈·설정·계약 | 남김 | 경로·설정·계약 파일을 읽는 테스트 — 조립 모듈(계약은 I36·I37) |
| `diarization/application/AssembleDiarizationJobServiceDeferTest.kt` | api, core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `diarization/application/AssembleDiarizationJobServiceFailureTest.kt` | api, core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `diarization/application/AssembleDiarizationJobServiceIT.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `diarization/application/AssemblyFailureTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `diarization/application/AssignNoteSpeakerServiceIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `diarization/application/AssignNoteSpeakerServiceTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `diarization/application/AssignSegmentSpeakerServiceIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `diarization/application/AssignSegmentSpeakerServiceTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `diarization/application/CreateDiarizationJobOnMeetingEndIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `diarization/application/DiarizationAssemblyDrainerTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `diarization/application/DiarizationAssemblyKickTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `diarization/application/DiarizationAssemblyKickTransactionTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `diarization/application/DiarizationJobStateHandlerIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `diarization/application/DiarizationViewHandlerIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `diarization/application/DiarizationViewHandlerTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `diarization/application/MapSpeakersToSegmentsHandlerIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `diarization/application/MergedAudioAssemblerTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `diarization/application/ReceiveDiarizationResultHandlerIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `diarization/application/RecoverStaleDiarizationJobsServiceIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `diarization/domain/DiarizationJobInterruptTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `diarization/domain/DiarizationJobRawResultTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `diarization/domain/MergePlanTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `diarization/domain/SpeakerLabelTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `diarization/domain/SpeakerOverlapTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `diarization/infra/DiarizationPropertiesTest.kt` | api, core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `diarization/infra/ffmpeg/FlacEncoderIT.kt` | api | 남김 | Spring 통합 기반 클래스 또는 실제 소켓 통합 — 조립 모듈 |
| `diarization/infra/persistence/DiarizationJobJpaRepositoryIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `diarization/infra/persistence/DiarizationJobPersistenceBehaviorIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `diarization/infra/pyannote/PyannoteWebhookVerifierTest.kt` | api | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `diarization/presentation/api/PyannoteWebhookControllerApiTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `diarization/presentation/api/SpeakerControllerApiTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `diarization/presentation/api/SpeakerControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `diarization/presentation/api/dto/AssignSpeakersRequestTest.kt` | api | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `diarization/presentation/scheduler/DiarizationSchedulerTest.kt` | api, core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `integration/application/CompleteToolConnectionServiceIT.kt` | api, core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `integration/application/DisconnectToolServiceIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `integration/application/GetToolAccessTokenHandlerIT.kt` | api, core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `integration/application/GetToolConnectionsServiceIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `integration/application/PersistToolConnectionHandlerIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `integration/application/RevokeToolConnectionsOnMembershipEndedIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `integration/domain/ToolConnectionTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `integration/infra/OAuthStateCodecTest.kt` | api, core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `integration/infra/OAuthTokenClientIT.kt` | api, core | 남김 | Spring 통합 기반 클래스 또는 실제 소켓 통합 — 조립 모듈 |
| `integration/infra/TokenEncryptorTest.kt` | api | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `integration/presentation/api/ConcurrentIntegrationFlowTest.kt` | api, core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `integration/presentation/api/DesktopIntegrationCallbackTest.kt` | api, core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `integration/presentation/api/IntegrationCallbackApiTest.kt` | api, core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `integration/presentation/api/IntegrationControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `integration/presentation/api/IntegrationControllerLogTest.kt` | api, core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `note/application/CreateNoteGuestParticipantServiceIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `note/application/CreateNoteServiceTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `note/application/DeleteNoteServiceIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `note/application/DeleteNoteServiceTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `note/application/NoteAccessHandlerTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `note/application/NoteAudioPurgeDispatcherTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `note/application/NoteDeletedDispatcherTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `note/application/ReplaceNoteGuestParticipantsServiceIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `note/application/ReplaceNoteParticipantsServiceIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `note/application/ReplaceNoteParticipantsServiceTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `note/application/UpdateNoteAgendaServiceIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `note/domain/NoteEndBlockTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `note/domain/NoteTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `note/domain/ParticipantReplacementTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `note/infra/persistence/NoteDeleteCascadeIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `note/infra/persistence/NoteQueryDaoIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `note/infra/persistence/NoteRepositoryIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `note/presentation/api/NoteAgendaControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `note/presentation/api/NoteControllerApiTest.kt` | api, core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `note/presentation/api/NoteControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `note/presentation/api/NoteGuestParticipantControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `note/presentation/api/NoteParticipantControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `note/presentation/ws/NoteTopicEventCoverageTest.kt` | realtime | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `note/presentation/ws/NoteTopicEventListenerFailureTest.kt` | core, realtime | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `note/presentation/ws/NoteTopicEventListenerTest.kt` | api, core, realtime | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `note/presentation/ws/NoteTopicMessageWireFixtureTest.kt` | core, realtime | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `note/presentation/ws/NoteTopicMetricsIT.kt` | realtime | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `note/presentation/ws/NoteTopicMetricsTest.kt` | realtime | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `note/presentation/ws/NoteTopicRelayIT.kt` | realtime | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `note/presentation/ws/NoteTopicSubscriptionInterceptorApiTest.kt` | realtime | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `note/presentation/ws/NoteTopicSubscriptionInterceptorTest.kt` | core, realtime | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `note/presentation/ws/NoteTopicWebSocketDocsTest.kt` | core, realtime | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `note/presentation/ws/dto/NoteTopicMessageSerdeTest.kt` | realtime | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `notification/application/GetNotificationsServiceIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `notification/application/MarkNotificationReadServiceIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `notification/domain/NotificationTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `notification/presentation/api/NotificationControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `outbox/application/OutboxCommitKickIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `outbox/application/PublishOutboxHandlerTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `outbox/infra/OutboxKickExecutorConfigTest.kt` | api | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `outbox/infra/persistence/OutboxEventRepositoryIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `outbox/infra/persistence/OutboxPersistenceBehaviorIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `outbox/infra/sqs/SqsRoundTripIT.kt` | api, core | 남김 | Spring 통합 기반 클래스 또는 실제 소켓 통합 — 조립 모듈 |
| `outbox/infra/sqs/SqsSendTimeoutConfigIT.kt` | api | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `outbox/infra/sqs/SqsSendTimeoutTest.kt` | api, core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `outbox/presentation/consumer/SqsMessageListenerTest.kt` | api, core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `project/application/ApplyLateMeetingRelationsHandlerIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `project/application/ApproveMeetingReviewServiceIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `project/application/ApproveMeetingReviewServiceTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `project/application/CaptureProjectSummaryRequestServiceIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `project/application/CaptureProjectSummaryRequestServiceTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `project/application/DeleteProjectServiceIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `project/application/DeleteProjectServiceTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `project/application/GetKnowledgeSourcesServiceIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `project/application/GetProjectAnalysisRequestBodyServiceTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `project/application/GetProjectKnowledgeChangesServiceIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `project/application/MeetingApprovalStorageIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `project/application/ProjectAnalysisRequestedDispatcherTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `project/application/ReadProjectKnowledgeServiceIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `project/application/ReceiveProjectSummaryCallbackServiceIT.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `project/application/RequestProjectSummaryHandlerIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `project/application/RequestProjectSummaryOnKnowledgeChangedTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `project/application/UpdateProjectServiceTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `project/application/UpdateProjectTaskServiceIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `project/application/UpdateProjectTaskServiceTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `project/domain/ProjectConceptSummaryTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `project/domain/ProjectTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `project/infra/ProjectAnalysisLifecycleLogTest.kt` | api | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `project/infra/persistence/ProjectQueryDaoIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `project/infra/persistence/ProjectRepositoryIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `project/infra/persistence/ProjectTaskQueryDaoIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `project/presentation/api/ApproveMeetingReviewControllerApiTest.kt` | api, core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `project/presentation/api/ApproveMeetingReviewControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `project/presentation/api/InternalProjectAnalysisControllerApiTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `project/presentation/api/InternalProjectAnalysisControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `project/presentation/api/ProjectAnalysisCallbackControllerApiTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `project/presentation/api/ProjectAnalysisCallbackControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `project/presentation/api/ProjectControllerApiTest.kt` | api, core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `project/presentation/api/ProjectControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `project/presentation/api/ProjectKnowledgeControllerApiTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `project/presentation/api/ProjectKnowledgeControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `project/presentation/api/ProjectSummaryCallbackReaderTest.kt` | api, core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `project/presentation/api/ProjectTaskControllerApiTest.kt` | api | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `project/presentation/api/ProjectTaskControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `project/presentation/api/dto/ProjectSummaryResultRequestTest.kt` | api, core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `proposal/application/AppendRelationEventsServiceIT.kt` | core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `proposal/application/ApplyTranscriptAnalysisRunServiceIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `proposal/application/ProposalReadModelIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `proposal/application/PublishTranscriptAnalysisRunServiceIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `proposal/application/TranscriptAnalysisApplyValidationTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `proposal/domain/ProposalContentTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `proposal/domain/RelationKeyTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `proposal/presentation/api/InternalProposalChangeControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `proposal/presentation/api/InternalRelationEventControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `proposal/presentation/api/InternalTranscriptAnalysisControllerApiTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `proposal/presentation/api/InternalTranscriptAnalysisControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `proposal/presentation/api/NoteRelationControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `proposal/presentation/api/ProposalControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `proposal/presentation/api/dto/AppendRelationEventsRequestTest.kt` | api, core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `proposal/presentation/scheduler/TranscriptAnalysisPublishSchedulerIT.kt` | api, core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `proposal/presentation/scheduler/TranscriptAnalysisPublishSchedulerLogTest.kt` | api, core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `support/AbstractApiTest.kt` | 여러 모듈·설정·계약 | 남김 | 경로·설정·계약 파일을 읽는 테스트 — 조립 모듈(계약은 I36·I37) |
| `support/AbstractIntegrationTest.kt` | 여러 모듈·설정·계약 | 남김 | 경로·설정·계약 파일을 읽는 테스트 — 조립 모듈(계약은 I36·I37) |
| `support/BoundaryRuleTest.kt` | 여러 모듈·설정·계약 | 남김 | 경로·설정·계약 파일을 읽는 테스트 — 조립 모듈(계약은 I36·I37) |
| `support/CommonOwnershipRuleTest.kt` | 여러 모듈·설정·계약 | 남김 | 경로·설정·계약 파일을 읽는 테스트 — 조립 모듈(계약은 I36·I37) |
| `support/CoreEntityOpenTest.kt` | 여러 모듈·설정·계약 | 남김 | 경로·설정·계약 파일을 읽는 테스트 — 조립 모듈(계약은 I36·I37) |
| `support/EventListenerTimingBaselineTest.kt` | 여러 모듈·설정·계약 | 남김 | 경로·설정·계약 파일을 읽는 테스트 — 조립 모듈(계약은 I36·I37) |
| `support/ModuleBoundaryRuleTest.kt` | 여러 모듈·설정·계약 | 남김 | 경로·설정·계약 파일을 읽는 테스트 — 조립 모듈(계약은 I36·I37) |
| `support/PackageLayoutTest.kt` | 여러 모듈·설정·계약 | 남김 | 경로·설정·계약 파일을 읽는 테스트 — 조립 모듈(계약은 I36·I37) |
| `support/RepoLayoutTest.kt` | 여러 모듈·설정·계약 | 남김 | 경로·설정·계약 파일을 읽는 테스트 — 조립 모듈(계약은 I36·I37) |
| `support/acceptance/AbstractAcceptanceTest.kt` | 여러 모듈·설정·계약 | 남김 | 경로·설정·계약 파일을 읽는 테스트 — 조립 모듈(계약은 I36·I37) |
| `support/concurrent/RunConcurrentlyTest.kt` | 여러 모듈·설정·계약 | 남김 | 경로·설정·계약 파일을 읽는 테스트 — 조립 모듈(계약은 I36·I37) |
| `support/docs/AbstractDocsTest.kt` | 여러 모듈·설정·계약 | 남김 | 경로·설정·계약 파일을 읽는 테스트 — 조립 모듈(계약은 I36·I37) |
| `support/docs/AbstractWebTest.kt` | 여러 모듈·설정·계약 | 남김 | 경로·설정·계약 파일을 읽는 테스트 — 조립 모듈(계약은 I36·I37) |
| `support/docs/ExposedEnumContractTest.kt` | 여러 모듈·설정·계약 | 남김 | 경로·설정·계약 파일을 읽는 테스트 — 조립 모듈(계약은 I36·I37) |
| `support/docs/OpenApi3NormalizerCandidateLedgerTest.kt` | 여러 모듈·설정·계약 | 남김 | 경로·설정·계약 파일을 읽는 테스트 — 조립 모듈(계약은 I36·I37) |
| `support/docs/OpenApi3NormalizerContractGuardsTest.kt` | 여러 모듈·설정·계약 | 남김 | 경로·설정·계약 파일을 읽는 테스트 — 조립 모듈(계약은 I36·I37) |
| `support/docs/OpenApi3NormalizerDescriptorMetadataTest.kt` | 여러 모듈·설정·계약 | 남김 | 경로·설정·계약 파일을 읽는 테스트 — 조립 모듈(계약은 I36·I37) |
| `support/docs/OpenApi3NormalizerErrorEnvelopeTest.kt` | 여러 모듈·설정·계약 | 남김 | 경로·설정·계약 파일을 읽는 테스트 — 조립 모듈(계약은 I36·I37) |
| `support/docs/OpenApi3NormalizerOperationSecurityTest.kt` | 여러 모듈·설정·계약 | 남김 | 경로·설정·계약 파일을 읽는 테스트 — 조립 모듈(계약은 I36·I37) |
| `support/docs/asyncapi/AsyncApiContractTest.kt` | 여러 모듈·설정·계약 | 남김 | 경로·설정·계약 파일을 읽는 테스트 — 조립 모듈(계약은 I36·I37) |
| `support/docs/asyncapi/AsyncApiMessageCoverageTest.kt` | 여러 모듈·설정·계약 | 남김 | 경로·설정·계약 파일을 읽는 테스트 — 조립 모듈(계약은 I36·I37) |
| `transcription/application/AudioIngestHandlerTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `transcription/application/ChunkRouterTest.kt` | core, realtime | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `transcription/application/CloseStaleTranscriptionSessionsServiceIT.kt` | core, persistence, realtime | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `transcription/application/CloseStaleTranscriptionSessionsServiceTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `transcription/application/HandoverReceiverTest.kt` | core, realtime | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `transcription/application/HandoverSenderTest.kt` | core, realtime | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `transcription/application/InterruptOpenTranscriptionSessionHandlerTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `transcription/application/LateUtterancePolicyTest.kt` | core, realtime | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `transcription/application/OpenSessionTakeoverTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `transcription/application/PersistTranscriptSegmentHandlerIT.kt` | core, persistence, realtime | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `transcription/application/SettleTimedOutMeetingAudioHandlerTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `transcription/application/SonioxBranchTest.kt` | core, realtime | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `transcription/application/StartTranscriptionSessionServiceIT.kt` | core, persistence, realtime | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `transcription/application/StartTranscriptionSessionServiceTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `transcription/application/TranscriptGapRecorderIT.kt` | core, persistence, realtime | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `transcription/application/TranscriptGapRecorderTest.kt` | core, realtime | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `transcription/application/TranscriptionMetricsTest.kt` | core, realtime | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `transcription/application/TranscriptionSessionLifecycleHandlerIT.kt` | core, persistence, realtime | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `transcription/application/TranscriptionSessionLifecycleHandlerTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `transcription/application/TranscriptionStreamHandlerDrainTest.kt` | core, realtime | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `transcription/application/TranscriptionStreamHandlerHandoverTest.kt` | core, realtime | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `transcription/application/TranscriptionStreamHandlerMeetingAxisTest.kt` | core, realtime | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `transcription/application/TranscriptionStreamHandlerMetricsTest.kt` | core, realtime | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `transcription/application/TranscriptionStreamHandlerReattachTest.kt` | core, realtime | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `transcription/application/TranscriptionStreamHandlerTest.kt` | core, realtime | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `transcription/application/TranscriptionWaitsTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `transcription/application/UtteranceWriterTest.kt` | core, realtime | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `transcription/domain/AudioGapsTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `transcription/domain/AudioObjectTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `transcription/domain/HandoverSpliceTest.kt` | core, realtime | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `transcription/domain/MeetingAxisTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `transcription/domain/SessionAudioBufferTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `transcription/domain/TranscriptGapsTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `transcription/domain/TranscriptSegmentTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `transcription/domain/TranscriptTokenTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `transcription/domain/TranscriptionSessionAttachmentTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `transcription/domain/TranscriptionSessionTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `transcription/domain/UtteranceAccumulatorTest.kt` | core, realtime | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `transcription/infra/ecs/EcsTaskMetadataClientIT.kt` | realtime | 남김 | Spring 통합 기반 클래스 또는 실제 소켓 통합 — 조립 모듈 |
| `transcription/infra/persistence/TranscriptQueryDaoIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `transcription/infra/persistence/TranscriptionPersistenceBehaviorIT.kt` | core, persistence, realtime | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `transcription/infra/persistence/TranscriptionSessionRepositoryIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `transcription/infra/s3/S3AudioObjectStoreIT.kt` | infra | 남김 | Spring 통합 기반 클래스 또는 실제 소켓 통합 — 조립 모듈 |
| `transcription/infra/soniox/SonioxConfigMessageSnapshotTest.kt` | core, realtime | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `transcription/infra/soniox/SonioxRealtimeMessageCodecTest.kt` | core, realtime | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `transcription/infra/soniox/SonioxRealtimeTranscriptionClientIT.kt` | core, realtime | 남김 | Spring 통합 기반 클래스 또는 실제 소켓 통합 — 조립 모듈 |
| `transcription/presentation/api/TranscriptControllerApiTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `transcription/presentation/api/TranscriptControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `transcription/presentation/api/TranscriptionSessionControllerApiTest.kt` | api, core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `transcription/presentation/api/TranscriptionSessionControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `transcription/presentation/scheduler/AudioStoreWarmupTest.kt` | api, core, realtime | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `transcription/presentation/scheduler/SettleTimedOutMeetingAudioSchedulerTest.kt` | api, core, realtime | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `transcription/presentation/scheduler/TranscriptionDrainSchedulerTest.kt` | api, core, realtime | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `transcription/presentation/ws/TranscriptionSocketRegistryTest.kt` | realtime | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `transcription/presentation/ws/TranscriptionStompConfigTest.kt` | core, realtime | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `transcription/presentation/ws/TranscriptionStompControllerApiTest.kt` | core, persistence, realtime | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `transcription/presentation/ws/TranscriptionStompControllerTest.kt` | core, realtime | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `transcription/presentation/ws/TranscriptionWebSocketDocsTest.kt` | realtime | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `user/infra/persistence/UserDaoIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `user/infra/persistence/UserRepositoryImplIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `user/presentation/api/UserControllerApiTest.kt` | api, core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `user/presentation/api/UserControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `workspace/application/AcceptWorkspaceInvitationByTokenServiceIT.kt` | api, core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `workspace/application/AcceptWorkspaceInvitationServiceIT.kt` | api, core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `workspace/application/CancelWorkspaceInvitationServiceIT.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `workspace/application/CreateWorkspaceInvitationServiceIT.kt` | api, core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `workspace/application/CreateWorkspaceServiceIT.kt` | api, core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `workspace/application/DeclineWorkspaceInvitationServiceIT.kt` | api, core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `workspace/application/DeleteWorkspaceGuestServiceIT.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `workspace/application/GetWorkspaceServiceTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `workspace/application/InvitationEmailConsumerIT.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `workspace/application/InvitationEmailDispatcherTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `workspace/application/InvitationTokenCodecTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `workspace/application/LinkWorkspaceGuestServiceIT.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `workspace/application/WorkspaceGuestLinkHandlerTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `workspace/application/WorkspaceMemberChangeHandlerTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `workspace/application/WorkspaceMemberChangeIT.kt` | api, core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `workspace/application/WorkspaceMemberConcurrencyIT.kt` | api, core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `workspace/domain/WorkspaceGuestTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `workspace/domain/WorkspaceInvitationTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `workspace/domain/WorkspaceTest.kt` | core | **이동** | Spring 없는 단위, 대상·의존이 core 안 |
| `workspace/infra/InvitationRateLimitPropertiesTest.kt` | core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `workspace/infra/email/InvitationEmailContentTest.kt` | api, core | 남김 | 대상 또는 의존이 api·realtime·infra·루트 main 에 있음 — 해당 이동 이슈 몫 |
| `workspace/infra/persistence/WorkspaceInvitationQueryDaoImplIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `workspace/infra/persistence/WorkspaceMemberQueryDaoImplIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `workspace/infra/persistence/WorkspaceQueryDaoIT.kt` | core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `workspace/presentation/api/WorkspaceControllerApiTest.kt` | api, core, persistence | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `workspace/presentation/api/WorkspaceControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `workspace/presentation/api/WorkspaceGuestControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `workspace/presentation/api/WorkspaceInvitationControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |
| `workspace/presentation/api/WorkspaceMemberControllerDocsTest.kt` | api, core | 남김 | Spring 컨텍스트(Abstract*Test·@Import 등) — 조립 모듈 |

## 설계와 달라진 것

- 이슈에 없던 지원 코드 이동(`MeterCapture`·`LogCapture`·`StackLogCapture`·`ManualExecutor`)이 있다. 옮긴 테스트가 쓰고 조립 모듈 테스트도 쓰기 때문이다. 복사본을 두지 않았다
- `inventory.sh`·`test-results.sh` 수정은 이슈의 (4) 지시이다. inventory 쪽은 테스트가 모듈로 흩어지면 반드시 필요하다

## 남은 위험과 충돌 가능 파일

- 충돌 가능: `docs/issues/APP-944-…/test-results.sh`·`inventory.sh`(APP-965·968 도 같은 수정을 할 수 있다 — 같은 줄이면 한쪽을 채택), `core/build.gradle.kts`(끝에 `dependencies` 블록 추가), `harness/rules/testing.md`(새 절), `AGENTS.md` 경로 표
- 테스트 JVM 이 모듈마다 뜨므로 모듈 테스트를 `--tests` 로 일부만 돌리면 그 모듈 결과만 덮어쓴다. 기준선 대조는 전체 build 직후에 한다
- `common/presentation`·`config` 등 경로를 읽는 테스트는 조립에 남겼다
