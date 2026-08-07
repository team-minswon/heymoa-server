# 기본 워크스페이스를 걷어내고 「마지막 방문」으로 대체한다

APP-404 (부모 APP-401). 2026-08-07.

## 무엇을 정했나

`users.default_workspace_id`와 그에 딸린 엔드포인트·재지정 로직·응답 필드를 전부 지운다.
「로그인 후 어디로 갈지」는 **브라우저의 마지막 방문 기록**(heymoa-web `localStorage`)으로 옮긴다.

서버는 이 값을 읽지도 쓰지도 않는다. 서버가 하는 일은 **워크스페이스 목록을 합류한 순서로 주는
것**까지이고, 어디를 열지는 클라이언트가 고른다.

## 왜

이 컬럼이 사는 값은 하나였다 — 「어디로 갈지」. heymoa-web의 다섯 자리가 전부 같은 한 줄을
쓰고 있었고(`find(isDefault) ?? items[0]`), 그 폴백이 이미 같은 답을 갖고 있었다.
그 하나를 위해 컬럼·엔드포인트·재지정 핸들러·설정 화면 둘이 붙어 있었다.

그러면서 두 가지를 못 지켰다.

**1. 「기본은 내가 멤버인 워크스페이스」를 강제하지 못한다.** 이것은 `users` × `workspace_members`
사이의 조건이라 `workspaces`를 가리키는 FK로는 표현되지 않는다. 컬럼이 NOT NULL이라
`WorkspaceMemberChangeHandler.repointDefaultWorkspace`는 **옮길 곳이 없으면 그대로 뒀고**,
마지막 워크스페이스에서 추방된 사용자는 접근도 못 하는 워크스페이스를 계속 가리켰다.
`AcceptWorkspaceInvitationService`도 이 유령을 고치지 않아, 나중에 초대로 들어와도 유지됐다.

**2. 워크스페이스를 지울 수 없다.** 그것을 기본으로 가진 사용자를 먼저 옮겨야 하는데, 옮길 곳이
없는 사용자는 옮길 수 없다. 지금 스키마는 「워크스페이스는 영원하다」를 하드코딩하고 있었다.

## 대안과 기각 이유

| 안 | 기각 이유 |
|---|---|
| 컬럼을 nullable로 바꾸고 `ON DELETE SET NULL` | 유령은 사라지지만 「행 사이 조건을 앱이 지킨다」는 냄새가 남는다. 나가기·추방·삭제마다 재지정을 손으로 불러야 한다 |
| `workspace_members.is_default` + 유저당 부분 유니크 | 불변식이 스키마로 강제되고 CASCADE가 정리해 준다. **이쪽이 정직하지만**, 그래도 설정 화면 둘과 전역 뮤테이션 잠금 훅은 그대로 남는다 |
| **기능 자체를 삭제** ← 채택 | 위 둘이 사는 것은 결국 「어디로 갈지」 하나다. Slack·Notion·Linear가 쓰는 마지막-방문 방식이 「10개 중 늘 이거」인 사람에게도 더 잘 맞는다 — 실제로 쓰는 곳으로 가기 때문 |

## 계약 변경

**제거**

- `PUT /v1/users/me/default-workspace` (`changeDefaultWorkspace`)
- `ChangeDefaultWorkspaceRequest` · `ChangeDefaultWorkspaceResponse`
- `WorkspaceResponse` · `WorkspaceListResponse` · `CreateWorkspaceResponse`의 `isDefault`
- 초대 수락 description의 「기본 워크스페이스는 바뀌지 않는다」

**추가 (문구만)**

- `getWorkspaces` description에 정렬 기준을 적었다 — 「합류한 순서로 조회한다」

**소비자**: `isDefault`는 heymoa-web 전용이다. heymoa-ai는 한 번도 쓰지 않는다(전수 확인).

**배포 순서 제약 없음.** 없는 필드에 `find(isDefault)`는 `undefined`가 되고 web의 `?? items[0]`
폴백이 받는다. 어느 쪽이 먼저 나가도 된다.

## 정렬을 바꾼 이유

`WorkspaceQueryDaoImpl`의 정렬이 `defaultOrder → workspace.createdAt`이었다. 기본을 없애면
남는 것이 `workspace.createdAt`인데, 그러면 **남이 오래전에 만든 워크스페이스가 내 목록 맨 위로
온다.** 기본이 0번에 고정돼 가려져 있던 문제다.

`workspaceMember.createdAt`(합류 순)으로 바꿨다. 목록 순서는 사이드바 스위처에서 그대로 드러나는
**관찰 가능한 동작**이라 계약 description에도 적었다. `WorkspaceQueryDaoIT`가 「먼저 만든
워크스페이스에 나중에 합류」시켜 정면으로 검증한다.

## 스키마 변경

`V24__drop_default_workspace.sql` — 제약을 먼저 지우고 컬럼을 지운다.

**되돌릴 수 없다.** 값은 보존하지 않고 버린다. 남길 컬럼을 두지 않은 이유는 그 값을 되살릴
코드가 함께 사라지기 때문이다 — 대체물을 서버가 읽지 않으므로 아무도 조회하지 않는 컬럼이 된다.
잃는 것은 명시적 선택뿐이고, 그 사용자는 다음 로그인에서 목록 첫 항목으로 가며 한 번 이동하면
브라우저가 기억한다. forward-fix 절차는 SQL 주석에 적었다.

## 함께 죽는 것

`WorkspaceMemberRepository.findOldestOtherMembership`은 재지정 전용이라 인터페이스·구현·JPA
파생 쿼리가 함께 사라진다. `WorkspaceMemberChangeHandler`의 `userRepository` 의존도 빠진다.

**`lock`과 `requireAdminRemains`는 그대로 둔다.** 「워크스페이스에 ADMIN 최소 한 명」 불변식은
이 이슈와 무관하다.

테스트 픽스처 `Fixtures.user(workspace, …)`의 첫 인자는 `defaultWorkspaceId`를 채우려고만
있었다. 60개 호출부 중 절반이 그 인자 하나 때문에 버려지는 워크스페이스를 만들고 있어 시그니처를
`user(name, email)`로 줄였다.

## 일부러 안 한 것

| | 왜 |
|---|---|
| 워크스페이스 삭제 | 이 이슈가 길을 열어 줄 뿐이다. `workspaces`를 참조하는 FK 6개에 `ON DELETE CASCADE`가 하나도 없어 별도 작업이다 |
| 「마지막 멤버 나가기 = 삭제」 | 위와 같이 별도. 지금은 혼자인 워크스페이스를 없앨 방법이 없다는 문제가 남는다 |
| `Workspace.createDefault()` 개명 | 여기서 "default"는 「사용자의 기본 워크스페이스」가 아니라 가입 시 이름 규칙(`{이름}'s 워크스페이스`)이다. 같은 단어를 다른 뜻으로 방금 지웠으니 `createInitial` 쪽이 덜 헷갈리겠지만, 동작이 같은 개명이라 범위에서 뺀다 |
| `workspace_members.is_default`로의 이전 | 위 표의 둘째 안. 기능을 지우기로 했으므로 필요 없다 |

## 검증

`./gradlew spotlessCheck build` — 925 tests.
`./gradlew clean openapi3` 산출물에 `isDefault`·`default-workspace` 0건.
`docs/develop/MVP2/contracts/openapi3-server.yml` 미러 갱신 — 경로 39(public 36 / internal 3).
