# 영속 분리 7 — 에이전트 대화 · 위임 · 맥락 — 구현 기록

- 이슈: APP-999 (PRO-57-I44, 선행 I39 = APP-978·I07). 정본: docs `projects/PRO-57-…/docs/issues/PRO-57-I44-persistence-split-agent.md`
- 규약은 APP-949·976·978·983·985 가 정한 그대로 따른다(`AuditableJpaEntity`·`XxxEntity`·`from`/`toDomain`/`reflect`·변경 감지 → 명시 `save`·`@QueryProjection` 은 persistence `Row`). 스키마·마이그레이션·API 변경 없음
- 이 묶음의 엔티티는 `rg -l '^@(Entity|Converter)([(]|$)' -g '**/com/heymoa/agentchat/**' -g '**/com/heymoa/agentdelegation/**'` 의 **여덟 엔티티 + 컨버터 하나**다. `@Embeddable` 은 없다. `agentcontext` 는 엔티티가 없고 `@QueryProjection` 투영 넷만 대상이다

## 변경 목록 (엔티티 대응표 — 전 `core` ↔ 후)

| 전 (`core`) | 후 도메인 모델 (`core`, JPA 모름) | 후 엔티티 (`persistence`) | 테이블 |
|---|---|---|---|
| `agentchat/domain/AgentChat` | `AgentChat` (`create`·`restore`, `updateTitle`·`titleFromFirstQuestion`) | `AgentChatEntity` (`from`·`reflect`·`toDomain`) | `agent_chats` |
| `agentchat/domain/AgentChatMessage` | `AgentChatMessage` (`createUser`·`createThinking`·`createAssistant`·`createTool`·`restore`) | `AgentChatMessageEntity` (`from`·`toDomain`, `scope`·`refs` JSON 열) | `agent_chat_messages` |
| `agentchat/domain/AgentChatTurn` | `AgentChatTurn` (`start`·`restore`, 읽기 전용) | `AgentChatTurnEntity` (`from`·`toDomain`, `reflect` 없음) | `agent_chat_turns` |
| `agentchat/domain/ToolApproval` | `ToolApproval` (`create`·`restore`, `resolve`·`isResolved`) | `ToolApprovalEntity` (`from`·`reflect`·`toDomain`) | `agent_chat_approvals` |
| `agentchat/domain/TurnFailureCodeConverter` (`@Converter`) | — (`TurnFailureCode` enum 은 도메인에 그대로) | `TurnFailureCodeConverter` (`git mv`, 패키지·import 만) | `agent_chat_turns.failure_code` |
| `agentdelegation/domain/AgentDelegation` | `AgentDelegation` (`create`·`restore`, `status`·`isActive`·`revoke`·`touch`) | `AgentDelegationEntity` (`from`·`reflect`·`toDomain`) | `agent_delegations` |
| `agentdelegation/domain/AgentCredential` | `AgentCredential` (`personalToken`·`oauth`·`restore`) | `AgentCredentialEntity` (`from`·`toDomain`) | `agent_credentials` |
| `agentdelegation/domain/AgentDelegationUsage` | `AgentDelegationUsage` (평범한 클래스, `id` 는 끝 인자 기본 null) | `AgentDelegationUsageEntity` (감사 기반 없음) | `agent_delegation_usages` |
| `agentdelegation/domain/AgentOAuthRegistrationAttempt` | `AgentOAuthRegistrationAttempt` (평범한 클래스) | `AgentOAuthRegistrationAttemptEntity` (감사 기반 없음) | `agent_oauth_registration_attempts` |

- 열 선언(`@Column` 길이·nullable·updatable·`columnDefinition`·`@Enumerated`·`@Convert`·`@JdbcTypeCode`)은 원본 그대로 옮겨 `ddl-auto: validate` 를 통과한다. 엔티티 클래스 이름은 `…Entity` 이고 JPA 엔티티 이름도 같다
- 열거형(`AgentChatTurnStatus`·`ToolApprovalStatus`·`AgentChatMessageRole`·`TurnFailureCode`·`AgentCredentialKind`·`AgentDelegationStatus`·`AgentDelegationRevokeReason`·`AgentDelegationUsageOutcome`)과 값 타입 `ScopeRef` 는 도메인에 그대로 둔다
- 로거를 선언한 클래스는 옮기지 않았다(옮긴 것은 컨버터 하나, 로거 없음)
- 쿼리 Q 타입: `QAgentChat`·`QAgentChatTurn`·`QAgentChatMessage`·`QAgentDelegation`·`QAgentCredential`·`QAgentDelegationUsage` → `…Entity`. 바뀐 범위는 이 묶음의 Dao 셋(`AgentChatQueryDaoImpl`·`AgentChatMessageQueryDaoImpl`·`AgentDelegationQueryDaoImpl`)뿐이다. 다른 도메인의 Dao 는 이 Q 타입을 쓰지 않는다(`rg` 로 확인)
- JPQL 의 엔티티 이름: `AgentChatJpaRepository.touch`, `AgentChatTurnJpaRepository` 의 `findForUpdate`·`settleIfLive`·`settleTimeoutIfCurrent`·`recordHeartbeatToken`·`resumeFromApproval`·`backToApproval`, `ToolApprovalJpaRepository` 의 `claimForResolution`·`releaseClaim`, `AgentDelegationJpaRepository` 의 잠금 조회 셋, `AgentOAuthRegistrationAttemptJpaRepository.deleteByAttemptedAtBefore`. 네이티브 `insertIfAbsent` 는 그대로(조건부 INSERT 는 영속 모듈에 유지). **조건부 UPDATE 의 `clearAutomatically`·`flushAutomatically` 설정은 한 글자도 안 바꿨다**
- 열거형을 가리키는 JPQL 리터럴(`com.heymoa.agentchat.domain.AgentChatTurnStatus.FAILED` 등)은 열거형이 도메인에 남아 그대로다. 이미 적용된 Flyway SQL 은 건드리지 않았다

## 조회 투영

| 전 (`core` `@QueryProjection`) | 후 |
|---|---|
| `AgentChatMessageProjection` (포트 반환) | 어노테이션 없는 일반 DTO + `persistence` 의 `AgentChatMessageRow`(`@QueryProjection`, `toProjection()`) |
| `ScopeTitleProjection` (포트 반환) | 일반 DTO + `ScopeTitleRow` |
| `AgentChatRow`·`RunningTurnRow` (Dao 안에서만) | `core` 에서 지우고 `persistence` 의 `AgentChatRow.kt` 로 옮김 |
| `AgentDelegationProjection`·`AgentDelegationUsageProjection`·`AgentMeeting` (포트 반환) | 일반 DTO + `AgentDelegationRow`·`AgentDelegationUsageRow`·`AgentMeetingRow` |
| `InternalWorkspaceNoteProjection`·`InternalNoteHeaderProjection` (agentcontext 포트) | 일반 DTO + `InternalWorkspaceNoteRow`·`InternalNoteHeaderRow` |
| `InternalTranscriptSegmentProjection`·`InternalTranscriptUpdateProjection` (agentcontext 포트) | 일반 DTO + `InternalTranscriptSegmentRow`·`InternalTranscriptUpdateRow` |

Dao 구현이 `Row.toProjection()` 으로 옮겨 돌려준다. 쿼리 본문(조인·정렬·커서)은 한 줄도 안 바꿨다. 메시지 투영의 JSONB 경로 캐스트(`asRefs`)는 `AgentChatMessageQueryDaoImpl` 에 그대로 있다.

## 변경 감지 의존 지점 목록 (이 묶음) — 전부 명시 `save`

| 위치 | 전 | 후 |
|---|---|---|
| `AgentChatTurnCreationHandler.create` | `chat.titleFromFirstQuestion(message)` 가 커밋 때 변경 감지(조건부 `touch` 의 `flushAutomatically` 가 먼저 내보냈다) | `titleFromFirstQuestion` 뒤, `touch` **앞**에서 `agentChatRepository.save(chat)` — `touch` 의 flush 가 제목을 내보내는 순서가 그대로다 |
| `ToolApprovals.resolve` | `approval.resolve(decision, now)` 만, 커밋 때 변경 감지 | `resolve` 뒤 `toolApprovalRepository.save(approval)`(포트에 `save` 신설). 정산과 한 트랜잭션이라 커밋 시점이 같다 |
| `ResolveAgentDelegationHandler.markUsed` | `delegation.touch(now)` 만(행 잠금 후) | `touch` 뒤 `delegationRepository.save(delegation)`. 잠근 인스턴스를 같은 트랜잭션의 `save` 가 갱신해 잠금이 그대로다 |
| `RevokeAgentDelegationService.invoke` | `delegation.revoke(USER, …)` 만 | `revoke` 뒤 `save` |
| `RevokeAgentDelegationsOnMembershipEnded.on` (**동기 리스너**) | 멤버 행을 지운 트랜잭션·워크스페이스 락 안에서 `revoke` 만 | 각 위임의 `revoke` 뒤 `save` — 리스너가 도는 시점·트랜잭션은 그대로다(`listeners.sh` 목록 동일) |
| `AgentOAuthRefreshHandler.onStaleRefreshToken` | `findByIdForUpdate(...)?.revoke(REFRESH_TOKEN_REUSED, now)` 만 | `revoke` 뒤 `save`. 이미 회수됐으면 처음 사유를 두는 도메인 규칙은 그대로 |

**변경 감지가 아니라서 그대로인 곳.** 턴·메시지·자격·사용·등록 시도는 넣기만 하고 바뀌지 않는다. 턴의 확정·재개·생존 token·승인 claim 은 전부 조건부 UPDATE(영속 모듈)라 모델을 거치지 않는다. `Create/ApproveAgent…ConsentService` 는 새 행 `save` 라 원래 명시였다. `GetAgentChats`·`GetAgentChatMessages` 등 읽기 경로는 변경 감지에 기대지 않는다.

모델은 영속 컨텍스트에 안 붙어 있으므로 **`save` 를 빼면 조용히 반영되지 않는다.** 위 목록이 이 묶음의 전부이고, `StartAgentChatTurnHandlerIT`(제목)·`ToolApprovalsIT`·`SettleAgentChatTurnHandlerIT`(승인 확정)·`ResolveAgentDelegationHandlerIT`·`RevokeAgentDelegationServiceIT`·`RevokeAgentDelegationsOnMembershipEndedIT`·`AgentOAuthTokenFlowIT`(회수·재사용)·`AgentTokenAuthenticationFilterIT`(사용·만료 밀기)가 반영 여부를 본다.

## `save` 반환값을 쓰는 지점

- `CreateAgentChatService`: `AgentChatResult.from(save(AgentChat.create(…)))` — 반환값의 `id`·`createdAt` 을 쓴다(기존 그대로)
- `AgentChatTurnCreationHandler.create`: `turnRepository.save(AgentChatTurn.start(…))` 반환값의 `id` 를 질문 행·반환값에 쓴다(기존 그대로, IDENTITY 아님 — `@Tsid` 가 persist 에서 채운다)
- `CreateAgentDelegationService`: 위임 `save` 반환값의 `id`·`createdAt`, 자격 `save` 반환값의 `kind`·`tokenHint` 로 `AgentDelegationResult.from(...)` 을 만든다
- `ApproveAgentOAuthConsentService`: 위임 `save` 반환값의 `id` 로 자격을 만들고, 자격 `save` 반환값은 버린다
- 반환값을 버리는 곳: 질문·답변·생각·도구 메시지(`AppendAgentChatMessageHandler`), `AgentChatTurnCreationHandler` 의 제목 `save`, `ToolApprovals.resolve`, 위임 갱신 넷(`markUsed`·회수 셋), `AgentDelegationUsageHandler.record`, `AgentOAuthRegistrationLimitHandler.tryAcquire`. 갱신 `save` 의 반환값은 flush 전 엔티티에서 옮기므로 `updatedAt` 이 옛 값일 수 있어 아무도 안 쓴다
- **저장 뒤 그 인스턴스를 읽던 테스트 준비 코드**: 없다. 넘긴 인스턴스의 `id`·감사 시각을 저장 뒤에 읽던 곳이 없다(전에도 `Fixtures.agentChat`·`oauthDelegation` 은 반환값을 돌려줬다)

## 테스트 준비 코드 변경 (단언 변경 0)

- 테스트 지원(`persistence/src/testFixtures`)에 `AgentChatStore`·`AgentChatMessageStore`·`ToolApprovalStore`·`AgentDelegationStore` 를 더했다. 모델은 JPA 를 모르므로 Spring Data 저장소(엔티티를 받는다)를 직접 부르던 준비·확인 코드를 이 Store 로 바꿨다. 메서드 이름은 옛 저장소와 같다(`saveAndFlush`·`findByIdOrNull`·`findAll`·`count`·`deleteById`·`flush`)
- 바뀐 테스트 파일(전부 생성자 인자 타입·변수 이름·import 뿐): `agentchat` 의 `AgentChatControllerApiTest`·`AgentChatPersistenceBehaviorIT`·`AgentChatTurnRepositoryIT`·`AgentChatTurnConcurrencyIT`·`CreateAgentChatServiceIT`·`FailStaleAgentChatTurnsServiceIT`·`GetAgentChatMessagesServiceIT`·`SettleAgentChatTurnHandlerIT`·`StartAgentChatTurnHandlerIT`·`ToolApprovalResolutionHandlerIT`·`ToolApprovalsIT`, `agentdelegation` 의 `ApproveAgentOAuthConsentServiceIT`·`CleanupAgentOAuthStorageServiceIT`·`CreateAgentDelegationServiceIT`·`DenyAgentOAuthConsentServiceIT`·`ResolveAgentDelegationHandlerIT`·`RevokeAgentDelegationServiceIT`·`RevokeAgentDelegationsOnMembershipEndedIT`·`AgentTokenAuthenticationFilterIT`·`AgentOAuthTokenFlowIT`, 그리고 `NoteDeleteCascadeIT`(대화·승인 Store)
- `Fixtures`: 대화는 `AgentChatStore`, 위임·자격은 포트(`AgentDelegationRepository`·`AgentCredentialRepository`)로 저장한다
- 단위 시험 `ToolApprovalsTest`(core): 「대기 시간을 잰다」 케이스가 `AuditableEntity.createdAt` 을 리플렉션으로 밀던 것을 `ToolApproval.restore(…, createdAt)` 로 만든 모델로 바꿨고, 확정 뒤 부르는 `repository.save` 를 스텁했다. **단언은 그대로다**
- 기존 시험의 이름 변경·삭제 0. 단언을 바꾼 곳 0

## 새 시험 (새 Spring 컨텍스트 없음, 12건)

- `AgentChatRepositoryIT` 6건: 대화 저장 시 id·감사 시각 채움·넘긴 모델 불변 / 바꾼 제목은 `save` 해야 반영 / 질문 범위는 제목을 떼고 저장되어 되읽힘 / 턴 저장 시 실행 중·생존 값 비어 있음 / 승인은 `resolve` 뒤 `save` 해야 반영 / 도구 메시지 필드·근거 되읽기
- `AgentDelegationRepositoryIT` 6건: 위임 저장 시 id·감사 시각 채움 / 회수는 `save` 해야 반영·처음 사유 유지 / 사용 기록은 만료를 밀고 `save` 해야 반영(잠금 읽기 + 저장) / 자격 되읽기 / 사용 내역 창 개수·가장 오래된 것 / 등록 시도 개수·정리

## 증거

| 기준 | 결과 |
|---|---|
| I07 의 채팅 턴 동작 테스트가 단언을 바꾸지 않고 이전 전후 통과 | `AgentChatPersistenceBehaviorIT` 5건·`AgentChatTurnRepositoryIT` 11건 통과. 바뀐 줄은 Store 타입·import 뿐(위) |
| 공용 계층에 이 묶음의 JPA 매핑 선언이 없다 | `rg -l '^@(Entity\|Embeddable\|Converter\|MappedSuperclass)' core/src/main/kotlin/com/heymoa/agentchat core/src/main/kotlin/com/heymoa/agentdelegation` 결과 **비어 있음**(`agentcontext` 포함해도 비어 있음). 영속 모듈에 일대일 대응(위 표). 예외 없음 |
| 컨텍스트 기동·JPQL 검증 | 전체 `clean spotlessCheck build` 통과(3분 30초, rebase 후). 통합 컨텍스트가 `…Entity` JPQL·`ddl-auto: validate` 를 기동 때 검증 |
| 마이그레이션 변경 | 0개 |
| 계약 해시 | `contract.sh build` 후 기준(`base-contract.sha256`)과 맞댐: **차이 없음** (`openapi3.yml 2f7b0792…`, `asyncapi.yml 56b8892c…`) |
| 리스너 처리 시점 | `listeners.sh gen` 결과를 기준(`base-listeners.txt`)과 `diff`: **차이 없음**(66줄) |
| 인벤토리 | 기준(`base-inventory.txt`)과 맞댐: 빠진 것 0. 이 이슈가 늘린 것은 테스트 지원 빈 4개뿐(`agentChatStore`·`agentChatMessageStore`·`toolApprovalStore`·`agentDelegationStore`). 나머지 늘어난 것은 선행 이슈 몫(`noteStore`·`transcript*Store`·`workspaceStore`·`workspaceMemberStore`·`userStore`·`invitationPendingHandler`·`meetingReviewItemJpaRepository` 관련 3줄). `rest`·`scheduled`·`event-listeners` 등은 같다 |
| 테스트 목록 | 기준 `base-tests.txt` 3024건 대비 지금 **3054건, 실패 0**. 이 이슈가 더한 것은 위 12건뿐이고 지우거나 이름을 바꾼 것은 0. 기준에서 사라진 3건은 선행 이슈의 개명이다(`MeetingReviewPersistenceBehaviorIT` 1 = APP-983, `TranscriptionPersistenceBehaviorIT` 2 = APP-978). 나머지 늘어난 것은 선행 이슈 몫(`ProposalRepositoryIT`·`MeetingAnalysisRequestRepositoryImplIT`·`NoteRepositoryIT` 등) |

## 허용 목록 변화

- `src/test/resources/boundary/entity-declarations.txt`: **8줄 삭제**(`agentchat/domain/AgentChat`·`AgentChatMessage`·`AgentChatTurn`·`ToolApproval`, `agentdelegation/domain/AgentCredential`·`AgentDelegation`·`AgentDelegationUsage`·`AgentOAuthRegistrationAttempt`), 추가 0. `TurnFailureCodeConverter` 는 `@Converter` 라 이 목록에 원래 없었다
- `backward-imports.txt`·`common-ownership.txt`·`core-infra-imports.txt`·`presentation-infra-imports.txt`·`realtime-*.txt`: 변화 없음(agentchat/agentdelegation 줄은 `presentation-infra-imports.txt` 의 컨트롤러·보안 설정 줄뿐이고 이 이슈와 무관)

## 설계와 달라진 것

- **이슈 본문은 「agentcontext 는 엔티티가 없어 투영 타입만」 이라고 했고 그대로 했다.** 이슈가 말하지 않은 것: 포트가 돌려주는 `AgentMeeting`(agentdelegation)도 `@QueryProjection` 이라 같은 규약으로 `AgentMeetingRow` 로 가렸다(`AgentMeetingQueryDao` 는 agentdelegation 의 Dao)
- **저장 전 감사 시각은 `null` 이 아니라 `Instant.EPOCH`** 이다(APP-983 의 분석 요청과 같은 예외). 턴의 `updatedAt` 을 읽는 워치독(`FailStaleAgentChatTurnsService`)·`DispatchAgentChatHandler`·정산이 널 처리 없이 전과 같은 코드로 읽고, 응답 DTO(`AgentChatResult.createdAt`)가 `Instant` 라서다. `save` 가 돌려준 모델에는 실제 시각이 찬다
- `ToolApprovalRepository` 에 `save` 를 신설했다(전에는 최초 INSERT 만 있었고 확정은 변경 감지였다). 이슈가 말한 「네이티브 삽입은 영속 모듈에 유지」는 그대로이고 `save` 는 이미 있는 행의 확정 값만 반영한다
- `restore` 가 `init` 의 검증을 다시 지난다(`AgentChatMessage` 의 역할·도구 필드 조합, `ToolApproval` 의 도구 이름). 저장 경로가 이미 같은 검증을 지난 행이라 걸릴 일이 없다(APP-985 와 같은 판단). **`V31` 이전 행처럼 옛 검증으로 들어간 행이 있으면 읽기가 터진다** — 아래 남은 위험

## 범위 판단

- agentcontext 의 투영 넷은 이슈 본문이 말한 범위다. 노트 쪽 Q 타입(`QNoteEntity`)·프로젝트(`QProject`)·분석(`QAnalysisJobEntity`·`QMeetingReviewEntity`)은 이미 선행 이슈가 바꿨거나 I42 몫이라 손대지 않았다
- `QWorkspace` import 는 APP-997 이 같은 Dao(`AgentDelegationQueryDaoImpl`) 안에서 `QWorkspaceEntity` 별칭으로 바꿔 두어, rebase 에서 import 블록만 합쳤다

## 남은 위험 · 충돌 가능 파일

- **`save` 누락은 컴파일이 못 잡는다.** 위 목록(여섯 곳)이 이 묶음의 전부다. 새로 대화·위임·승인을 바꾸는 서비스를 더하는 쪽은 **바꾼 뒤 `save`, 조건부 UPDATE·동기 리스너가 읽으면 그 앞**을 지켜야 한다
- `ToolApprovalRepository.save` 와 `AgentDelegationRepository.save` 는 행이 없으면 `requireNotNull` 로 실패한다(승인은 `insertIfAbsent` 가, 위임은 id 없는 `save` 가 먼저 행을 만든다)
- 같은 승인의 모델을 `claimForResolution`(조건부 UPDATE, 영속 컨텍스트 clear)과 `resolve`+`save` 사이에 쥐고 있으면 `save` 가 옛 `status` 를 되쓸 수 있다. 지금 흐름은 정산 트랜잭션 안에서 읽고 바로 확정해 사이에 claim 이 끼지 않는다(전에도 변경 감지가 같은 값을 썼다)
- `restore` 의 `init` 재검증: 운영 DB 에 옛 코드가 넣은 행(예: 비어 있는 메시지 내용, 도구 이름 100자 초과)이 있으면 읽을 때 `IllegalArgumentException` 이 난다. 이 레포는 그런 행을 만드는 경로가 없고 `V31`·`V33` 도 컬럼만 더했다고 읽히지만 **운영 데이터는 확인하지 않았다**
- **충돌 가능 파일** (APP-948 I45 diarization·outbox 와):
  - `harness/rules/architecture.md`: 「엔티티는 스스로를 지킵니다」 첫 문장(가른 애그리거트 목록)과 규약 뒤에 이 이슈가 더한 문단(`개인 에이전트 대화와 외부 에이전트 위임`). 첫 문장은 같은 줄이라 합치기만 하면 된다
  - `src/test/resources/boundary/entity-declarations.txt`: 서로 다른 줄을 지운 충돌은 둘 다 지운 것이 정답이다
  - `persistence/src/testFixtures/.../Fixtures.kt`: import 몇 줄(`AgentChatJpaRepository` 삭제·`AgentCredentialRepository`/`AgentDelegationRepository` 추가·`AgentDelegation…JpaRepository` 삭제), 생성자 인자 세 줄, `agentChat`·`oauthDelegation` 본문. 인접 줄을 APP-948 이 고치면 합치면 된다
  - 다른 도메인 Dao 가 agentchat/agentdelegation 의 Q 타입을 import 하는 곳은 없다(`rg` 로 확인)
  - 테스트: 이 이슈가 건드린 `agentchat`·`agentdelegation` 테스트 파일의 생성자 인자는 APP-997 이 같은 줄 옆(`WorkspaceMemberStore`)을 고쳐 rebase 에서 한 번 충돌했다 — 둘 다 살리면 된다
