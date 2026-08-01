# APP-335 codex 리뷰 기록

`codex exec review --base dev` 4회차.

## 1회차 — P1 둘, P2 하나

| 라벨 | 지적 | 처리 |
|---|---|---|
| P1 | `agent_chat_approvals` 행이 노트와 함께 안 지워진다 | 고침 (2회차에서 방법을 바꿈) |
| P1 | 계약 미러를 별도 이슈로 미루지 말 것 | 고침 — docs·web 미러를 같은 흐름에 넣음 |
| P2 | DELETE의 400 응답이 계약에 없다 | 고침 — `deleteNote_BadRequest` 케이스 추가 |

승인 행 지적이 맞았다. `chat_id`가 `agent_chats`와 `note_shared_chats` 둘 중 하나를 가리키는
다형 참조라 FK가 없고, V18의 CASCADE가 닿지 않는다. 처음에는 서비스가 삭제 직전에
`deleteByNoteId`로 지우게 했다.

## 2회차 — P1 둘

| 라벨 | 지적 | 처리 |
|---|---|---|
| P1 | 승인 등록이 별도 트랜잭션이라 `deleteByNoteId`로는 경합을 못 막는다 | 고침 — V18에 `note_id` FK를 달아 DB가 막게 함 |
| P1 | 계약 미러 (재지적) | 이미 로컬에 있음 — codex는 server 레포만 봐서 못 본다 |

**첫 수정이 불충분했던 것이 이 리뷰의 핵심 소득이다.** SSE 릴레이가 별도 트랜잭션에서 승인을
등록하므로, 삭제 서비스가 먼저 지워도 그 뒤 도착한 요청이 FK도 락도 없이 들어간다. 서비스
호출로는 원리적으로 못 막고 FK만이 막는다.

그래서 `deleteByNoteId`를 지우고 `agent_chat_approvals.note_id` + `notes` FK로 바꿨다.
`insertIfAbsent`도 `VALUES` 대신 두 채팅 테이블 `UNION`의 `SELECT`로 바꿔 `note_id`를 채우고,
채팅이 없으면 0행이 되게 했다.

## 3회차 — P2 둘

| 라벨 | 지적 | 처리 |
|---|---|---|
| P2 | FK 예외를 실제 트랜잭션 밖에서 처리하라 | 고침 — `insertIfAbsent`를 `REQUIRES_NEW`로 |
| P2 | 노트 기반 채팅 생성도 삭제와 직렬화하라 | 고침 — `CreateAgentChatHandler`가 `requireNoteMemberForUpdate`를 씀 |

첫 지적에서 **내 주석이 거짓말이었다.** "여기는 트랜잭션 밖이라 잡을 수 있다"고 적었는데
`ToolApprovalEventHandler.handle`은 `@Transactional`이다. 같은 트랜잭션에서 FK 위반을 잡으면
rollback-only가 남아 커밋에서 `UnexpectedRollbackException`이 나고 SSE가 끊긴다.

## 4회차 — P2 하나, 후속 이슈로

| 라벨 | 지적 | 처리 |
|---|---|---|
| P2 | 삭제된 채팅의 승인 이벤트가 클라이언트로 전달된다 | **안 고침** — 후속 이슈 |

삭제 경합에서 `register`가 `null`을 돌려줘도 두 릴레이는 이벤트를 그대로 passthrough하므로,
저장되지 않은 승인 카드가 화면에 뜨고 누르면 404가 된다.

**이번 범위에서 안 고친 이유**는 `handle`의 반환이 지금 2상태(등록한 approvalId / null)인데,
null이 "중복 재수신"과 "부모 채팅 유실" 둘을 겸하기 때문이다. 구분하려면 반환 계약을 3상태로
바꾸고 릴레이 둘을 같이 고쳐야 한다. 반면 증상은 **그 노트가 이미 사라진 스트림**에서만 나고,
그 화면은 어차피 다음 조회에서 404다.

후속 이슈 APP-338로 옮겼다.
