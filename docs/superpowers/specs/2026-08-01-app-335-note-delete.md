# APP-335 노트 삭제

`DELETE /v1/notes/{noteId}`를 만들고 노트를 물리 삭제합니다. 전사·요약·채팅·도구 승인이 함께 사라집니다.

## 왜 물리 삭제인가

실무에서 논리 삭제로 가는 이유는 넷입니다 — 복구 요청이 실제로 오거나, 다른 데이터가 참조해
이력이 깨지거나, 과거를 되짚는 집계가 있거나, 식별자 재사용을 막아야 할 때입니다. 노트는 첫
번째만 걸리고 나머지 셋은 해당하지 않습니다.

그런데 복구를 받으려면 복구 UI가 있어야 합니다. **복구 수단 없는 논리 삭제는 최악의 중간
상태입니다** — "지웠는데 안 지워진" 행이 영원히 남고, 조회 필터를 하나라도 빠뜨리면 그대로
유출입니다. 필터가 붙어야 하는 자리가 지금만 여섯입니다: `NoteQueryDao`, agentcontext 내부 API
둘(heymoa-ai가 당겨감), 워크스페이스 목록, 액션아이템, 검색.

레포에 soft delete 선례도 0건입니다 (`deleted_at`·`@SQLDelete` 없음). 프로젝트 삭제도 물리
삭제입니다.

**복구 요구가 실제로 들어오면 휴지통(소프트 삭제 + N일 후 물리 삭제)으로 승격합니다.** 방향이
한쪽으로만 싸기 때문입니다 — 물리 삭제 → 휴지통은 새 컬럼과 UI만 더하면 되지만, 논리 삭제로
먼저 가면 이미 쌓인 "숨겨진" 행을 어떻게 할지 다시 정해야 합니다.

## 무엇이 함께 지워지나

기존 FK 7개를 `ON DELETE CASCADE`로 바꾸고, `agent_chat_approvals`에는 `note_id`와 FK를
새로 답니다 (V18). 2단 깊이입니다.

```mermaid
graph TD
    N[notes] --> TS[transcription_sessions]
    TS --> SEG[transcript_segments]
    N --> AJ[analysis_jobs]
    N --> AC[agent_chats]
    AC --> ACM[agent_chat_messages]
    N --> NSC[note_shared_chats]
    NSC --> NSCM[note_shared_chat_messages]
    N -.->|"V18이 새로 다는 note_id"| AP[agent_chat_approvals]
```

**서비스가 자식을 순서대로 지우지 않습니다.** 자식 테이블이 늘 때마다 그 서비스를 고쳐야 하고,
빠뜨려도 컴파일이 안 잡습니다. FK가 스스로 지키게 하고, `NoteDeleteCascadeIT`가 2단까지
실제로 내려가는지 확인합니다.

### `agent_chat_approvals`는 노트를 직접 가리키게 만듭니다

이 테이블만 위 사슬로 못 옵니다. `chat_id`가 `agent_chats`와 `note_shared_chats` 둘 중
하나를 가리키는 **다형 참조**라 FK를 걸 수 없기 때문입니다.

처음에는 서비스가 노트 삭제 직전에 `deleteByNoteId`로 지우게 했는데, **그것으로는 부족합니다.**
승인 등록은 SSE 릴레이가 별도 트랜잭션에서 하므로, 삭제가 그 줄을 지난 뒤에 요청이 도착하면
FK도 락도 없이 새 행이 들어가고 이어지는 CASCADE도 닿지 않습니다 — 요청자 ID와 `summary`가
고아로 남습니다.

그래서 V18이 `note_id` 컬럼과 `notes` FK를 따로 답니다. **경합을 막는 것은 FK뿐입니다.**

- 채팅이 살아 있고 노트도 살아 있으면 → `note_id`가 채워지고 이후 삭제는 CASCADE가 처리
- 삭제가 진행 중이면 → FK 검사가 그 트랜잭션을 기다렸다가 위반으로 등록을 거부
- 채팅이 이미 사라졌으면 → `insertIfAbsent`가 0행(아래)

`insertIfAbsent`가 `VALUES` 대신 두 채팅 테이블의 `UNION`에서 `SELECT`하는 이유가 이것입니다.
`note_id`를 그 채팅에서 가져오면서, 채팅이 없으면 0행이 되어 고아 등록을 막습니다.
호출부(`ToolApprovalEventHandler`)는 트랜잭션 밖이라 FK 위반을 잡아 등록 실패로 다룹니다 —
Postgres는 제약 위반이 나면 트랜잭션을 abort하므로 repository 안에서는 잡아도 소용없습니다.

`scope='WORKSPACE'`인 개인 챗봇은 노트에 매이지 않으므로 `note_id`가 NULL이고 노트 삭제와
무관합니다. 그래서 컬럼은 nullable입니다.

### CASCADE의 비용

CASCADE는 부모 한 행마다 자식 테이블을 뒤집니다. **자식의 FK 컬럼에 인덱스가 없으면 그 자리가
순차 스캔**이 됩니다.

일곱 중 여섯은 이미 선두 컬럼으로 덮여 있었습니다. `agent_chats.note_id`만 없어서 V18이
`idx_agent_chats_note_id`를 함께 만듭니다 — `idx_agent_chats_user_id`는 `user_id`뿐이고
`uq_agent_chats_active_note`는 `(user_id, note_id)` 부분 인덱스라 `note_id` 단독 조건을
못 탑니다.

행 수는 걱정하지 않습니다. 노트 하나가 끌고 내려가는 것 중 제일 많은 `transcript_segments`가
긴 회의여도 만 단위이고, 삭제는 노트 행 락 안의 트랜잭션 하나입니다.

## 권한과 상태

| | 값 | 근거 |
|---|---|---|
| 권한 | 워크스페이스 멤버 | 기존 `NoteAccessHandler.requireNoteMemberForUpdate`. 회의는 멤버가 만드는 것이라 만든 사람이 지울 수 있어야 합니다 |
| 상태 | `IN_PROGRESS`면 409 `MEETING_IN_PROGRESS` | 기록 중 삭제는 세그먼트 INSERT와 경합합니다 |

`PAUSED`는 지울 수 있습니다. 중지는 "잠깐 멈춘 상태"이지 진행 중이 아니고, 여기서 막으면
중지한 채 잊힌 회의를 영영 못 지웁니다.

프로젝트 삭제가 `requireAdmin`인 것과 기준이 다릅니다. 프로젝트는 여러 멤버의 회의를 담는
그릇이라 파급이 크고, 회의 하나는 그렇지 않습니다.

## 경합

상태 확인과 DELETE 사이에 회의가 시작될 수 있습니다. `requireNoteMemberForUpdate`로 읽어
비관적 락을 잡습니다 — `StartTranscriptionSessionService`가 같은 락을 잡으므로 두 트랜잭션이
직렬화됩니다.

## 일부러 안 한 것

**heymoa-ai에 삭제를 알리지 않습니다.** heymoa-ai는 별도 Postgres에 `transcript_embeddings`·
`analysis_results`·LangGraph `checkpoints*`를 갖고 있고 server의 `notes`로 향하는 FK가 없어서
CASCADE가 닿지 않습니다.

지금 이벤트를 발행해도 **받는 쪽이 없어 리스너 없는 이벤트만 남습니다.** 그래서 이 이슈에서는
발행하지 않고, 전달 수단과 수신 경로를 [APP-334](https://linear.app/minswon/issue/APP-334)가
함께 정합니다.

기능 회귀는 없습니다 — heymoa-ai의 검색 도구 셋이 모두 server의
`GET /internal/workspaces/{id}/notes`를 경계로 쓰고 캐시하지 않아서, 지워진 노트의 임베딩은
이미 회수되지 않습니다. 남는 것은 디스크의 고아 행뿐입니다.

⚠️ **이벤트 방식은 소급이 안 됩니다.** 이 이슈가 먼저 나가면 그 사이 지워진 노트의 파생
데이터는 이벤트를 못 받습니다. APP-334가 일회성 sweep을 함께 가져야 합니다.

**`DeleteProjectService`의 `ProjectHasNotesException`을 완화하지 않습니다.** 프로젝트를 지우며
회의를 통째로 날리는 것은 별개 결정입니다.

## 계약

```
DELETE /v1/notes/{noteId}
  204  본문 없음
  400  BAD_REQUEST (경로 식별자가 13자리가 아님)
  401  인증 없음 (normalizer가 자동으로 붙임)
  404  NOTE_NOT_FOUND · PROJECT_NOT_FOUND · WORKSPACE_NOT_FOUND
  409  MEETING_IN_PROGRESS
```

**미러는 이 작업 안에서 함께 움직입니다.** `server 코드 → clean openapi3 → docs
`openapi3-server.yml` → web `openapi3.yml` → `pnpm orval``이 한 흐름이고, server 병합보다
미러가 먼저입니다. 여기서 끊으면 배포 창 동안 web이 낡은 계약으로 코드를 생성합니다.

APP-336은 그 계약을 **쓰는** 화면(삭제 모달·진입점)만 맡습니다.
