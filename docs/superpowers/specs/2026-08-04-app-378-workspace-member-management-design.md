# APP-378 — 워크스페이스 멤버 역할 변경·추방·나가기 설계

날짜: 2026-08-04 · 이슈: [APP-378](https://linear.app/minswon/issue/APP-378)

- 대상 저장소: `heymoa-server`(백엔드), `heymoa-web`(프론트엔드)
- 기반: APP-63 초대 MVP, APP-148 이메일 초대 확대. APP-63이 "강퇴는 보류"로 미뤄둔 나머지 반쪽이다
- 상태: 승인됨 (구현 전)

## 1. 목표와 범위

멤버 탭이 멤버를 보여주기만 한다. 초대 시 정한 역할이 영구히 고정되고, 팀을 떠난 사람을
내보낼 방법도 본인이 나갈 방법도 없다.

**멤버십 행 하나가 워크스페이스의 모든 문을 지킨다** — `WorkspaceAccessHandler`뿐 아니라
`NoteAccessHandler`도 `workspace_members`를 직접 본다. 그래서 내보낼 방법이 없다는 것은
퇴사자가 회의 기록·전사·에이전트 챗에 계속 접근한다는 뜻이다.

**포함**: 역할 변경(ADMIN↔MEMBER), 추방, 본인 나가기, "ADMIN 최소 1명" 불변식과 그것을
지키는 동시성 제어, 웹 멤버 탭 반영.

**제외(보류)**: `OWNER` 역할, 워크스페이스 삭제, 추방 이력 보관(소프트 삭제), 추방·역할 변경
알림, 떠난 사람의 데이터 삭제, 일괄 조작.

## 2. 확정된 제품 규칙

- **`OWNER`를 만들지 않는다.** "워크스페이스에 ADMIN이 최소 1명"이라는 불변식이 그 자리를
  대신한다. **소유권 이전 = 상대를 ADMIN으로 올리고 내가 나간다**(호출 2번). 전용 API를 두지
  않는 이유는 역할 변경 API가 이미 그 절반을 하기 때문이다.
  - `OWNER`는 APP-55에서 한 번 만들었다가(PR #73) 그때 초대 작업을 통째로 되돌리면서 같이
    빠졌다. 그 코드는 `dev`에 없고 되살릴 대상도 아니다. 이 설계는 현재 `dev` 기준이다
- **자기 강등을 허용한다.** 마지막 ADMIN만 아니면 된다. 소유권 이전 후 내려오는 흐름에 필요하다
- **추방 경로에 자기 자신을 넣는 것은 거부한다**(400). 결과가 나가기와 같더라도, 엔드포인트를
  둘로 나눈 이유가 "권한 규칙 하나씩"인데 겸용을 허용하면 그 이유가 흐려진다. 그리고 웹의
  실수를 조용히 성공시키지 않는다
- **멤버십 행만 지운다.** 개인 AI 대화·공유 챗 발화·노트 참여 기록·회의 시작자 표시는 그대로
  둔다. 멤버십이 사라지면 접근은 이미 끊기고, 되돌릴 수 없는 삭제를 할 이유가 없다. 재초대하면
  그대로 복구된다
- **알림을 보내지 않는다.** 목록에서 워크스페이스가 사라지는 것으로 드러난다. `NotificationType`
  추가는 계약 변경이라(벨 UI가 "행동 없는 알림"을 처음 다루게 된다) 필요해질 때 별도로 한다
- 같은 역할로 역할 변경을 요청하면 변경 없이 성공한다(멱등)

## 3. API 계약

| 메서드 | 경로 | 권한 |
|---|---|---|
| `PATCH` | `/v1/workspaces/{workspaceId}/members/{userId}` | ADMIN |
| `DELETE` | `/v1/workspaces/{workspaceId}/members/{userId}` | ADMIN |
| `DELETE` | `/v1/workspaces/{workspaceId}/members/me` | 멤버 누구나 |

경로 식별자는 **`userId`**다. 멤버 목록(`WorkspaceMemberResponse`)이 `userId`를 노출하고
멤버십 TSID는 내보내지 않으므로, 웹이 이미 들고 있는 값이 그대로 쓰인다.

`PATCH` 요청 본문은 `{"role": "ADMIN" | "MEMBER"}`이고 **응답은 204**다. 셋 다 본문이 없다.

응답으로 갱신된 멤버를 돌려주지 않는 이유는 둘이다. `WorkspaceMemberResponse`의 `name`·`email`·
`image`는 `users` 조인에서 오는데(`WorkspaceMemberProjection`), 서비스가 들고 있는 것은
`WorkspaceMember` 엔티티뿐이라 응답을 만들려면 조회를 한 번 더 해야 한다. 그리고 웹은 어차피
멤버 목록을 무효화해 다시 받으므로 그 본문을 쓰지 않는다.

`/members/me`는 정적 경로라 Spring이 `{userId}`보다 먼저 매칭한다.

`POST .../remove` 같은 명령형을 쓰지 않는다 — 멤버는 실제로 지워지는 리소스라 `DELETE`가 맞다.
기존 초대 API가 `POST .../accept`인 것은 초대가 지워지지 않고 **상태만 전이**하기 때문이다.

## 4. 도메인과 서비스 구조

**도메인.** `WorkspaceMember.role`이 지금 `val`이라 바꿀 수 없다. `var ... protected set` +
`changeRole(role)`로 연다 — `Workspace`·`Project`·`Note`가 쓰는 패턴 그대로다. 마이그레이션은
없다. 컬럼도 인덱스도 그대로고 Kotlin 쪽만 가변이 된다.

**서비스 셋.** 유스케이스가 셋이니 클래스도 셋이다.

| 클래스 | 무엇 |
|---|---|
| `ChangeWorkspaceMemberRoleService` | 역할 변경 |
| `RemoveWorkspaceMemberService` | 추방 |
| `LeaveWorkspaceService` | 나가기 |

**핸들러 하나.** 셋이 공유하는 불변식 로직은 `Handler`로 내린다 — `Service → Service` 직접
호출이 금지돼 있다.

```
WorkspaceMemberChangeHandler
  lock(workspaceId)                          workspaces 행을 FOR UPDATE로 잡는다
  requireAdminRemains(member)                 그 멤버가 ADMIN에서 빠져도 1명 남는가
  repointDefaultWorkspace(userId, leftId)    떠난 곳이 기본이었으면 옮긴다 (§7.2)
```

**리포지토리에 새로 생기는 것** — `WorkspaceRepository.findByIdForUpdate`,
`WorkspaceMemberRepository.delete`, `WorkspaceMemberRepository.countByWorkspaceIdAndRole`,
그리고 재지정 대상을 고를 조회 하나. 전부 지금 없다.

## 5. 동시성 — 왜 락인가

이 설계에서 가장 중요한 자리다.

ADMIN이 A·B 둘뿐인 워크스페이스에서 **A가 B를 강등하는 요청과 B가 A를 강등하는 요청이 동시에**
들어오면, 두 트랜잭션이 각각 "지금 ADMIN이 2명"을 읽고 둘 다 통과한다. 결과는 **ADMIN 0명**이다.
그러면 초대도 역할 변경도 추방도 할 수 없는 워크스페이스가 남고, **앱 안에서는 복구가 불가능하다**
(DB를 직접 고쳐야 한다). 추방·나가기도 같은 모양이다.

**세 서비스 모두 `workspaces` 행 락을 가장 먼저 잡는다. 권한 검사보다 앞이다.** 검사와 변경
사이에 다른 트랜잭션이 끼면 막으려던 레이스가 그대로 열린다.

같은 이유의 선례가 이 레포에 있다 — `NoteAccessHandler.requireNoteProjectForUpdate`가 참여자
전체 교체에서 노트 행을 잡는다. 그 주석이 설명하는 상황과 구조가 같다.

**대안을 버린 이유**

- *대상 멤버십 행만 락* — A와 B가 **서로 다른 행**을 잠그므로 위 시나리오를 막지 못한다
- *DB 제약* — "최소 1명"은 행 사이의 조건이라 유니크 인덱스로 표현되지 않는다. 부분 유니크로
  표현되는 것은 "**최대** 1명"이고 우리가 필요한 것의 반대다
- *락 없이 개수만 확인* — 창이 좁아 자주 터지지는 않겠지만, 터지면 되돌릴 수 없다

락 비용은 사실상 없다. 멤버십 변경은 드물고, 직렬화되는 것은 **같은 워크스페이스** 안에서뿐이다.

## 6. 규칙과 에러

**검사 순서**

| | |
|---|---|
| 역할 변경 | 락 → 요청자 ADMIN → 대상이 멤버인가 → **MEMBER로 내리는 경우** 남는 ADMIN 확인 → `changeRole` |
| 추방 | 락 → 요청자 ADMIN → **대상 ≠ 본인** → 대상이 멤버인가 → 남는 ADMIN 확인 → 삭제 → 대상의 기본 워크스페이스 재지정(§7.2) |
| 나가기 | 락 → 본인이 멤버인가 → 남는 ADMIN 확인 → 삭제 → 본인의 기본 워크스페이스 재지정(§7.2) |

**에러**

| 코드 | `AppErrorType` | 언제 |
|---|---|---|
| 403 | `WORKSPACE_ACCESS_DENIED` (기존) | 요청자가 ADMIN이 아니다 |
| 404 | `WORKSPACE_NOT_FOUND` (기존) | 요청자가 그 워크스페이스의 멤버가 아니다. 존재를 숨긴다 |
| 404 | `WORKSPACE_MEMBER_NOT_FOUND` (신규) | 워크스페이스는 있고 **대상만** 멤버가 아니다 |
| 409 | `LAST_WORKSPACE_ADMIN` (신규) | 마지막 ADMIN을 강등·추방·나가기 하려 한다 |
| 400 | 기존 `IllegalArgumentException` 핸들러 | 추방 경로에 자기 자신을 넣었다 |

400은 예외 클래스를 새로 만들지 않는다. `require(targetUserId != actorUserId) { ... }` 한 줄이면
`GlobalExceptionHandler`가 `BAD_REQUEST`로 받는다.

## 7. 엣지 케이스

1. **개인 워크스페이스** — 가입 시 자동 생성되고 본인이 유일 ADMIN이라, 불변식이 나가기를
   **자동으로** 막는다. 별도 규칙을 만들지 않는다. 이것이 `OWNER` 없이 가는 방식의 부수 효과다
2. **`User.defaultWorkspaceId`** — 떠난 곳이 그 사람의 기본이면 **가장 먼저 합류한 워크스페이스**
   (멤버십 `createdAt` 오름차순 첫 번째)로 옮긴다. 대개 가입 시 만들어진 개인 워크스페이스라
   돌아갈 자리로 자연스럽다. **남은 것이 없으면 그대로 둔다** — 웹이 이미
   `items.find(isDefault) ?? items[0]` 폴백과 "워크스페이스가 필요합니다" 화면을 갖고 있다
   (`auth-callback-client.tsx`). 0개가 되는 경로는 드물지만 있다: 개인 워크스페이스에 누굴
   초대해 ADMIN으로 올린 뒤 그 사람이 나를 추방하는 경우
   - `workspace` 패키지가 `User`를 건드리는 것은 선례가 있다 — `ChangeDefaultWorkspaceService`가
     `UserRepository`를 직접 주입받아 쓴다. `Service → Service` 금지에 걸리지 않게 같은 방식을
     따르고, 재지정 로직은 세 서비스 중 둘이 공유하므로 `WorkspaceMemberChangeHandler`에 둔다
3. **보고 있던 중 추방** — 다음 요청이 404로 떨어진다. 웹은 워크스페이스 404를 받으면 목록으로
   돌려보낸다. 구현 시 현재 웹의 워크스페이스 404 처리를 먼저 확인한다
4. **재초대** — 추방한 사람을 다시 초대할 수 있어야 한다. 초대 유니크가 PENDING 기준이고
   멤버십도 지워졌으므로 **별도 처리 없이 된다**. `AlreadyWorkspaceMemberException`도 더 이상
   해당하지 않는다
5. **대기 중 초대가 있는 사람의 추방** — 멤버가 아닌 사람은 추방 대상이 아니다(404). 대기 중
   초대를 없애는 것은 기존 초대 취소 API가 한다

## 8. 웹

`components/settings/members-settings.tsx`가 이미 `canManage = myRole === "ADMIN"`을 계산하고
멤버 행을 그린다. 그 위에 얹는다.

- 멤버 행: ADMIN이 보면 역할 드롭다운 + 추방 버튼. **자기 행에는 추방 버튼을 그리지 않는다**
  (서버도 400으로 막지만 UI에서 먼저 없앤다)
- 하단에 "워크스페이스 나가기". 역할과 무관하게 모두에게 보인다
- 추방·나가기는 되돌릴 수 없으므로 확인을 한 번 받는다
- 409 문구: "마지막 관리자는 나갈 수 없습니다. 다른 멤버를 관리자로 지정한 뒤 다시 시도하세요."
- **자기를 MEMBER로 강등한 직후** 관리 UI가 사라져야 한다. `canManage`가 멤버 목록에서 나오므로
  목록 무효화만으로 된다
- **나가기 성공 후** 남은 워크스페이스로 이동한다. `auth-callback-client`의
  `items.find(isDefault) ?? items[0]` 규칙을 그대로 쓴다
- 재조회는 `onSettled`로 건다. APP-187에서 배운 자리다 — 실패해도 서버 상태는 이미 바뀌었을
  수 있다

## 9. 테스트

| 층 | 무엇 |
|---|---|
| 단위 | `WorkspaceMemberTest` — `changeRole` |
| Docs | `WorkspaceMemberDocsTest` — 3 엔드포인트 + 403·404·409 스니펫 |
| **동시성 IT** | 두 ADMIN이 **서로를 동시에** 강등 → 하나만 성공하고 ADMIN이 1명 남는다 |
| 인수 | `WorkspaceMembershipAcceptanceTest` — 초대 → 수락 → 승격 → 원래 관리자 나가기 → 목록에서 사라짐. 떠난 곳이 기본이었으면 재지정됐는지도 같이 단언한다 |
| 웹 vitest | 역할별 렌더, 역할 변경, 추방, 나가기, 409 문구 |

**API 층을 만들지 않았다 (2026-08-04, 구현 중 결정).** 이 표는 처음에 `WorkspaceMemberControllerApiTest`에
권한·404·자기추방 400을 할당했는데, `support/docs/AGENTS.md`가 **"검증 400·인가 403·핵심 업무 예외는
DocsTest가 정본이다. ApiTest에서 같은 것을 다시 확인하면 훨씬 비싼 값(풀스택 + DB)을 치르고 같은 사실을
얻는다"**고 못박고 있다. 할당했던 셋이 정확히 그 목록이라 DocsTest로 갈음했다. 업무 규칙은
`WorkspaceMemberChangeIT`가 본다.

**동시성 IT를 빼지 않는다.** 이 설계 전체가 그 한 가지를 막으려고 락을 잡는 것이라, 그 테스트가
없으면 락이 실제로 도는지 아무도 모른다. 두 스레드가 각각 트랜잭션을 열고 서비스를 동시에
호출해, 하나는 성공·하나는 409이며 최종 ADMIN 수가 1인 것을 단언한다.

## 10. 서브이슈 분할

계약 핸드오프가 서버 → 웹 방향이므로 `blockedBy` 체인으로 묶는다.

| 순서 | 범위 |
|---|---|
| 1 | **서버 전체** — 도메인·핸들러·서비스 3개·컨트롤러·계약(DocsTest)·동시성 IT·인수 테스트 |
| 2 | **웹 관리 조작** — 멤버 탭 역할 드롭다운 + 추방 (계약 핸드오프 포함) |
| 3 | **웹 나가기** — 나가기 버튼·확인·409 문구·성공 후 이동, 추방당한 뒤 404 처리 |

서버를 쪼개지 않는 이유는 도메인 한 줄·핸들러 하나·서비스 셋이 **같은 불변식 하나**를 두고
움직이기 때문이다. 나눠도 앞 조각만으로는 아무것도 검증되지 않는다.

웹을 둘로 나누는 것은 같은 파일(`members-settings.tsx`)을 건드리므로 **순차로 진행한다.**
한 이슈로 합쳐도 되지만, 관리자 조작과 본인 나가기는 권한도 흐름도 달라 리뷰가 갈리는 편이 낫다.
