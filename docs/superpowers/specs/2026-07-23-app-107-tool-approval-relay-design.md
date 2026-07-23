# APP-107 도구 승인 중계 — 설계

승인 흐름의 서버 몫: `tool_approval_request` passthrough(이미 동작), 승인 응답 API, role=TOOL tee,
공유 챗봇 pendingApproval 폴링. 계약: `agent-chat.components.asyncapi.yml`(이벤트),
v2-draft `resolveToolApproval`·`NoteSharedChatResponse.messages`(TOOL·toolEvent),
`heymoa-ai.openapi.yml` `resolveToolApproval`(AI 재개), `agent-chat-flow.md` 1.5장.

## 검토 결론 (자문자답)

1. **승인 대기 중 스트림 생존 (계약 정정 필요)** — AI는 `tool_approval_request` 후 LangGraph
   interrupt로 대기하므로 프레임이 오지 않는다. `AgentChatSseClient`의 유휴 read timeout(60초)이
   승인 대기 타임아웃보다 먼저 스트림을 끊는다. 해법: **server-ai asyncapi에 keepalive 규칙 추가** —
   승인 대기 중 AI가 SSE comment(`: keepalive`)를 30초 이하 간격으로 발행한다. 서버는 무변경:
   comment 행도 `onLine` 훅을 타므로 read timeout 리셋 + 잠금 갱신이 그대로 동작한다.
   이것이 계약의 "pendingApproval 존재 시 잠금 타임아웃 정지"의 실제 구현이다 — 정지가 아니라
   스트림 생존에 의한 지속 갱신이며, flow.md에 이 등가를 명시한다.
2. **승인 상태 저장: DB 테이블** — 입력자 검증(승인 API)과 pendingApproval(관전자 폴링)은 스트림
   밖 요청이라 공유 상태가 필요하다. in-memory는 단일 인스턴스 가정을 코드에 박으므로 기각.
   `agent_chat_approvals`: `id`(=approvalId, **AI 발급이라 TSID 보장 없음 → VARCHAR(64)**),
   `chat_id`(개인/공유 공용 — 부모 테이블이 둘이라 FK 없음), `requested_by_user_id`, `tool`,
   `summary`(null), `status`(PENDING/APPROVED/REJECTED/EXPIRED), 시각 컬럼.
3. **등록·확정의 단일 출처는 스트림 이벤트** — relay가 `tool_approval_request` 수신 시
   (approvalId, chatId, 입력자=relay userId, tool, summary)를 저장(PENDING).
   `tool_approval_resolved` 수신 시 status를 decision으로 확정 + TOOL tee.
   승인 API 성공(204)은 row를 건드리지 않는다(이벤트가 확정) — 이중 갱신 race 제거.
   AI가 404를 주면(만료 포함) row를 EXPIRED로 정리하고 404 APPROVAL_NOT_FOUND 응답.
   relay 종료(finally) 시 그 chatId의 잔존 PENDING을 EXPIRED 처리 — 스트림이 죽으면
   승인은 더 진행될 수 없으므로 pendingApproval이 영구히 남는 것을 막는다.
4. **승인 API** `POST /v1/agent-chats/{chatId}/approvals/{approvalId}` {decision} —
   인증 → approval row 조회(chatId 일치 포함, 없거나 비PENDING이면 404) →
   `requestedByUserId == principal` 아니면 403 NOT_APPROVAL_OWNER →
   AI `POST /internal/v1/agent-chats/{chatId}/approvals/{approvalId}` 중계(신규 infra client) →
   204. 개인·공유 공용(검증 로직 동일 — 입력자 대조가 소유 검증을 포함한다).
5. **TOOL tee** — 양쪽 메시지 테이블에 `tool_name`/`tool_decision`/`tool_status`/`tool_url`
   4개 nullable 컬럼(V14). jsonb 기각(Querydsl·스키마 검증 불리). role enum에 TOOL 추가
   (V8·V13 모두 CHECK 없음 → 스키마 변경은 컬럼 추가뿐, 저위험). 도메인 검증: TOOL은
   authorUserId 금지 + toolName 필수. content 조합은 서버가: resolved →
   "{입력자 이름}님이 {승인|거절}{tool summary 유무에 따라 → summary}", result →
   이벤트 summary(없으면 status 기본 문구). 공유 챗봇 tee는 기존 `appendWhileMeetingActive`
   게이트를 동일하게 태운다(회의 비활성 시 미저장 — ASSISTANT와 같은 규칙).
6. **pendingApproval 폴링** — 공유 챗봇 GET에서 chatId의 최신 PENDING row를
   {approvalId, tool, summary}로 노출. "OO님이"는 lockedBy가 이미 제공(입력자=잠금 보유자).
7. **role enum 노출** — APP-126 결정 전이므로 현행 관례(도메인 enum 직접 노출). `toolEvent`는
   nullable이어도 키가 항상 존재하므로 required(contractRequired) — APP-105 규칙과 동일.
8. **개인 챗봇도 동일 적용** — 등록·확정·tee를 공용 Handler(`ToolApprovalEventHandler` 가칭)로
   묶어 두 relay가 같은 코드를 탄다(AGENTS ② 공유 로직 Handler 위임).

## 대안 비교

- 저장: DB 테이블 ✅ / in-memory(재시작·수평 확장 취약) / note_shared_chats 컬럼(개인 챗 미지원)
- keepalive: 계약 정정 ✅(서버 무변경) / read timeout 연장(APP-127 4값 관계 파괴) / 대기 감지 억제(복잡)
- toolEvent: 4컬럼 ✅ / jsonb

## 흐름 (공유 챗봇 기준)

relay가 이벤트 수신 → `tool_approval_request`: approval 등록(PENDING)+passthrough →
(대기: AI keepalive comment → onLine이 read timeout 리셋+잠금 갱신) →
입력자가 승인 API 호출 → 검증(404/403) → AI 재개 중계(204) →
스트림에 `tool_approval_resolved`: row 확정 + TOOL tee + passthrough →
APPROVED면 `tool_call_result`: TOOL tee + passthrough → 이후 token/message_end 정상.
거절·만료면 도구 미실행으로 resolved(REJECTED)만 tee되고 스트림은 정상 종료.

## 오류 경계

- 승인 API: 404 APPROVAL_NOT_FOUND(row 없음·비PENDING·AI 404), 403 NOT_APPROVAL_OWNER,
  400(decision enum 외), 401. AI 5xx·연결 실패 → 502 성격이지만 기존 관례 확인 후
  AgentChatStreamException 계열 500 매핑(정확한 코드는 plan에서 기존 GlobalExceptionHandler 관례 따름).
- tee 실패(회의 비활성)는 스트림을 죽이지 않는다? — 아니다: `appendWhileMeetingActive`가 던지면
  relay가 끊긴다(APP-105 확정 동작). TOOL tee도 같은 규칙.

## 테스트

- 도메인: approval 상태 전이, TOOL 메시지 검증(toolName 필수·authorUserId 금지)
- IT: 등록→승인→확정→TOOL tee 전 구간(MockWebServer 스트림 2단계), 비입력자 403,
  없는 approvalId 404, AI 404 시 EXPIRED, relay 종료 시 잔존 PENDING EXPIRED,
  거절 시 result 없이 resolved만 tee, pendingApproval 폴링 노출·해소
- DocsTest: resolveToolApproval_Success/_NotApprovalOwnerException/_ApprovalNotFoundException/_BadRequest,
  공유 챗봇 GET의 pendingApproval 예시 갱신, 히스토리 role=TOOL·toolEvent 문서화(개인·공유)
