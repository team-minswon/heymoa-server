# application 의 외부 클라이언트 직접 의존 끊기 — 구현 기록

- 이슈: APP-977 (PRO-57-I51). 브랜치 `feat/app-977/application-external-client-deps`
- 하는 일: application 이 `<도메인>.infra` 의 외부 호출·저장소 구현 클래스를 직접 import 하던 자리를 **포트 인터페이스**로 바꾼다. 구현 클래스는 이름·패키지·동작을 그대로 두고 포트를 구현(상속)만 한다.

## 대상 목록과 크기 (착수 시점)

`rg -P -l '^import com[.]heymoa[.](?!common|shared)[a-z]+[.]infra[.](?![A-Za-z0-9_.]*(Properties|EXECUTOR|SCHEDULER|Metrics|LifecycleLog))' src/main/kotlin/com/heymoa/*/application` (APP-974 가 Properties 를 `shared.infra` 로 옮겼으므로 `shared` 도 제외) 결과 application 파일 25개.

| 도메인 | 파일 수 | 대상 클래스 → 포트 |
|---|---|---|
| agentchat | 7 | `AgentChatAiClient` → `AgentChatAiPort`, `AgentChatStreamReader` → `AgentChatStreamReadPort`, `AgentChatStreamWriter` → `AgentChatStreamWritePort` |
| analysis | 4 | `MeetingAnalysisPayloadFactory` → `MeetingAnalysisPayloadPort`, `MeetingAnalysisRequestReader` → `MeetingAnalysisRequestReadPort`, `MeetingAnalysisResponseReader` → `MeetingAnalysisResponseReadPort` |
| integration | 5 | `OAuthTokenClient` → `OAuthTokenPort`, `TokenEncryptor` → `TokenEncryptionPort`, `OAuthStateCodec` → `OAuthStatePort` |
| diarization | 3 | `PyannoteApi`(HTTP 인터페이스) → `DiarizationProviderPort` |
| project | 2 | `ProjectSummaryRequestWriter`·`Reader` → `ProjectSummaryRequestWritePort`·`ReadPort` |
| auth | 1 | `DesktopAuthFlowJpaRepository` → `DesktopAuthExpiredFlowPort` (적체 두 조회만) |
| proposal | 1 | `PostgresAdvisoryRelayLease` → `RelayLeasePort` |
| transcription | 3 | **제외** — `TranscriptionStreamHandler`·`SonioxBranch`·`TranscriptionAttachment` 는 `realtime-owned.txt` 소속(음성 인식·ECS 클라이언트). realtime 안에서 함께 이동 |

처리 대상 22개 파일(전사 3개 제외). 40개 미만이고 파일마다 import 한두 줄과 생성자 타입만 바뀌는 기계적 변경이라 **이슈를 쪼개지 않고 한 PR 로 끝냈다**(ai 계열 7+4+2 과 나머지 사이에 공유하는 새 타입이 없어 쪼갤 이유가 없었다).

## 포트 이름·위치 규칙 (한 번에 정함)

architecture.md 「application 은 외부 클라이언트·저장소 구현을 직접 부르지 않습니다」 절에 반영했다.

- 위치: **그것을 쓰는 도메인의 `application` 패키지**(`DesktopConnectionPort` 와 같은 자리). 이슈 초안은 `shared/application` 을 말했으나 포트 시그니처가 도메인 DTO(`ProjectKnowledgeSnapshot`·`MeetingAnalysisSource` 등)를 쓰고 `shared` 는 도메인을 import 할 수 없다. 모듈 구조에서도 `core` 가 소유하는 계층은 도메인별 `application` 이다(③ 설계와 달라진 것).
- 이름: `역할 + Port`. 읽기·쓰기가 다른 클래스면 `ReadPort`/`WritePort`.
- 구현: 기존 위치·이름 유지, `: XxxPort` 와 `override` 만 더함.
- 시그니처에 나오는 infra DTO 는 소유 도메인 `application/dto` 로 `git mv`(package 줄만 변경).

## 변경 목록

- 새 포트 12개(위 표). 구현 클래스 11개에 `: Port`·`override` 추가.
- `git mv`: `TokenResponse`·`OAuthState`(integration), `AgentChatMessageApiRequest`·`ResumeApprovalApiRequest`(agentchat), `PyannoteDto.kt`(diarization: `DiarizeApiRequest`·`DiarizeApiResponse`·`DiarizationApiResult`), `MeetingAnalysisReceiptPayload`(analysis) → 각 `application/dto`. JSON 직렬화는 클래스 이름이 아니라 필드 이름이라 계약 불변. presentation 이 쓰던 두 타입의 import 도 고쳤다.
- `AgentChatStreamReader.DEFAULT_COUNT`·`MeetingAnalysisPayloadFactory` 의 디폴트 인자(`stage`)는 포트로 올렸다(`AgentChatStreamReadPort.DEFAULT_COUNT`, 같은 값 200 / `LEGACY`). 구현의 `override` 는 디폴트를 다시 쓰지 않는다.
- `PyannoteApi` 는 `HttpServiceProxyFactory` 프록시라 포트를 상속하고 `@PostExchange`·`@GetExchange`·`@CircuitBreaker` 는 `override` 에 그대로 둔다. `DesktopAuthFlowJpaRepository` 도 같은 방식(`@Query` 유지).
- `presentation-infra-imports.txt`: 해소된 2줄 삭제(`MeetingAnalysisReceiptPayload`, `DiarizationApiResult` — 이제 application 타입이다). 새 줄 없음.
- `architecture.md` 에 위 규칙 절 추가.
- 새 테스트 없음, 기존 테스트의 단언 변경 없음(옮긴 타입의 import 줄만).

## 판단

1. 로거를 선언한 클래스는 옮기지 않았다. `AgentChatStreamReader` 는 로거를 가지지만 제자리에서 인터페이스만 구현한다.
2. 외부 호출 경계 로그(`OutboundHttpLoggingInterceptor` 시작·응답 줄)·예외·재시도·`@CircuitBreaker` 는 구현 안에 있어 건드리지 않았다.
3. 전사 런타임 3개 파일은 남긴다(완료 기준의 `rg` 에 이 3개만 남는 것이 의도).
4. `ModuleBoundaryRuleTest` 는 아직 조립 모듈의 application→같은 도메인 infra import 를 보지 않으므로 허용 목록 변화는 위 2줄뿐이다.

## 충돌 가능 파일

- APP-952(분석 콜백 처리): `ReceiveMeetingAnalysisCallbackService`, `ReadMeetingAnalysisFlowHandler`, `CaptureMeetingAnalysisRequestHandler`, `MeetingAnalysisSourceMatchHandler` 의 import·생성자 줄, `MeetingAnalysisResponseReader`, `MeetingAnalysisReceiptPayload`(이동됨).
- APP-972(지표·로그 보조): `AgentChatStreamReader`·`CleanupDesktopAuthService`·`FailStaleAgentChatTurnsService` 등 import 블록.
- `presentation-infra-imports.txt`(형제 이슈가 같은 파일의 다른 줄을 지움), `architecture.md`(절 하나 추가).
