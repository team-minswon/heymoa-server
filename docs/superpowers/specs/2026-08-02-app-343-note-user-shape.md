# APP-343 — 노트 응답의 「사람」을 한 모양으로 합친다

## 무엇이 문제였나

노트 응답에 사람이 두 번 나오는데 모양이 달랐다.

| | 필드 |
|---|---|
| `participants[]` | `userId` · `name` · `email` · `image` |
| `meetingStartedBy` | `userId` · `name` |

web은 진행자 아바타를 그려야 하는데 `image`가 없으니, **같은 `userId`를 `participants`에서 찾아
이미지를 빌려 왔다.** 진행자가 참여자로 등록돼 있지 않은 회의에서는 빌릴 데가 없어 이름 첫 글자
fallback으로 떨어졌고, 툴팁의 이메일 줄도 사라졌다. 목록에서 어떤 행은 얼굴이 보이고 어떤 행은
글자만 보이는 것이 그 증상이다.

`MeetingStarterHandler`는 `userDao.findCurrentUserInfo()`로 **email·image를 이미 받아 놓고 버리고**
있었고, `NoteQueryDaoImpl`의 목록 쿼리도 `users`를 이미 조인해 두고 `user.name`만 뽑고 있었다.
없어서 못 준 게 아니라 담을 자리가 없었던 것이다.

## 무엇을 정했나

**두 필드를 더하는 대신 타입을 하나로 합쳤다.**

```
MeetingStartedBy(userId, name)              삭제
NoteParticipantInfo(userId, name, ...)  →   NoteUserInfo(userId, name, email, image)
MeetingStartedByResponse                    삭제
NoteParticipantResponse                 →   NoteUserResponse
```

`meetingStartedBy`와 `participants[]`가 같은 타입을 쓴다. 같은 사람을 두 모양으로 내보내면
그 차이를 화면이 메우게 되고, 이번 버그가 정확히 그 메움이 실패한 자리였다.

이름을 `NoteUser*`로 중립화한 이유는 시작자가 참여자가 아닐 수 있기 때문이다 —
`NoteParticipantResponse`를 그대로 시작자에 쓰면 타입 이름이 거짓말을 한다.

## 무엇을 일부러 안 했나

- **`users` 테이블 조회를 공용 컴포넌트로 빼지 않았다.** 지금 시작자는 목록에서 left join,
  단건에서 `UserDao` 두 경로로 오는데, 둘 다 짧고 각자 자기 쿼리 안에서 자연스럽다.
  합칠 이유가 생기면 그때 합친다.
- **`NoteProjection`을 중첩 구조로 바꾸지 않았다.** Querydsl `@QueryProjection`은 평평한 생성자가
  자연스러워서 `meetingStartedBy{Id,Name,Email,Image}` 넷을 평평하게 두고, null 판단만
  `NoteProjection.toStarter()` 한 곳에 모았다.
- 마이그레이션 없음. 새 컬럼이 아니라 이미 있는 `users` 컬럼을 응답에 싣는 것뿐이다.

## 계약 변화

`GET /v1/notes/{noteId}` · `GET /v1/projects/{projectId}/notes`의 `meetingStartedBy`에
`email`(non-null) · `image`(nullable)가 required로 추가된다.

응답에 필드가 느는 것이라 기존 클라이언트는 깨지지 않는다. web은 빌려오기 우회를 걷어낸다.

## 검증

`NoteQueryDaoIT`에 **시작자를 참여자로 등록하지 않은** 노트를 만들고 `meetingStartedBy`가
email·image까지 찬 채로 오는지 단언한다. 이 조건이 바로 버그가 보이던 조건이다.
