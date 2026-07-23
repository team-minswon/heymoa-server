# APP-105 — 노트 공유 챗봇 설계 (도메인 + 입력 잠금 + SSE 중계)

날짜: 2026-07-22 · 이슈: [APP-105](https://linear.app/minswon/issue/APP-105)
계약: v2-draft `getNoteSharedChatMessages`·`sendNoteSharedChatMessage`, `agent-chat.web-server.asyncapi.yml` noteSharedChatStream, `agent-chat-flow.md` 경계 규칙

## 목표

노트 소속 공유 챗봇 신설 — 노트당 채팅 1개(영구 보존), ACTIVE(`note.isMeetingActive()`)에만 쓰기,
입력 잠금 한 명(타임아웃 포함), 멤버 전원 히스토리+잠금 상태 폴링. SSE 중계는 개인 챗봇 인프라 재사용.

## 검토 결론 (자문자답)

- **패키지**: 신규 도메인이지만 relay 인프라(Dispatch/SseClient/executor)와 응집 — `agentchat` 패키지 내 `NoteSharedChat*`로 둔다 (별도 패키지는 cross-package 의존만 늘림).
- **잠금 소유**: `note_shared_chats` 행 자체(lockedByUserId + lockExpiresAt). 획득은 행 비관적 락(PESSIMISTIC_WRITE) 하에 "잠금 없음 또는 만료 → 획득, 아니면 409" — 동시 전송 직렬화. 최초 메시지 시 챗 lazy 생성(unique(note_id) + 경합 1회 재시도, APP-106 패턴).
- **잠금 해제**: message_end(assistant tee 후)·error·예외 모두 finally 성격으로 해제(별도 트랜잭션 핸들러). 클라이언트 이탈로 해제가 안 되는 경우는 lockExpiresAt(기본 300초 — SSE 타임아웃과 동일)이 지나면 다음 획득 시도가 밀어낸다. **pendingApproval 중 타임아웃 정지는 APP-107 범위** (105에서는 필드·규칙 자리만).
- **workspaceId**: 챗 생성 시 note→project로 도출해 저장 (APP-106과 동일 — 크리덴셜·AI payload 직결).
- **role enum**: `NoteSharedChatMessageRole { USER, ASSISTANT }` — TOOL은 APP-107이 추가 (계약 messages.role의 TOOL도 107 소속).
- **requestedBy**: 입력자 표시 이름. 메시지에 `authorUserId` 저장(USER만), 조회 시 users 조인으로 authorName.
- **에러 신규**: `MeetingNotActiveException`→409 `MEETING_NOT_ACTIVE`, `ChatLockedException`→409 `CHAT_LOCKED`.
- **fail-fast**: 컨트롤러가 SSE를 열기 전 멤버십+ACTIVE+잠금 가용성 동기 검증(개인 챗봇 requireOwnedChat 패턴) — 단 잠금 "획득"은 relay 트랜잭션에서 (fail-fast는 조회만, TOCTOU는 획득 시 재검증).

## 데이터 모델 (V13)

```sql
CREATE TABLE note_shared_chats (
  id VARCHAR(13) PK, note_id VARCHAR(13) NOT NULL UNIQUE FK notes,
  workspace_id VARCHAR(13) NOT NULL FK workspaces,
  locked_by_user_id VARCHAR(13) NULL FK users, lock_expires_at TIMESTAMP(6) WITH TIME ZONE NULL,
  created_at, updated_at
);
CREATE TABLE note_shared_chat_messages (
  id VARCHAR(13) PK, chat_id VARCHAR(13) NOT NULL FK note_shared_chats,
  author_user_id VARCHAR(13) NULL FK users, role VARCHAR(20) NOT NULL,
  content TEXT NOT NULL, created_at, updated_at
);
CREATE INDEX idx_note_shared_chat_messages_chat_id ON note_shared_chat_messages (chat_id, created_at);
```

## API (v2-draft 그대로)

- `GET /v1/notes/{noteId}/chat/messages` — 멤버 전원. `{chatId, lock{locked, lockedBy(name), pendingApproval:null}, messages[{messageId, role, authorName, content, createdAt}]}`. 챗 미생성 노트는 chatId 없이? → 계약상 chatId required — **미생성이면 lazy 생성 없이 `chatId: null` 불가하므로, 조회 시점 lazy 생성은 하지 않고 messages 빈 배열 + chatId는... 계약 정정 필요 없음: 조회 시에도 챗이 없으면 생성한다(멱등 upsert)** — 단순하고 계약 유지.
- `POST /v1/notes/{noteId}/chat/messages` `{message}` → SSE. 409 `MEETING_NOT_ACTIVE`(녹음 전·PAUSED·ENDED) / `CHAT_LOCKED`. 404/401.

## 흐름 (RelayNoteSharedChatMessageService)

1. fail-fast(컨트롤러): 멤버십(404) + isMeetingActive(409) + 잠금 가용성(409) 조회
2. relay 트랜잭션: `requireNoteMemberForUpdate` → ACTIVE 재검증 → 챗 upsert(행 락) → `acquireLock(userId, now, TTL)` → 커밋
3. 크리덴셜 buildForWorkspace(chat.workspaceId) → USER tee(author) → dispatch(chatId, scope=note, workspaceId, noteId, requestedBy)
4. passthrough. message_end → ASSISTANT tee → 잠금 해제 → 종료 이벤트 전달. error/예외 → 잠금 해제
5. 잠금 획득~해제 사이 다른 멤버의 POST는 2에서 409

## 테스트

- 도메인: acquireLock(빈/만료/점유/본인 재획득), releaseLock
- IT: ACTIVE 게이트 3분기(녹음 전·PAUSED·ENDED 409), 동시 전송 한쪽만 잠금(2-thread), 타임아웃 후 재획득,
  message_end 후 잠금 해제·히스토리 tee(author 포함), error 시 해제·assistant 미저장, 멤버 전원 조회·비멤버 404
- DocsTest: GET Success(잠금 상태 포함)·404, POST 409 2종·404 (SSE 성공은 기존 sendMessage 문서화 관례 확인)

## 실행 방식

**subagent-driven-development** — 신규 도메인+잠금 동시성+SSE 통합. 브랜치는 APP-120 위 stacked (isMeetingActive 의존), PR에 명시.
