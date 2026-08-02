# 회의 참여자 (APP-340)

노트에 "누가 그 회의에 있었나"를 기록한다. 지금 노트에 붙은 유일한 사람 정보는
`notes.meeting_started_by_user_id`(회의 시작자) 하나인데, 이건 "누가 녹음 버튼을 눌렀나"이지
참석자가 아니다.

## 정한 것

| 무엇 | 결정 | 왜 |
|---|---|---|
| 참여자 대상 | **워크스페이스 멤버만** | `users`에 이름·이메일·이미지가 이미 있어 아바타와 hover가 공짜다. 계정 없는 외부 참석자는 이름·이메일을 직접 받아야 하고 중복 판정 규칙이 새로 필요하다 |
| 편집 방식 | **전체 교체 한 방** (`PUT`) | web의 선택 UI가 체크박스 목록이라 늘 최종 상태를 안다. add/remove를 나누면 호출자가 안 쓰는 API에 동시성 문제만 생긴다 |
| 회의 상태 게이트 | **없음** | 참여자는 라이프사이클이 아니라 메타데이터이고 수정이 되돌릴 수 있다. 삭제(APP-335)가 `IN_PROGRESS`를 막은 것과 판단이 다른 지점 |
| 권한 | 워크스페이스 멤버 누구나 | 삭제와 같은 기준 |
| 노트 생성 | 생성자를 참여자로 자동 등록 | 빈 목록으로 시작하면 매번 자기부터 체크해야 한다 |

## 화자 분리와 묶지 않는다

실시간 전사의 화자 분리는 아직 진행 중이 아니다. 참여자는 그것과 독립된 메타데이터로 두고,
나중에 화자 분리가 들어와도 이 테이블은 그대로 둔 채 매핑을 따로 단다.

## 스키마

`V19__note_participants.sql`. `note_id`는 **`ON DELETE CASCADE`** — V18(APP-335)이 세운 규칙
그대로다. 빠뜨리면 노트 삭제가 FK 위반으로 실패한다. `NoteDeleteCascadeIT`가 이걸 지킨다.

`user_id`에는 CASCADE를 걸지 않는다. 유저 삭제 흐름이 아직 없고, 생길 때 함께 정한다.

인덱스를 따로 만들지 않았다 — `uk_note_participants_note_user`가 `(note_id, user_id)` 순이라
`note_id` 단독 조회를 그 인덱스가 받는다.

## 읽기는 `users`와 조인한다

`NoteQueryDaoImpl.findParticipantsByNoteIds`는 워크스페이스 멤버 목록이 아니라 `users`와
조인한다. **워크스페이스를 떠난 사람도 그 회의에 있었던 것은 사실**이므로, 멤버십으로 거르면
지난 회의의 참여 기록이 조용히 사라진다.

목록은 노트 ID를 모아 한 번에 긁는다. 노트마다 돌면 목록 하나에 쿼리가 노트 수만큼 나간다.

## 쓰기 검증은 멤버 목록을 통째로 읽는다

`ReplaceNoteParticipantsService`가 `WorkspaceMemberQueryDao.findAllByWorkspaceId`를 그대로
쓴다. 워크스페이스 하나의 멤버 수가 팀 규모라 지금은 이게 가장 싸고, 새 조회 코드가 0줄이다.
수천 명이 되면 `IN` 절 조회로 바꾼다 (코드에 `ponytail:` 주석으로 천장을 적어 뒀다).

## 교체는 지우고 다시 넣는다

`deleteAllByNoteId` 다음 `saveAll`이다. **`deleteAllByNoteId`가 flush까지 한다** — Hibernate는
INSERT를 DELETE보다 먼저 내보내므로, flush 없이 두면 같은 `(note_id, user_id)`를 다시 넣을 때
아직 살아 있는 행과 부딪혀 unique 제약 위반이 난다.

**동시 `PUT`은 노트 비관적 락(`requireNoteProjectForUpdate`)으로 직렬화한다.** 처음에는 "뒤
트랜잭션의 DELETE가 앞을 기다린다"고 봤는데 틀렸다 — 참여자가 비어 있거나 두 요청이 서로 다른
사람을 지우면 **DELETE끼리 겹치는 행이 없어 서로를 막지 못한다.** 그러면 둘 다 INSERT까지 도달해
최종 상태가 A∪B가 되고, 어느 쪽 요청의 목록도 아닌 상태가 남는다 (codex 리뷰 P1).

## 계약

```
PUT /v1/notes/{noteId}/participants   { "userIds": [...] }  → 200 참여자 목록
```

| 상황 | 결과 |
|---|---|
| 멤버가 아닌 유저 포함 | 400 `NOT_WORKSPACE_MEMBER` — 아무것도 지우지 않는다 |
| 노트 없음 / 접근 불가 | 404 |
| 빈 배열 | 200, 전원 제거 |
| 중복 userId | 하나로 접어 저장 |

`userIds`의 **요소 타입과 `maxItems`를 계약에 못 박지 못했다.** REST Docs가 스칼라 배열의 요소
경로(`userIds[]`)를 배열 자체로 해석해 거절하고, docs 지원 코드(`docsField`·`OpenApi3Normalizer`)에
배열 요소·크기 속성이 없다. 문자열용 `maxLength`를 배열에 붙이면 JSON Schema에서 의미가 없어
거짓이 되므로 비워 뒀다. 생성 클라이언트에서 요소가 느슨한 유니온으로 나오지만 `string[]`이
그 유니온에 할당 가능해 web은 정상 동작한다. 지원 코드 보강은 APP-342.

`GET /v1/notes/{noteId}`와 `GET /v1/projects/{projectId}/notes`에 `participants[]`
(`userId`·`name`·`email`·`image`)가 추가된다. `MeetingStartedByResponse`가 `userId`+`name`만
가진 것과 달리 email·image까지 담는 이유는 web이 아바타 hover에 이름·이메일을 띄우고 프로필
이미지를 아바타에 쓰기 때문이다.

## 안 한 것

- 외부(비멤버) 참석자
- 화자 분리 매핑
- heymoa-ai 영향 — 참여자는 검색·분석에 안 쓰인다
