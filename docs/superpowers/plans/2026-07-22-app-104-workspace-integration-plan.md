# APP-104 — 연동 워크스페이스 스코프 재작업 구현 계획

spec: [설계 문서](../specs/2026-07-22-app-104-workspace-integration-design.md)
실행 방식: inline (superpowers:executing-plans) — 기존 패턴 재배치 위주
브랜치: `feature/app-104-연동-워크스페이스-스코프-재작업-개인-oauth-워크스페이스` (dev 기준)

각 태스크는 [테스트 수정 → 구현 → 통과] 순. 태스크 끝마다 커밋.

## T1. 스키마 + 도메인

- `V9__workspace_tool_connections.sql`: DROP TABLE tool_connections → workspace_id·connected_by_user_id 스키마로 재생성 (UNIQUE(workspace_id, provider), FK workspaces/users, 인덱스 workspace_id)
- `ToolConnection`: userId → workspaceId + connectedByUserId. `ToolConnectionTest` 갱신
- 커밋: `feat: 연동 토큰 워크스페이스 소유로 스키마 이관`

## T2. OAuth state + 발급/완료 서비스

- `OAuthState`에 workspaceId 추가, `OAuthStateCodec`·`OAuthStateHandler`·`IssuedState` 반영 (`OAuthStateCodecTest`)
- `StartToolConnectionService`: `WorkspaceAccessHandler.requireAdmin(workspaceId, userId)` 선행, state에 workspaceId
- `CompleteToolConnectionService`: state 복원 → **ADMIN 재검증** → `PersistToolConnectionHandler.upsert(workspaceId, connectedByUserId, provider, token)` (동시 콜백 경합 재시도 유지)
- IT 갱신: `CompleteToolConnectionServiceIT` (ADMIN 재검증 실패 케이스 추가)
- 커밋: `feat: OAuth state에 워크스페이스 탑재 + ADMIN 검증`

## T3. 조회/해제 + QueryDao

- `GetToolConnectionsService`: requireMember + workspaceId 조회. `ToolConnectionQueryDao`: users 조인 connectedBy 이름·connectedAt projection (@QueryProjection)
- `DisconnectToolService`: requireAdmin + workspaceId 기준 삭제 (없으면 `IntegrationNotFoundException`)
- IT 갱신: `GetToolConnectionsServiceIT`, `DisconnectToolServiceIT`
- 커밋: `feat: 연동 조회·해제 워크스페이스 기준 재작업`

## T4. 토큰 발급 핸들러 + 채팅 크리덴셜

- `GetToolAccessTokenHandler`: (workspaceId, provider) 시그니처, `findByWorkspaceIdAndProviderForUpdate` (`GetToolAccessTokenHandlerIT`)
- `ToolCredentialsHandler.build(workspaceId: String?)`: null → 빈 credentials
- `RelayAgentChatMessageService`: chat.noteId → note→project→workspace 도출 핸들러 경유 (신규 소형 핸들러 or 기존 접근 핸들러 확장 — 구현 시 결정, Service→Handler 규칙 준수)
- 커밋: `feat: tool_credentials 워크스페이스 토큰으로 전환`

## T5. Controller 경로 재배치 + DocsTest

- `IntegrationController`: 목록/해제/authorize를 `/v1/workspaces/{workspaceId}/integrations/*`로, 콜백은 기존 고정 경로 유지. operationId 4종은 v2-draft와 일치
- 응답 DTO: `ToolConnectionsResponse` → connectedBy/connectedAt 포함 (v2-draft WorkspaceIntegrationsResponse)
- SecurityConfig permitAll 경로 확인 (콜백 경로 불변이므로 변경 없을 것)
- `IntegrationControllerDocsTest` 재작업: `src/test/kotlin/com/heymoa/support/docs/AGENTS.md` 필독 후 — Success/401/403(비ADMIN)/404(비멤버, INTEGRATION_NOT_FOUND) 문서화
- 커밋: `feat: 연동 API 워크스페이스 경로 이관 + 문서화`

## T6. 최종 검증

- `./gradlew spotlessCheck build openapi3` 전체 통과
- `build/api-spec/openapi3.yml`에서 신규 4경로가 v2-draft와 일치하는지 diff 확인
- spec/plan 문서 커밋 포함 → PR 생성

## 성공 기준 체크리스트 (이슈 그대로)

- [ ] ADMIN 연결/해제, MEMBER 열람 (403 케이스 포함 DocsTest)
- [ ] 채팅 요청 시 tool_credentials가 워크스페이스 토큰으로 동봉 (noteId 경유)
- [ ] 기존 개인 연동 데이터 드랍 마이그레이션
- [ ] `./gradlew build openapi3` 통과, 생성 스펙에 신규 경로 반영
