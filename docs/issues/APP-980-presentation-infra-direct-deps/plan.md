# APP-980 presentation 의 infra 직접 의존 정리 (I19)

이슈 정본: docs repo PRO-57 `I19`. 모듈 경계를 넘는 것만 끊고, 같은 모듈에 남는 것은 코드를 바꾸지 않고 허용 목록에 표시한다.

## 분류표 (착수 때 허용 목록 22줄)

판정: `docs/architecture.md` 의 api·realtime 소속 표 + `realtime-owned.txt`. api 만 쓰는 `infra` 파일은 api 로 간다(I28).

| presentation 파일 | import 대상 | 최종 소속 | 처리 |
|---|---|---|---|
| AgentChatStreamPump | agentchat.infra.redis.AgentChatStreamReader | 외부 어댑터(Redis 구현) | 이미 있던 `AgentChatStreamReadPort` 로 교체, 줄 삭제 |
| MeetingAnalysisCallbackReader | analysis.infra.ai.MeetingAnalysisResponseReader | 외부 어댑터(ai) | 이미 있던 `MeetingAnalysisResponseReadPort` 로 교체, 줄 삭제 |
| MeetingAnalysisCallbackReader | common.infra.ai.{heymoaAiReader,receivedAiResult,storedAiResult} | 공용 계층 | `shared/infra/ai` 로 이동(`git mv`), 줄 삭제 |
| ProjectAnalysisCallbackReader | project.infra.ai.ProjectAnalysisResponseReader | 외부 어댑터(ai) | 새 포트 `ProjectAnalysisResponseReadPort`(application), 줄 삭제 |
| ProjectAnalysisCallbackReader | project.infra.ai.dto.ProjectAnalysisReceiptPayload | 외부 어댑터 DTO | `project/application/dto` 로 이동(분석의 `MeetingAnalysisReceiptPayload` 와 같은 자리), 줄 삭제 |
| ProjectAnalysisCallbackReader | common.infra.ai.{heymoaAiReader,receivedAiResult} | 공용 계층 | 위와 같음, 줄 삭제 |
| AgentChatTurnEventsController | AgentChatExecutorConfig.AGENT_CHAT_SUBSCRIPTION_EXECUTOR | api | 같은-모듈-내(api) |
| McpSecurityConfig, AgentOAuthSecurityConfig, SerializedAuthorizationCodeProvider, SerializedRefreshTokenProvider | agentdelegation.infra.oauth.{AgentOAuthEndpoints,AgentOAuthTokenGenerator,DigestOAuth2AuthorizationStore} | api (MCP·OAuth) | 같은-모듈-내(api) |
| DesktopAuthController | auth.infra.DesktopLoginAdmission | api (사용처가 컨트롤러뿐인 Redis 허용 제어) | 같은-모듈-내(api) |
| PyannoteWebhookController | diarization.infra.pyannote.PyannoteWebhookVerifier | api | 같은-모듈-내(api) |
| OutboxPublishScheduler | outbox.infra.OutboxSchedulerConfig.OUTBOX_SCHEDULER | api (아웃박스 발행 스케줄러) | 같은-모듈-내(api) |
| TranscriptAnalysisPublishScheduler | proposal.infra.TranscriptAnalysisPublishProperties | api (분석 발행 스케줄러가 유일한 소비자) | 같은-모듈-내(api) |
| TranscriptionDrainScheduler | transcription.infra.ecs.EcsTaskMetadataClient | realtime (둘 다 realtime-owned) | 같은-모듈-내(realtime) |
| TranscriptionLeaseScheduler | TranscriptionLeaseSchedulerConfig.LEASE_SCHEDULER | realtime (둘 다 realtime-owned) | 같은-모듈-내(realtime) |

결과: 22줄 중 9줄 삭제(Pump 1·분석 4·프로젝트 4), 13줄에 표시(api 11·realtime 2).

## 변경

- `AgentChatStreamPump` 가 `AgentChatStreamReadPort` 를 받는다(생성자 두 곳). 빈은 하나(`AgentChatStreamReader`)라 주입 결과 동일.
- `MeetingAnalysisCallbackReader` 가 `MeetingAnalysisResponseReadPort` 를 받는다.
- `ProjectAnalysisResponseReadPort` 신설, `ProjectAnalysisResponseReader` 가 구현. `ProjectAnalysisReceiptPayload` 는 package 줄만 바뀐 이동.
- `common/infra/ai/{AiResultReading,HeymoaAiJson}.kt` → `shared/infra/ai/`(package·import 줄만). `common-ownership.txt` 의 두 줄 삭제(common 밖으로 나갔다).
- `ModuleBoundaryRuleTest`: 남은 항목이 `같은-모듈-내(<소속>)` 표시를 갖고, 표시한 소속이 `realtime-owned.txt`(파일·대상 모두)와 맞는지 확인하는 `it` 하나 추가. 단언을 바꾼 기존 테스트는 없다.
- `harness/rules/architecture.md` 한 문장 갱신.

## 판단

- 로거를 선언한 클래스는 옮기지 않았다(옮긴 것은 로거 없는 파일뿐).
- 빈 이름·`@ConfigurationProperties` 접두는 그대로(`heymoaAiReader` 등은 확장 함수라 빈이 아니다).
- 포트 교체 뒤 구현 클래스를 직접 부르는 테스트(`MeetingAnalysisCallbackReaderTest` 등)는 구현을 포트 자리에 넘기므로 그대로 컴파일된다.

## 증거

- `./gradlew spotlessCheck build` 통과.
- `contract.sh build` + `compare baseline/contract.sha256`: 계약 산출물 차이 없음(openapi3 `2f7b0792…`, asyncapi `56b8892c…`).
- 기준선(`baseline/*`)은 APP-944 시점이라 이미 병합된 선행 이슈(APP-966·APP-957 등)의 차이가 `test-results`(감소 10건은 지표 테스트 클래스 개명, 추가 121건), `listeners`(초대 알림 리스너·`@Order`), `inventory`(설정 빈 이동·리스너 +1)로 나온다. 이 이슈가 만든 차이는 없다: 이 이슈의 변경은 빈·리스너·테스트 이름을 바꾸지 않고 새 테스트 `it` 하나만 더한다.

## 남은 위험·충돌 가능 파일

- APP-973(I60, 커널 이동)과 `presentation-infra-imports.txt`·`realtime-owned.txt`·`architecture.md`(rules)가 겹칠 수 있다. 목록 줄 충돌은 양쪽이 지운 줄을 모두 지우는 쪽이 정답이다.
- I20 이 `common.infra.ai` 를 건드리면 같은 `import` 줄(`MeetingAnalysisCallbackReader`·`ProjectAnalysisCallbackReader`·두 `*ResponseReader`·`*RequestReader`)과 `common-ownership.txt` 가 겹친다.
