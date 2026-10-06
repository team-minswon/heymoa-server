# 회의 뒤 분석 요약 먼저 받기 — 구현 순서

- 이슈: [APP-921](https://linear.app/minswon/issue/APP-921)
- spec: docs `origin/docs/app-921/summary-first-analysis:projects/PRO-48-명제-관계-온톨로지-재정립/spec/APP-921/spec.md` @ `945cb1a`
- 짝: APP-922(heymoa-ai) spec `origin/docs/app-922/summary-first-analysis` @ `38e9eb4`
- 프로젝트 브랜치: `pro-48/명제-관계-온톨로지-재정립` ← `dev`(이 이슈가 만듦)
- APP 브랜치: `feat/app-921/summary-first-analysis` ← `pro-48/명제-관계-온톨로지-재정립`
- 병합: APP → PRO 는 squash(`merge-worktree.sh`), PRO → `dev` 는 rebase. 마지막 관문과 heymoa-ai 짝 검사를 통과한 뒤
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | 어긋나는 곳은 spec 이 의도한 변경뿐이다. `openapi3-ai.yml`(owner heymoa-ai)의 `MeetingAnalysisCallback.status` 는 지금 `const: TERMINAL`, `MeetingRegionBody` 에 PENDING 본문 없음, `MeetingAnalysisRegion` 설명에 SUMMARY ↔ RELATIONS 의존 — spec §3 · §4 가 바꾼다. web 계약은 `MeetingReviewSummaryResponse` 칸 삭제가 있으나 heymoa-web `origin/dev` 의 `lib/notes/review/topics.ts` · `graph-model.ts` 가 읽지 않는 칸만이다(직접 확인). `MeetingAnalysisFlowStatus` 값은 그대로라 `ExposedEnumContractTest` 는 깨지지 않고, `MeetingAnalysisRegion` 에 `ITEM_ENRICHMENT` 가 늘어 그 고정은 의도대로 바뀐다 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | spec 은 시간 숫자를 옮겨 적지 않고 heymoa-ai 보드를 가리킨다. 서버가 잰 것은 마이그레이션 대상 행 수 하나 — 로컬 운영 덤프 `moa-dump18/srv604` 에서 `meeting_analysis_requests` 32 · `project_task_revisions` 78 · `knowledge_relations` 118 |
| 경계 | 영향받는 호출자 · 마이그레이션 · 테스트 더블을 모두 확인했나 | `findLatestByNoteId` 호출자 11곳(아래 표), 콜백 원문을 읽는 `MeetingAnalysisCallbackReader`(summary · relations · overview), 흐름 판정 `FlowLadder` · `ReadMeetingAnalysisFlowHandler`, 노트 토픽 발행 `NoteTopicEventListener` · `NoteTopicMessage`, 지식 관계 `reason` 소비자(`ProjectKnowledgeResponse` · `ProjectKnowledgeTools` · `ProjectAnalysisProjectInput`), 관련 테스트 약 70개(이름은 단계마다) |
| 되돌리기 | 복구 비용은 얼마인가 | 마이그레이션은 칼럼 · 표 추가와 `knowledge_relations.reason` 필수 해제뿐이라 코드 revert 로 돌아간다. 비용이 남는 곳은 둘 — RUNNING 원문을 가진 진행 중 요청(되돌리기 전 플래그를 끄고 상한만큼 기다림), 확정으로 저장된 `reason` 없는 지식 관계(되돌려도 그대로) |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | 넷 다 이 이슈를 막지 않는다. 다듬기 관계 보충 · 요약 병목은 heymoa-ai(APP-922 · APP-603), 프로젝트 대비 사용 빈도는 운영 집계, 관계 이유 · 근거 재도입은 APP-607 · APP-753 뒤로 사용자가 정했다 |

## 건드리는 것

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `analysis/domain/MeetingAnalysisRegion` | `RELATIONS` · `EVALUATION` · `SUMMARY` | `ITEM_ENRICHMENT` 추가 |
| `analysis/domain/MeetingAnalysisRequest` | `callbackBody` 한 번 저장(`check`), 거절은 원문 없을 때만 | `requestedRegions` 칼럼, 누적 교체(`replaceCallback`), 거절이 원문을 남김 |
| `analysis/application/MeetingAnalysisRequestRepository` + `infra/persistence/…Impl` · `JpaRepository` | `findLatestByNoteId` | `findLatestByNoteIdRequesting(noteId, region)` 추가. 옛 메서드는 "아무 요청"이 필요한 곳(계기 · 재요청)에만 남김 |
| `AddMeetingReviewItemService` · `GetMeetingReviewSummaryService` · `MeetingReviewSuggestionHandler` · `ReadMeetingAnalysisFlowHandler` · `ReceiveMeetingAnalysisCallbackService` · `GetMeetingAnalysisRequestBodyService` · `project/ReadMeetingApprovalBasisHandler` · `agentcontext/GetInternalNoteContextService` | 최신 요청 하나의 원문 | 영역을 요청한 최신 요청 |
| `analysis/infra/ai/MeetingAnalysisPayloadFactory` | 늘 전 영역 · 화자 칸 · 죽은 칸 다섯 | 인자로 영역 · 모양 판. 판 2 는 `schemaVersion: 2`, 죽은 칸 없음, A 는 화자 비움 |
| `analysis/infra/ai/MeetingAnalysisRequestReader` | 요청 원문에서 범위 읽기 | 판 2 원문도 읽음 |
| `analysis/infra/ai/dto/MeetingAnalysisReceiptPayload` | 봉투 하나 | 옛 봉투(판 없음)와 새 봉투(판 2: 되풀이 칸 없음, `RUNNING`)를 판으로 가름 |
| `analysis/presentation/api/MeetingAnalysisCallbackReader` | `NOT_TERMINAL` · 교차 규칙 둘, 옛 DTO 셋 | 판으로 DTO 를 고름. 새 DTO: 요약 `sections`, 프로젝트 대비만의 RELATIONS, `ITEM_ENRICHMENT`. 교차 규칙 삭제 |
| `analysis/presentation/api/dto/` (신규) `MeetingSummaryV2Request` · `MeetingPriorLinksRequest` · `MeetingItemEnrichmentRequest` | (신규) | 판 2 결과 DTO. 이름의 `V2` 는 옛 DTO 와 나란히 있는 동안만 쓴다 |
| `analysis/application/MeetingAnalysisSourceMatchHandler` | 영수증의 requestId · note · project · regions 대조 | 판 2 는 요청 행 값으로만 검사, 옛 봉투만 대조 |
| `analysis/application/ReceiveMeetingAnalysisCallbackService` | TERMINAL 하나 저장, RELATIONS 성공 때 검토본 | 누적 교체 · 409 · 204 판정, 첫 저장 때 검토본, 커밋 뒤 이벤트 |
| `analysis/application/CreateMeetingReviewHandler` | RELATIONS assignments 로 1판 담당 | 판 2 는 담당 없이 생성(담당은 제안) |
| `analysis/application/MeetingReviewSummaryFactory` · `dto/MeetingReviewSummary` · `presentation/api/dto/MeetingReviewSummaryResponse` | 옛 묶음 조립, `outline` · `signals` 등 | 판으로 조립 둘, 응답에서 web 미사용 칸 삭제, 주제 관계는 출처(원장 · 원문)에서 |
| `analysis/application/MeetingReviewSuggestionHandler` · `dto/MeetingReviewSuggestions` · `MeetingReviewResponse` | 대체 · 할 일 변경 제안 | `ITEM_ENRICHMENT` 담당 · 기한 제안 추가 |
| `analysis/application/FlowLadder` · `ReadMeetingAnalysisFlowHandler` · `presentation/api/dto/MeetingAnalysisFlowResponse` | 화자 분리 단계 포함 사다리, `{noteId, status}` | spec §5 사다리, 응답에 `regions[]` |
| `analysis/application/RequestMeetingAnalysisHandler` · `RequestMeetingAnalysisOnMeetingSettled` · `CaptureMeetingAnalysisRequestHandler` · `RequestMeetingAnalysisService` | 화자 분리까지 기다리는 자동 요청 1건, 재요청 1종 | 플래그 켜면 요청 A 즉시 · 요청 B(늦은 쪽에서 한 번) · 재요청이 A/B 를 고름 |
| `analysis/infra/ai/AnalysisProperties` · `application.yml` | `autoRequest` 등 | 플래그 키 하나(기본 꺼짐) |
| `analysis/application/RecordExpiredAnalysisRequestsHandler` | 만료 기록 | 기록 때 이벤트 |
| `note/presentation/ws/dto/NoteTopicMessage` · `NoteTopicEventListener` · 루트 `asyncapi.yml` | `ProposalChanged` 등 | `MeetingAnalysisChanged` · `RelationChanged` |
| `proposal/` (신규 묶음) `domain/RelationEvent` · `RelationEventKind` · `RelationEventBatch` · `application/AppendRelationEventsService` · `GetRelationEventsService` · `RelationLedgerQueryDao` · `presentation/api/InternalRelationEventController` · `NoteRelationController` | (신규, 9월 시제품 `5031a4b0` 이 출발점) | 바퀴 단위 덧붙이기 · 멱등 · 사건별 결과 · 접기 · 공개 조회. 명제 관계라 `proposal` 도메인에 둔다(시제품과 같은 자리) |
| `project/domain/KnowledgeRelation` | `reason` 필수(`require`) | `reason` nullable |
| `project/application/ApproveMeetingReviewHandler` · `ReadMeetingApprovalBasisHandler` | 원문 RELATIONS 를 판까지 맞춰 저장 | 원장 사건이 있으면 원장 현재 관계를 `proposalId` 로, 없으면 원문 |
| `project/presentation/api/dto/ProjectKnowledgeResponse` · `ProjectKnowledgeRelationsRequest` · `agentdelegation/presentation/mcp/ProjectKnowledgeTools` | `reason` 필수, 관계 확장 판 필수 | `reason` nullable 과 설명, 판 선택 |
| `project/` (신규) `KnowledgeChangesService` · DAO 메서드 · 컨트롤러 핸들러 | (신규) | `GET …/knowledge/changes?since=N` |
| `project/domain/ProjectTaskRevision` · 할 일 생성 · 수정 서비스 | 판 칸 없음 | `approvalVersion` 기록 |
| `project/infra/ai/ProjectAnalysisProjectInput` · `dto/ProjectAnalysisReceiptPayload` | `complete` · `consistent` 기본 true, 콜백 `requestId` · `noteId` | 죽은 칸 삭제, 콜백 두 칸 선택(받되 쓰지 않음) |
| `src/main/resources/db/migration/` (신규 넷) | — | §11 표 |

## 순서

단계마다 커밋 하나. 플래그가 꺼진 채로 각 단계가 지금 동작을 깨지 않는다(spec §10 server ①~④).

### 1. 영역을 요청한 최신 요청 고르기 — server ①

- 바꾸는 것: 마이그레이션 `requested_regions`(옛 영역 셋을 기본값으로 더한 뒤 기본값 제거, UPDATE 없음), `MeetingAnalysisRequest.requestedRegions`, 보관 때 값 기록, `findLatestByNoteIdRequesting`, 위 표의 읽는 곳 8곳 교체
- 검증: `./gradlew test --tests '*MeetingAnalysisRequestIT' --tests '*MeetingReviewIT' --tests '*ReadMeetingAnalysisFlowHandlerIT' --tests '*ReceiveMeetingAnalysisCallbackServiceIT' --tests '*ApproveMeetingReviewServiceIT' --tests '*GetInternalNoteContextServiceIT' --tests '*MeetingReviewSuggestionHandlerIT'` 와 B 를 흉내 낸 행이 최신이어도 요약이 A 원문을 읽는 IT 하나 추가
- 되돌리기: 커밋 revert, 칼럼은 남김

### 2. 판 2 결과 DTO 와 읽기

- 바꾸는 것: `ITEM_ENRICHMENT`, 판 2 봉투 · 결과 DTO, `MeetingAnalysisCallbackReader` 가 판으로 DTO 를 고름, `MeetingAnalysisSourceMatchHandler` 가 판 2 는 요청 행 값으로 검사, 교차 규칙 둘 삭제. 아직 TERMINAL 만
- 검증: `./gradlew test --tests '*MeetingAnalysisCallbackReaderTest' --tests '*MeetingAnalysisCallbackControllerApiTest' --tests '*MeetingAnalysisResultBoundaryApiTest' --tests '*ExposedEnumContractTest'` — 옛 원문 픽스처가 그대로 통과하고 판 2 픽스처가 새로 통과
- 되돌리기: 커밋 revert

### 3. RUNNING 누적 교체와 거절 원문 보존

- 바꾸는 것: `MeetingAnalysisRequest` 교체 · 거절 규칙, `ReceiveMeetingAnalysisCallbackService` 의 교체 · 204 · 409 판정(정해진 영역 비교는 양쪽 문자열을 트리로 읽어서), 상한은 TERMINAL 기준
- 검증: `./gradlew test --tests '*ReceiveMeetingAnalysisCallbackServiceIT' --tests '*MeetingAnalysisCallbackControllerApiTest'` 에 늘어남 · 같음 · 부분집합 · TERMINAL 뒤 RUNNING · 내용 다름 · 거절 뒤 원문 보존 케이스
- 되돌리기: 커밋 revert(RUNNING 원문 행이 생기기 전이면 비용 없음 — 아직 송신자가 없다)

### 4. 첫 콜백 검토본 · 요약 조립 · 담당 제안

- 바꾸는 것: 판 2 는 처음 저장된 콜백 때 검토본(담당 없음), `MeetingReviewSummaryFactory` 판 2 조립과 옛 조립, `GetMeetingReviewSummaryService` 의 "없음" 응답, `MeetingReviewSummaryResponse` 칸 삭제, `ITEM_ENRICHMENT` 제안. 주제 관계 출처는 이 단계에선 원문만(원장은 9단계)
- 검증: `./gradlew test --tests '*MeetingReviewSummaryFactoryTest' --tests '*MeetingReviewControllerApiTest' --tests '*MeetingReviewControllerDocsTest' --tests '*MeetingReviewSuggestionHandlerIT' --tests '*MeetingReviewIT'`
- 되돌리기: 커밋 revert

### 5. 흐름 사다리 · 영역 상태 · 재요청

- 바꾸는 것: `FlowLadder` 를 spec §5 사다리로, 영역 상태 계산(`ITEM_ENRICHMENT` 의 `SKIPPED` 포함), `MeetingAnalysisFlowResponse.regions`, 재요청이 A/B 를 고름. 판 없는 옛 요청도 같은 사다리
- 검증: `./gradlew test --tests '*FlowLadderTest' --tests '*ReadMeetingAnalysisFlowHandlerTest' --tests '*ReadMeetingAnalysisFlowHandlerIT' --tests '*RequestMeetingAnalysisServiceIT' --tests '*AnalysisControllerDocsTest' --tests '*RecordExpiredAnalysisRequestsHandlerIT'`
- 되돌리기: 커밋 revert

### 6. `MeetingAnalysisChanged`

- 바꾸는 것: 요청 보관 · 원문 교체 · 거절 커밋 뒤 이벤트, 만료 기록 때 이벤트, `NoteTopicMessage` · 리스너, `asyncapi.yml`
- 검증: `./gradlew test --tests '*NoteTopicEventListenerTest' --tests '*NoteTopicMessageSerdeTest' --tests '*NoteTopicWebSocketDocsTest' --tests '*ReceiveMeetingAnalysisCallbackServiceIT'` 와 `npx --yes @asyncapi/cli validate asyncapi.yml`
- 되돌리기: 커밋 revert

### 7. 요청 A · B 와 플래그

- 바꾸는 것: 플래그 키, `MeetingAnalysisPayloadFactory` 판 2 본문(영역 인자 · 화자 비움 · 죽은 칸 없음 · `speakerSourceSegmentIds` null), 계기 분리(A: 화자 분리 조건 제거, B: `DiarizationCompletedEvent` · 요청 A 보관 커밋 중 늦은 쪽, 노트 잠금 재확인), 평가 제외. 플래그 꺼지면 지금 요청 그대로
- 검증: `./gradlew test --tests '*RequestMeetingAnalysisHandlerIT' --tests '*RequestMeetingAnalysisOnMeetingSettledTest' --tests '*CaptureMeetingAnalysisRequestHandlerTest' --tests '*MeetingAnalysisRequestReaderTest' --tests '*InternalMeetingAnalysisControllerDocsTest'` 와 두 계기 순서를 바꿔도 B 가 한 번인 IT
- 되돌리기: 플래그 끔, 또는 커밋 revert

### 8. 관계 원장 — server ③

- 바꾸는 것: 마이그레이션(사건 표 · 바퀴 응답 표), 시제품 `5031a4b0` 을 출발점으로 도메인 · 저장 · 덧붙이기(노트 잠금 · 순번 · 이력 판 대조 · 사건별 결과 · 바퀴 키 멱등) · 이어 읽기 · 접기 DAO · `GET /v1/notes/{noteId}/relations` · `RelationChanged`. 시제품의 `expectedRelationEventCount` 와 409 는 옮기지 않는다
- 먼저 확인: `heymoa-app:local` 이 쓴 로컬 DB 의 `flyway_schema_history` 에 `20260918.1536` 이 있는지. 있으면 그 로컬 DB 를 새로 만든다
- 검증: `./gradlew test --tests '*InternalRelationEventController*' --tests '*NoteRelationController*' --tests '*AppendRelationEventsService*'` — 같은 키 재전송 · 동시 두 묶음 순번 · 없는 판 거절 · 커밋 뒤 발행 · 비멤버 403
- 되돌리기: 커밋 revert, 표는 남김

### 9. 관계 출처 전환과 빈 `reason`

- 바꾸는 것: 마이그레이션 `knowledge_relations.reason` 필수 해제, `KnowledgeRelation` 의 `reason` nullable, 확정 저장과 요약 주제 관계가 "원장 사건이 있으면 원장(`proposalId` 로), 없으면 원문", 지식 조회 응답 · MCP 도구 · 프로젝트 분석 입력의 `reason` nullable 과 설명 문장
- 검증: `./gradlew test --tests '*ApproveMeetingReviewServiceIT' --tests '*ApproveMeetingReviewControllerApiTest' --tests '*MeetingApprovalStorageIT' --tests '*ProjectKnowledgeControllerDocsTest' --tests '*ProjectKnowledgeToolsApiTest' --tests '*MeetingReviewSummaryFactoryTest'`
- 되돌리기: 커밋 revert. 필수 해제는 남김(새 관계의 빈 `reason` 이 있을 수 있음)

### 10. 승인 판 — server ④

- 바꾸는 것: 관계 확장 `approvalVersion` 선택, 마이그레이션 `project_task_revisions.approval_version`, 할 일 생성 · 수정이 판 기록, `GET …/knowledge/changes?since=N`
- 검증: `./gradlew test --tests '*ProjectKnowledgeControllerApiTest' --tests '*ProjectKnowledgeControllerDocsTest' --tests '*ReadProjectKnowledgeServiceIT'` 와 사람의 할 일 수정이 변경분에 나오는 IT
- 되돌리기: 커밋 revert, 칼럼은 남김

### 11. 프로젝트 분석의 죽은 칸

- 바꾸는 것: `ProjectAnalysisProjectInput` 의 `complete` · `consistent` 삭제, 프로젝트 콜백 `requestId` · `noteId` 를 받되 쓰지 않음
- 검증: `./gradlew test --tests '*ProjectSummaryCallbackReaderTest' --tests '*ProjectAnalysisCallbackControllerApiTest' --tests '*ReceiveProjectSummaryCallbackServiceIT' --tests '*GetProjectAnalysisRequestBodyServiceTest'`
- 되돌리기: 커밋 revert

### 12. 인수 테스트와 계약 생성

- 바꾸는 것: 인수 테스트 하나 — 플래그 켠 채로 회의 종료 → RUNNING 요약 → 요약 조회 → TERMINAL → 검토 가능 → 화자 분리 → 요청 B → 담당 제안 → 원장 관계로 확정. 기존 `*Steps` 를 쓴다
- 검증: `./gradlew test --tests '*AcceptanceTest'`, `./gradlew clean openapi3`, `npx --yes @asyncapi/cli validate asyncapi.yml`
- 되돌리기: 커밋 revert

## 마지막 관문

12단계 뒤 한 번: `./gradlew spotlessCheck build`, 이어서 `./gradlew clean openapi3` 와 `npx --yes @asyncapi/cli validate asyncapi.yml`.
CI 는 `CI_TESTS=true` 일 때만 테스트를 돌므로 이 로컬 관문이 테스트의 유일한 게이트다.
그 뒤 docs 미러(`openapi3-server.yml` · `asyncapi-web-server.yml` 노트 토픽 구간)를 skill `pr-flow` 절차로 옮기고, heymoa-ai(APP-922) 짝 검사를 통과한 뒤 PRO 에 합친다. 운영 순서는 spec §10 — server 전부(플래그 꺼짐) → 진행 중 실시간 회의 0 일 때 heymoa-ai → 바로 플래그.

## 안 하는 것

- `openapi3-ai.yml` 문장 — owner 인 heymoa-ai 가 APP-922 에서 고친다
- 화면 — APP-607
- 옛 원문 읽기 · 옛 대조 사유 제거 — 원문은 영구 보관이라 남긴다
- 구형 분석 경로 정리 · `DIARIZING` 이름 변경 — 사용자 결정으로 유지
