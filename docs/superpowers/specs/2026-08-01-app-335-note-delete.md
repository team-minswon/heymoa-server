# APP-335 노트 삭제

`DELETE /v1/notes/{noteId}`를 만들고 노트를 물리 삭제합니다. 전사·요약·채팅이 함께 사라집니다.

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

FK 7개에 `ON DELETE CASCADE`를 겁니다 (V18). 2단 깊이입니다.

```mermaid
graph TD
    N[notes] --> TS[transcription_sessions]
    TS --> SEG[transcript_segments]
    N --> AJ[analysis_jobs]
    N --> AC[agent_chats]
    AC --> ACM[agent_chat_messages]
    N --> NSC[note_shared_chats]
    NSC --> NSCM[note_shared_chat_messages]
```

**서비스가 자식을 순서대로 지우지 않습니다.** 자식 테이블이 늘 때마다 그 서비스를 고쳐야 하고,
빠뜨려도 컴파일이 안 잡습니다. FK가 스스로 지키게 하고, `NoteDeleteCascadeIT`가 2단까지
실제로 내려가는지 확인합니다.

### 예외 하나 — `agent_chat_approvals`

승인 행만 서비스가 직접 지웁니다. `chat_id`가 `agent_chats`와 `note_shared_chats` 둘 중
하나를 가리키는 **다형 참조**라 FK를 걸 수 없고, 그래서 CASCADE가 닿지 않습니다.

`ToolApprovalRepository.deleteByNoteId`가 두 채팅 테이블을 `UNION ALL`로 훑어 지웁니다.
같은 트랜잭션에서 노트 삭제보다 **먼저** 부릅니다 — 채팅이 CASCADE로 사라진 뒤에는 어느 승인이
그 노트 것이었는지 알 수 없습니다.

안 지우면 요청자 ID와 `summary`가 영구히 남습니다. 물리 삭제라고 말해 놓고 사용자 데이터가
남는 자리라 이것만 예외로 둡니다.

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
