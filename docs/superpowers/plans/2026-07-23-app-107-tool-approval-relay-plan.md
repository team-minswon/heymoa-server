# APP-107 도구 승인 중계 Implementation Plan

> **구현 완료(2026-07-23).** 리뷰 반영으로 아래 태스크의 여러 결정이 뒤집혔다 — 최종 확정은
> spec의 "구현 중 뒤집힌 결정" 절이 단일 출처다. 이 문서를 근거로 코드를 되돌리지 말 것.

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 쓰기 도구 승인 흐름의 서버 몫 — 승인 상태 영속화, 승인 응답 API(AI 재개 중계), role=TOOL tee, 공유 챗봇 pendingApproval 폴링.

**Architecture:** spec(`../specs/2026-07-23-app-107-tool-approval-relay-design.md`)의 검토 결론 8개 항이 요구의 단일 출처다. 등록·확정의 단일 출처는 스트림 이벤트(승인 API 204는 row 불변경). 두 relay(개인·공유)가 공용 `ToolApprovalEventHandler`를 탄다. keepalive는 계약으로 해결(서버 무변경).

**Tech Stack:** Kotlin Spring Boot, Flyway(V14), Kotest/JUnit5, MockK, Testcontainers, REST Docs

## Global Constraints

- spec 검토 결론 1~8이 단일 출처. 코드 상세는 spec 기준
- `agent_chat_approvals.id` = AI 발급 approvalId — **VARCHAR(64), TSID 검증 금지**
- 승인 API 204는 approval row를 건드리지 않는다 — 확정은 `tool_approval_resolved` 이벤트 tee가 한다
- relay 종료(finally) 시 해당 chatId의 잔존 PENDING → EXPIRED
- role enum 노출은 현행 관례(도메인 enum 직접) — APP-126 결정 전. `toolEvent`는 nullable이어도 required(contractRequired)
- TOOL tee도 공유 챗봇은 `appendWhileMeetingActive` 게이트를 동일하게 탄다
- 계약: v2-draft `resolveToolApproval`(614~685행: 204/403 NOT_APPROVAL_OWNER/404 APPROVAL_NOT_FOUND/401), `NoteSharedChatResponse`(pendingApproval {approvalId, tool, summary}, messages[] role TOOL + toolEvent {tool, decision, status, url} — decision·status·url nullable), asyncapi `ToolApprovalRequest/Resolved`·`ToolCallResult` payload
- 루트 AGENTS.md + DocsTest 전 support/docs/AGENTS.md 필독. 신규 예외는 AppErrorType·GlobalExceptionHandler 매핑
- tool_credentials 로그·DB 저장 금지 (approval row에는 자격 증명이 들어가지 않는다 — tool 이름·summary만)

---

### Task 1: 승인 도메인 + TOOL 메시지 확장 + V14

**Files:**
- Create: `src/main/kotlin/com/heymoa/agentchat/domain/ToolApproval.kt`, `ToolApprovalStatus.kt`
- Modify: `AgentChatMessageRole.kt`·`NoteSharedChatMessageRole.kt`(TOOL 추가), `AgentChatMessage.kt`·`NoteSharedChatMessage.kt`(toolName/toolDecision/toolStatus/toolUrl nullable 컬럼 + create 오버로드 + 역할별 검증: TOOL은 authorUserId 금지·toolName 필수, USER/ASSISTANT는 tool* 전부 null)
- Create: `src/main/resources/db/migration/V14__tool_approvals.sql` — `agent_chat_approvals`(id VARCHAR(64) PK, chat_id VARCHAR(13), requested_by_user_id VARCHAR(13), tool VARCHAR(100), summary TEXT NULL, status VARCHAR(20), created_at/updated_at/resolved_at; ix: (chat_id, status)) + 두 메시지 테이블에 tool_name VARCHAR(100)/tool_decision VARCHAR(20)/tool_status VARCHAR(20)/tool_url TEXT (전부 NULL)
- Test: `src/test/kotlin/com/heymoa/agentchat/domain/ToolApprovalTest.kt`, 기존 메시지 도메인 테스트 확장

**Interfaces (Produces):**
- `ToolApproval.create(approvalId: String, chatId: String, requestedByUserId: String, tool: String, summary: String?): ToolApproval` (status=PENDING)
- `ToolApproval.resolve(decision: ToolApprovalStatus)` — PENDING→APPROVED/REJECTED만 허용, 그 외 IllegalStateException. `ToolApproval.expire()` — PENDING일 때만 EXPIRED, 아니면 no-op
- `ToolApprovalStatus { PENDING, APPROVED, REJECTED, EXPIRED }`
- 메시지: `NoteSharedChatMessage.createTool(chatId, content, toolName, toolDecision: String?, toolStatus: String?, toolUrl: String?)` / `AgentChatMessage.createTool(chatId, content, toolName, toolDecision, toolStatus, toolUrl)`

- [ ] 도메인 테스트(전이·검증) 먼저 → 구현 → V14 → `timeout 560 ./gradlew spotlessCheck test --tests "com.heymoa.agentchat.domain.*"` → 커밋 `feat: 도구 승인 도메인 + TOOL 메시지 + V14`

### Task 2: ToolApprovalEventHandler + 두 relay 통합

**Files:**
- Create: `src/main/kotlin/com/heymoa/agentchat/application/ToolApprovalEventHandler.kt`, `ToolApprovalRepository.kt`(port) + `infra/persistence/ToolApprovalRepositoryImpl.kt`·`ToolApprovalJpaRepository.kt`
- Modify: `RelayNoteSharedChatMessageService.kt`·`RelayAgentChatMessageService.kt` — onEvent 경유 지점에서 승인 3종 이벤트 가로채기(passthrough는 유지), finally에서 `expirePending(chatId)`
- Test: `ToolApprovalEventHandlerIT.kt` + 기존 두 relay IT 확장

**Interfaces:**
- Consumes: Task 1 도메인 전부
- Produces: `ToolApprovalEventHandler.handle(chatId: String, requestedByUserId: String, eventName: String, dataJson: String, appendTool: (content: String, toolName: String, decision: String?, status: String?, url: String?) -> Unit)` — `tool_approval_request`: row 등록(PENDING, upsert 아님 — 같은 id 재수신 시 무시). `tool_approval_resolved`: row 확정 + content "{입력자이름}님이 {승인|거절}" (+ row.summary 있으면 " → {summary}") 조합해 appendTool 호출(decision 채움). `tool_call_result`: content=이벤트 summary(없으면 status 기반 "도구 실행 {성공|실패}") appendTool(status·url 채움). 그 외 이벤트는 no-op. JSON 파싱 실패는 warn 로그 후 no-op(스트림을 죽이지 않는다 — passthrough는 이미 나감)
- `ToolApprovalEventHandler.expirePending(chatId: String)` — 해당 chatId의 PENDING 전부 EXPIRED
- appendTool 콜백: 공유 relay는 `appendWhileMeetingActive`(TOOL, authorUserId=null)로, 개인 relay는 기존 `AppendAgentChatMessageHandler` 확장으로 연결. 입력자 이름은 relay가 이미 보유한 `requestedBy`를 Handler에 넘긴다(재조회 금지)

- [ ] Handler IT(등록→확정→tee, 만료 정리, 파싱 실패 무해) → relay 통합 + relay IT(승인 흐름 2단계 스트림: request 수신 후 resolved·result·message_end) → `timeout 560 ./gradlew spotlessCheck build` → 커밋 `feat: 승인 이벤트 등록·확정 + TOOL tee`

### Task 3: 승인 응답 API + AI 재개 중계

**Files:**
- Create: `src/main/kotlin/com/heymoa/agentchat/application/ResolveToolApprovalService.kt`, `application/exception/{NotApprovalOwnerException, ApprovalNotFoundException}.kt`, `infra/ai/AgentChatApprovalClient.kt`, `presentation/api/dto/ResolveToolApprovalRequest.kt`(decision: String, valid 값 APPROVED/REJECTED — enum 역직렬화 400 관례는 기존 CreateAgentChatRequest scope 처리 방식을 따른다)
- Modify: `AgentChatController.kt`(POST /v1/agent-chats/{chatId}/approvals/{approvalId} → 204), `AppErrorType`·`GlobalExceptionHandler`(403 NOT_APPROVAL_OWNER, 404 APPROVAL_NOT_FOUND)
- Test: `ResolveToolApprovalServiceIT.kt`, `AgentChatControllerDocsTest.kt` 확장

**Interfaces:**
- Consumes: Task 1 `ToolApprovalRepository.findById`, `ToolApproval.expire()`
- Produces: `ResolveToolApprovalService(userId: String, chatId: String, approvalId: String, decision: String)` — row 없음·chatId 불일치·비PENDING → ApprovalNotFoundException(404). requestedByUserId ≠ userId → NotApprovalOwnerException(403). 검증 통과 → `AgentChatApprovalClient.resolve(chatId, approvalId, decision)` POST(heymoa-ai, AnalysisProperties.ai.baseUrl). AI 204 → 반환(row 불변경 — 확정은 이벤트가). AI 404 → row EXPIRED 후 ApprovalNotFoundException. AI 그 외 오류 → AgentChatStreamException 관례 매핑
- DocsTest 식별자: `resolveToolApproval_Success`(204) `_NotApprovalOwnerException`(403) `_ApprovalNotFoundException`(404) `_BadRequest`(400)

- [ ] 서비스 IT(403/404/AI 404→EXPIRED/성공 시 row 불변경, MockWebServer로 AI 재개 요청 본문 검증) → 컨트롤러+DocsTest → `timeout 560 ./gradlew spotlessCheck build` → 커밋 `feat: 도구 승인 응답 API + AI 재개 중계`

### Task 4: pendingApproval 폴링 + 히스토리 toolEvent + 계약 대조

**Files:**
- Modify: `GetNoteSharedChatMessagesService.kt`(+`NoteSharedChatResult.pendingApproval`), `NoteSharedChatQueryDao`(메시지 조회에 tool* 4컬럼), `NoteSharedChatResponse.kt`(pendingApproval {approvalId, tool, summary} + messages[].toolEvent {tool, decision, status, url}), 개인 챗봇 `GetAgentChatMessagesService`·QueryDao·응답 DTO 동일 확장
- Test: `NoteSharedChatControllerDocsTest`(pendingApproval 예시·TOOL 메시지·toolEvent 문서화 — nullable 필드 전부 `.optional() + contractRequired = true`), `AgentChatControllerDocsTest` 히스토리 확장, `GetNoteSharedChatMessagesServiceIT` pendingApproval 노출·해소

**Interfaces:**
- Consumes: Task 1 tool* 컬럼, `ToolApprovalRepository.findPendingByChatId(chatId): ToolApproval?`(최신 1건 — Task 2에서 port에 추가돼 있지 않으면 여기서 추가)
- Produces: 최종 계약 — 생성 스펙의 `getNoteSharedChatMessages`·`sendNoteSharedChatMessage`·`resolveToolApproval`·개인 히스토리 4개 operation을 v2-draft와 필드·타입·required·enum 단위 대조하고 차이를 보고서에 기록(코드 쪽을 맞추되 draft가 틀렸으면 근거와 함께 보고만)

- [ ] IT/DocsTest → `rm -rf build/generated-snippets build/api-spec && timeout 560 ./gradlew spotlessCheck build openapi3` + 계약 대조 → 커밋 `feat: pendingApproval 폴링 + 히스토리 toolEvent 노출`

## Self-Review

- spec 1(keepalive)은 계약 정정으로 완료(코드 태스크 없음 — 의도), 2·3→T1·T2, 4→T3, 5→T1·T2, 6→T4, 7→T4(contractRequired), 8→T2(공용 Handler). 승인 대기 중 잠금 유지는 APP-105 갱신 메커니즘이 담당(신규 코드 없음, flow.md에 등가 명시됨)
- 타입 일치: appendTool 시그니처(T2)와 createTool(T1) 파라미터 순서 동일, `findPendingByChatId`는 T4 Consumes에 명시
- 성공 기준 대응: E2E(T2 relay IT) / 비입력자 403 DocsTest(T3) / 거절 시 미실행+TOOL 기록(T2 IT — result 없이 resolved만) / result TOOL 저장·폴링 노출(T2+T4)
