# APP-106 — 개인 챗봇 활성 세션 + 컨텍스트 스코프 설계

날짜: 2026-07-22
이슈: [APP-106](https://linear.app/minswon/issue/APP-106)
계약: `docs/contracts/heymoa-server.v2-draft.openapi.yml` createAgentChat·getActiveAgentChat, `heymoa-ai.openapi.yml` AgentChatMessageRequest

## 목표

기존 개인 AgentChat(userId + nullable noteId)을 기획 v2 모델로 확장한다:
**스코프 대상별 활성 세션 1개**(워크스페이스 1 + 노트당 1), 활성 세션 조회(새로고침 복원),
AI 중계에 scope·대상 식별자·requestedBy 전달. APP-104의 알려진 갭(노트 없는 채팅 빈 credentials)을 해소한다.

## 접근 검토 (자문자답)

- **A. scope enum + workspace_id 상시 저장 + active flag + partial unique index** ← 채택.
  활성 유일성을 DB가 강제하고, 크리덴셜·AI payload가 chat.workspaceId로 직결된다.
- B. "최신 세션 = 활성" (flag 없음): 비활성 전환 개념이 없어 "새 대화 시작" 계약과 어긋나고 조회가 암묵적.
- C. 활성 세션 레지스트리 테이블 분리: 정규화는 좋지만 MVP에 테이블·조인 추가는 과함 (YAGNI).

핵심 자문:
- **workspaceId를 note scope에도 저장하나?** 예 — AI 계약이 "scope=note에서도 도구 자격 증명 소속 확인용으로 항상 포함"을
  요구하고, ToolCredentialsHandler가 chat.workspaceId 하나로 단순해진다. 단 **응답 계약은 scope=note면 workspaceId null**
  (v2-draft) — 저장 모델과 노출 계약을 분리한다.
- **동시 생성 경합?** 같은 대상에 두 요청이 동시에 오면 deactivate→insert가 경합 → partial unique index 위반 →
  `DataIntegrityViolationException` catch 후 1회 재시도 (APP-68 upsert와 동일 패턴).
- **멤버십 검증은?** APP-104에서 확립한 규칙 유지 — 소유권 + **현재 멤버십**을 스트림 열기 전과 크리덴셜 빌드 전에 검증.
  scope=note → `NoteAccessHandler.requireNoteMember`, scope=workspace → `WorkspaceAccessHandler.requireMember`.
- **requestedBy?** AI 계약의 표시 이름 — relay가 `UserRepository.findById(userId).name` 조회 (도구 실행 기록·승인 카드용).

## 데이터 모델 (V10 마이그레이션)

`agent_chats`에 추가:

| 컬럼 | 타입 | 의미 |
|---|---|---|
| scope | VARCHAR(20) NOT NULL | WORKSPACE \| NOTE |
| workspace_id | VARCHAR(13) NOT NULL FK | 항상 저장 (note scope는 note→project로 도출) |
| active | BOOLEAN NOT NULL | 대상별 활성 세션 표시 |

인덱스:
```sql
CREATE UNIQUE INDEX uq_agent_chats_active_workspace ON agent_chats (user_id, workspace_id)
  WHERE active AND scope = 'WORKSPACE';
CREATE UNIQUE INDEX uq_agent_chats_active_note ON agent_chats (user_id, note_id)
  WHERE active AND scope = 'NOTE';
```

기존 데이터(프리릴리즈):
- `note_id IS NULL` 행: 워크스페이스를 알 수 없음 → **메시지와 함께 삭제**
- `note_id` 있는 행: `scope='NOTE'`, workspace_id는 note→project 조인 backfill, active는 (user_id, note_id)별 최신 1건만 true

## API (v2-draft 그대로)

- `POST /v1/agent-chats` — 요청 `{scope, workspaceId?, noteId?, title?}` (scope-대상 쌍 불일치 400).
  같은 대상의 기존 활성 세션만 비활성 전환 후 생성(201). 응답 `{chatId, scope, workspaceId(note면 null), noteId, title, createdAt}`
- `GET /v1/agent-chats/active?scope=&workspaceId=|noteId=` — 대상의 활성 세션 1건 or `data: null` (200). 쌍 불일치 400
- 멤버십 검증: workspace scope 비멤버 404 `WORKSPACE_NOT_FOUND`, note scope 비멤버 404 `NOTE_NOT_FOUND`/`WORKSPACE_NOT_FOUND`(기존 NoteAccessHandler 의미론)

## 컴포넌트 변경

- **`AgentChat`**: scope(enum)·workspaceId·active 추가. `deactivate()` 도메인 메서드. 정적 팩토리
  `createWorkspaceScope(userId, workspaceId, title)` / `createNoteScope(userId, workspaceId, noteId, title)` (불변식: NOTE면 noteId 필수)
- **`CreateAgentChatService`**: scope 분기 검증·workspace 도출 → 같은 대상 활성 세션 `deactivateActive(...)` → 저장.
  경합 시 재시도 1회. Repository에 `findActiveForUpdate(...)` 류 조회 추가
- **`GetActiveAgentChatService`** (신규): 멤버십 검증 + 활성 세션 조회 (QueryDao)
- **`RelayAgentChatMessageService`**: fail-fast·relay 검증을 scope 분기로. credentials = `buildForWorkspace(chat.workspaceId)`
  (`buildForNote` 제거 — 멤버십 검증은 relay가 수행). requestedBy 조회 후 dispatch에 전달
- **`DispatchAgentChatHandler` / `AgentChatMessageApiRequest`**: `{message, scope, workspaceId, noteId, requestedBy, toolCredentials}`
  (heymoa-ai.openapi.yml AgentChatMessageRequest와 일치 — scope는 소문자 "workspace"|"note" 직렬화)
- **presentation**: `CreateAgentChatRequest`(scope enum + 쌍 검증) / `AgentChatResponse` v2 형태 / active 조회 endpoint

## 에러 처리

- scope-대상 쌍 불일치: 400 BAD_REQUEST (bean validation)
- 비멤버: 404 (존재 은닉 — 기존 의미론)
- 동시 생성 경합: 재시도 후에도 실패하면 그대로 전파(500 아닌 유니크 위반 → 재시도로 사실상 해소)

## 테스트

- 도메인: scope 불변식, deactivate
- IT: 같은 대상만 비활성 전환(다른 대상 무영향), 동시 생성 경합(한쪽 재시도 성공), active 조회 복원,
  비멤버 404, relay가 scope·workspaceId·requestedBy를 AI payload에 포함
- DocsTest: createAgentChat(성공 2 scope·400·404), getActiveAgentChat(성공·null·400)
- 마이그레이션: note 있는 기존 채팅 보존+backfill, note 없는 채팅 삭제 (IT로 스키마 전제 검증)

## 실행 방식

**subagent-driven-development** — 마이그레이션+backfill, partial unique index 동시성, 시그니처 변경 파급(15+ 파일),
AI 계약 정합까지 걸린 무거운 이슈.
