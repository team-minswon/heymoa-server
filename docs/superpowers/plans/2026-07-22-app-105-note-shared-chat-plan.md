# APP-105 노트 공유 챗봇 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 노트당 1개의 공유 챗봇 — ACTIVE(`note.isMeetingActive()`)에만 쓰기, 입력 잠금 1명(타임아웃), 멤버 전원 히스토리+잠금 폴링, 개인 챗봇 SSE 인프라 재사용.

**Architecture:** spec(`../specs/2026-07-22-app-105-note-shared-chat-design.md`)의 데이터 모델·흐름 절을 단일 출처로 따른다. 잠금은 `note_shared_chats` 행 비관적 락 하에 획득·만료 밀어내기, 챗은 lazy 생성(unique+재시도). relay는 `DispatchAgentChatHandler`(scope=note)·`ToolCredentialsHandler.buildForWorkspace` 재사용.

**Tech Stack:** Kotlin Spring Boot, Flyway(V13), Kotest/JUnit5, REST Docs

## Global Constraints

- spec의 검토 결론·흐름·테스트 절이 요구의 단일 출처 — 코드 상세는 spec 기준으로 구현
- 계약: v2-draft `getNoteSharedChatMessages`·`sendNoteSharedChatMessage` (필드·409 코드 그대로), pendingApproval은 항상 null(APP-107 자리)
- 잠금 TTL 300초 상수. 해제는 message_end/error/예외 공통 경로
- 루트 AGENTS.md + DocsTest 전 support/docs/AGENTS.md 필독. 신규 예외 2종 AppErrorType·GlobalExceptionHandler 매핑
- 브랜치는 APP-120 stacked — Note.isMeetingActive() 사용 가능

---

### Task 1: 도메인 + V13 (NoteSharedChat·Message·잠금)

**Files:** `agentchat/domain/NoteSharedChat.kt`, `NoteSharedChatMessage.kt`, `NoteSharedChatMessageRole.kt` 신규,
`db/migration/V13__note_shared_chats.sql`(spec DDL 그대로),
예외 `agentchat/application/exception/{MeetingNotActiveException, ChatLockedException}.kt` + AppErrorType(`MEETING_NOT_ACTIVE`·`CHAT_LOCKED` CONFLICT) + GlobalExceptionHandler 매핑,
Test `NoteSharedChatTest.kt`

**Produces:**
```kotlin
NoteSharedChat.create(noteId, workspaceId): NoteSharedChat  // 잠금 없음 상태
fun acquireLock(userId: String, now: Instant, ttlSeconds: Long) // 빈/만료/본인 → 획득(연장), 타인 점유 → ChatLockedException
fun releaseLock()
fun isLockedAt(now: Instant): Boolean  // lockedBy != null && expires > now
val lockedByUserId: String?; val lockExpiresAt: Instant?
NoteSharedChatMessage.create(chatId, role, authorUserId: String?, content)  // role=USER면 authorUserId 필수 require
```
- [ ] 도메인 테스트(acquireLock 4분기·release·isLockedAt·USER author 필수) 선작성 → 구현 → `spotlessCheck build` → 커밋 `feat: 노트 공유 챗봇 도메인 + 입력 잠금 (V13)`

### Task 2: relay 서비스 + 잠금 획득/해제 + 동시성

**Files:** `agentchat/application/{NoteSharedChatRepository, NoteSharedChatMessageRepository, RelayNoteSharedChatMessageService, NoteSharedChatLockHandler, AppendNoteSharedChatMessageHandler}.kt` + infra 구현체,
Test `RelayNoteSharedChatMessageServiceIT.kt`

**Produces:**
```kotlin
RelayNoteSharedChatMessageService.requireSendable(userId, noteId)  // fail-fast: 멤버십404 + ACTIVE409 + 잠금 가용성409 (조회만)
RelayNoteSharedChatMessageService.relay(userId, noteId, message, onEvent)
NoteSharedChatLockHandler.acquire(userId, noteId): NoteSharedChat  // @Transactional: requireNoteMemberForUpdate → isMeetingActive 409 → 챗 upsert(unique 경합 1회 재시도, note→project로 workspaceId 도출) → 행 락 acquireLock
NoteSharedChatLockHandler.release(chatId)  // @Transactional(REQUIRES_NEW)
```
relay 순서(spec 흐름 절): acquire → requestedBy(UserRepository) → credentials(buildForWorkspace) → USER tee(author) → try { dispatch(chatId, NOTE, workspaceId, noteId, requestedBy, ...) — message_end 보류·assistant tee(개인 챗봇 relay와 동일) } finally { release }
- [ ] IT 선작성: ACTIVE 게이트 3분기 409, 2-thread 동시 전송 한쪽 CHAT_LOCKED, 타임아웃 뒤 재획득, message_end 후 해제+tee(author), error 시 해제+assistant 미저장, 탈퇴자 차단 → 구현 → 커밋 `feat: 공유 챗봇 SSE 중계 + 입력 잠금`

### Task 3: 조회 + presentation + DocsTest + 계약 대조

**Files:** `agentchat/application/{GetNoteSharedChatMessagesService, NoteSharedChatQueryDao}.kt`(+dto·infra @QueryProjection: 메시지 author name 조인, 잠금 상태 lockedBy name 조인), `agentchat/presentation/api/NoteSharedChatController.kt`(+dto), Test `NoteSharedChatControllerDocsTest.kt`

- GET: 멤버십 검증 → 챗 없으면 멱등 생성(spec 결론) → `{chatId, lock{locked(만료 반영), lockedBy, pendingApproval:null}, messages}` — v2-draft 필드·nullable 그대로 (pendingApproval은 nullable object, dataNullable 아님 주의)
- POST: AgentChatController.sendMessage 패턴(SSE executor·fail-fast requireSendable·TaskRejected 처리)
- DocsTest: getNoteSharedChatMessages_Success/_NoteNotFoundException, sendNoteSharedChatMessage의 _MeetingNotActiveException/_ChatLockedException/_NoteNotFoundException/_BadRequest (SSE 성공 스트림은 개인 챗봇 sendMessage의 기존 문서화 방식과 동일하게 — 기존 관례 확인 후 따름)
- [ ] 구현 → `rm -rf build/generated-snippets build/api-spec && ./gradlew spotlessCheck build openapi3` + 생성 스펙 vs v2-draft 두 operation 대조 기록 → 커밋 `feat: 공유 챗봇 히스토리·잠금 조회 API + 문서화`

## Self-Review
- spec 요구(게이트·잠금·타임아웃·폴링·tee) ↔ T1(모델)·T2(흐름)·T3(조회·계약) 매핑 완료. pendingApproval 정지·TOOL role은 APP-107 자리만 — 계약 주석과 일치
