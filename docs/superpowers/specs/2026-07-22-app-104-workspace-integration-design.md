# APP-104 — 연동 워크스페이스 스코프 재작업 설계

날짜: 2026-07-22
이슈: [APP-104](https://linear.app/minswon/issue/APP-104) (재작업 대상: APP-68 산출물)
계약: `docs/contracts/heymoa-server.v2-draft.openapi.yml` WorkspaceIntegration 4경로

## 목표

APP-68의 **개인 단위 OAuth 연동**(user ↔ provider)을 기획 v2의 **워크스페이스 자산**(workspace ↔ provider)으로 재작업한다.
연결/해제는 ADMIN, 상태 열람은 MEMBER, 채팅의 tool_credentials는 워크스페이스 토큰이 된다.

## 검토 중 발견한 계약 정정 (v2-draft 수정 필요)

### ① 콜백 경로는 워크스페이스 경로가 될 수 없다

v2-draft는 콜백을 `/v1/workspaces/{workspaceId}/integrations/{provider}/callback`으로 정의했지만,
OAuth provider(특히 Linear)는 **사전 등록된 redirect URI와 정확히 일치**해야 한다.
경로에 workspaceId가 들어가면 워크스페이스마다 URI를 등록해야 하므로 동작 불가.

→ **콜백은 기존 고정 경로 `/v1/integrations/{provider}/callback` 유지** (permitAll).
workspaceId는 서명된 OAuth `state`에 실어 콜백에서 복원한다. (state는 이미 HMAC 서명 + nonce 쿠키 검증 구조)

### ② 에러 코드는 서버 기존 관례를 따른다

v2-draft의 `NOT_WORKSPACE_MEMBER`(403)/`NOT_WORKSPACE_ADMIN`(403)은 존재하지 않는 코드다.
`WorkspaceAccessHandler`의 확립된 의미론:

| 상황 | 예외 | 응답 |
|---|---|---|
| 워크스페이스 비멤버 (또는 워크스페이스 없음) | `WorkspaceNotFoundException` | **404 `WORKSPACE_NOT_FOUND`** (존재 은닉) |
| 멤버지만 ADMIN 아님 | `WorkspaceAccessDeniedException` | **403 `WORKSPACE_ACCESS_DENIED`** |

### ③ provider enum에서 SLACK 제외

서버 `ToolProvider`는 LINEAR/GITHUB뿐이고 Slack은 APP-104 범위 밖 → draft enum을 `["LINEAR","GITHUB"]`로 축소 (추가 시점에 확장).

## API (정정 반영 최종형)

| 메서드·경로 | operationId | 권한 | 응답 |
|---|---|---|---|
| GET `/v1/workspaces/{workspaceId}/integrations` | getWorkspaceIntegrations | MEMBER | 200 `{integrations:[{provider,connected,connectedBy,connectedAt}]}` / 401 / 404 |
| GET `/v1/workspaces/{workspaceId}/integrations/{provider}/authorize` | startWorkspaceIntegration | ADMIN | 302 + nonce 쿠키 / 401 / 403 / 404 |
| GET `/v1/integrations/{provider}/callback` | completeWorkspaceIntegration | permitAll (state+nonce 검증) | 302 → web 연동 설정 화면 |
| DELETE `/v1/workspaces/{workspaceId}/integrations/{provider}` | disconnectWorkspaceIntegration | ADMIN | 204 / 401 / 403 / 404(`INTEGRATION_NOT_FOUND`) |

`connectedBy`는 연동한 유저의 표시 이름 (users 조인), `connectedAt`은 연동 행 생성 시각.

## 스키마 (V9 마이그레이션)

기존 개인 연동 데이터는 워크스페이스로 의미 있게 매핑할 수 없다(한 유저가 여러 워크스페이스 소속 가능).
이슈 결정대로 **드랍**: `DROP TABLE tool_connections` 후 재생성.

```sql
CREATE TABLE tool_connections (
  id                      VARCHAR(13) PK,
  workspace_id            VARCHAR(13) NOT NULL FK→workspaces,
  provider                VARCHAR(20) NOT NULL,
  connected_by_user_id    VARCHAR(13) NOT NULL FK→users,
  encrypted_access_token  TEXT NOT NULL,
  encrypted_refresh_token TEXT,
  access_token_expires_at TIMESTAMP,
  scope                   VARCHAR(500),
  created_at / updated_at,
  UNIQUE (workspace_id, provider)
)
```

## 컴포넌트 변경

- **`ToolConnection`**: `userId` → `workspaceId` + `connectedByUserId`. 나머지 토큰 필드·`updateTokens`·만료 판정 유지.
- **`OAuthState`**: `workspaceId` 추가 (`userId`는 connectedBy 기록·콜백 재검증용으로 유지).
- **`StartToolConnectionService`**: `WorkspaceAccessHandler.requireAdmin` 선행 → state에 workspaceId 포함.
- **`CompleteToolConnectionService`**: state 복원 후 **ADMIN 재검증**(authorize~콜백 사이 권한 변동/오래된 state 대비) → upsert(workspaceId, connectedByUserId).
- **`DisconnectToolService`** / **`GetToolConnectionsService`**: requireAdmin / requireMember + workspaceId 기준 조회.
- **`ToolConnectionQueryDao`**: workspaceId 기준, users 조인으로 connectedBy 이름 projection.
- **`GetToolAccessTokenHandler`**: `(userId, provider)` → `(workspaceId, provider)`. refresh·재암호화·비관적 락 흐름 유지.
- **`ToolCredentialsHandler`**: `build(workspaceId: String?)`. null이면 빈 credentials.
- **`RelayAgentChatMessageService`**: chat.noteId → note.projectId → project.workspaceId로 워크스페이스 도출 후 build.
  noteId가 없는 채팅(워크스페이스 스코프)은 **APP-106에서 agent_chats에 workspaceId가 생기기 전까지 빈 credentials** — 알려진 갭으로 기록.
- **Controller**: `IntegrationController` 경로 재배치. 콜백의 nonce 쿠키 path는 `/v1/integrations` 유지(고정 콜백 경로가 수신 가능).

## 에러 처리

- authorize/disconnect: 비멤버 404, 비ADMIN 403 (위 표).
- 콜백 실패(서명/nonce 불일치, ADMIN 아님, code 교환 실패): 기존과 동일하게 web redirect `?status=error` — 콜백은 브라우저 리다이렉트 흐름이라 JSON 에러를 반환하지 않는다.
- 토큰 refresh 실패: 기존 `OAUTH_REAUTH_REQUIRED`(409) 유지.

## 테스트

- DocsTest 재작업: 성공 + 401 + 403(비ADMIN) + 404(비멤버·INTEGRATION_NOT_FOUND) 문서화. 문서 식별자 `{operationId}_...` 규칙.
- IT 재작업: Start/Complete/Disconnect/Get 서비스 + GetToolAccessTokenHandler를 워크스페이스 기준으로. 콜백 ADMIN 재검증·동시 콜백 upsert 경합 케이스 유지.
- Relay 흐름: noteId 있는 채팅이 워크스페이스 토큰을 동봉하는지, noteId 없으면 빈 credentials인지.

## 성공 기준 (이슈 그대로)

- ADMIN 연결/해제, MEMBER 열람 (403 케이스 포함 DocsTest)
- 채팅 요청 시 tool_credentials가 워크스페이스 토큰으로 동봉
- 기존 개인 연동 데이터는 드랍 마이그레이션
- `./gradlew build openapi3` 통과, 생성 스펙에 신규 경로 반영

## 실행 방식

**inline (superpowers:executing-plans)** — 기존 패턴의 기계적 재배치 위주, 마이그레이션은 drop+create로 단순, 동시성 신규 없음. 계약 정정 2건은 구현 전 docs repo에서 선반영.
