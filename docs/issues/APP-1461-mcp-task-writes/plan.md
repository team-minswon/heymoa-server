# 위임 허용·OAuth 범위 → 변경 주체 → 쓰기 도구, 세 커밋

- 이슈: [APP-1461](https://linear.app/minswon/issue/APP-1461) — 부모 [APP-1368](https://linear.app/minswon/issue/APP-1368)
- spec: docs `origin/main:projects/PRO-68-에이전트-검색과-할-일-데스크톱-CLI/spec/APP-1461/spec.md` @ `5c044cf`
- 코드 기준: heymoa-server `pro-68/에이전트-검색과-할-일-데스크톱-CLI` @ `50eb4b78`
- 프로젝트 브랜치: `pro-68/에이전트-검색과-할-일-데스크톱-CLI` ← `dev`
- APP 브랜치: `feature/app-1461-mcp-task-writes` ← `pro-68/에이전트-검색과-할-일-데스크톱-CLI`
- 병합: APP → `pro-68` squash(`--subject "[APP-1461] … (#N)"`), `pro-68` → `dev` rebase merge
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | 하위 호환이다. REST 는 요청에 선택 필드(`allowTaskChanges`, 기본 거짓)와 응답에 필드(`allowTaskChanges`·`changeSource`)를 더할 뿐이다. OAuth 는 `scopes_supported` 에 값이 늘고, 범위 없는 인가 요청이 두 범위를 요청한 것으로 바뀐다 — 동의 화면 조회 `scopes` 에 `mcp:write` 가 보이지만 옛 web 은 `allowTaskChanges` 를 안 보내 쓰기 없는 위임이 된다. MCP 의 `revisionBy` 는 챗봇 변경이 `MEMBER` → `AGENT_CHAT` 으로 바뀐다(spec 이 정한 의도된 변경) |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | spec 에 숫자가 없다. 「범위를 적지 않는 클라이언트가 대부분」은 짐작이고 설계가 그 숫자에 기대지 않는다(적든 안 적든 동의 화면이 정한다) |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | `AgentDelegation.create` 호출 다섯(두 서비스·fixture·시험 둘), `restore` 호출 둘. `AgentOAuthEndpoints.SCOPE` 를 쓰는 시험 여럿(메타데이터·등록·동의 범위 단언)은 두 범위로 바뀐 동작에 맞춰 고친다. `AgentOAuthAuthorizations.approve` 의 구현은 SAS 하나다. `ProjectTaskChangeSource` 는 노출 enum 이 되어 `ExposedEnumContractTest` 에 더한다. 마이그레이션은 `agent_delegations`·`project_task_revisions` 열 추가와 `oauth2_registered_client.scopes` 갱신 |
| 되돌리기 | 복구 비용은 얼마인가 | 열 추가는 되돌릴 일이 없다. 등록 클라이언트 범위 갱신은 `mcp:read` 로 되돌리는 UPDATE 를 주석에 둔다. 쓰기 도구로 바뀐 할 일은 판 이력으로 되돌린다(web APP-1369) |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | 없다. 위임 FK 여부는 spec 이 plan 에 넘겼다 — 위임 행은 사용자·워크스페이스 삭제로 지워질 수 있어 판 이력의 `delegation_id` 에 FK 를 걸지 않는다 |

## 무엇을 건드리나

| 파일 | 무엇으로 바뀌나 |
|---|---|
| core `agentdelegation/domain/AgentDelegation.kt` | `allowsTaskChanges`(만들 때만) |
| core `agentdelegation/domain/AgentOAuthScopes.kt` | (신규) `mcp:read`·`mcp:write` 상수. application 이 OAuth 구현을 모른 채 쓴다 |
| core `CreateAgentDelegationService`·`ApproveAgentOAuthConsentService`·`AgentOAuthAuthorizations` | 허용 값을 받고, OAuth 승인은 허락할 범위를 정해 넘긴다. `mcp:write` 를 요청하지 않은 인가에 허용을 보내면 입력 오류 |
| core `AgentDelegationDtos.kt` | 결과·목록 투영·`ActiveAgentDelegation` 에 허용 값 |
| persistence `AgentDelegationEntity` · Dao 투영 | 열 매핑(`updatable=false`) |
| api 위임·동의 요청 DTO·응답 DTO · `SasAgentOAuthAuthorizations` · `AgentOAuthSecurityConfig` · `AgentOAuthClientRules` · `AgentOAuthEndpoints` | 두 범위 |
| core `project/domain/ProjectTaskChangeSource` · `ProjectTaskRevision` | `EXTERNAL_AGENT`, 위임 ID |
| core·persistence 판 이력 · `memberRevisedTaskIds` 계열 | 지금 판의 변경 주체를 읽는다 |
| api `ProjectTaskRevisionResponse` | `changeSource` |
| core `agentdelegation/application` | (신규) `CreateAgentTasksService`·`UpdateAgentTasksService`, 항목 반영 Handler |
| api `McpToolFactory`·`ProjectKnowledgeTools`(또는 새 `TaskTools`)·`McpServerConfig` | `writeTool`, 도구 둘, 지침 |
| 마이그레이션 둘 | 위임 열·등록 클라이언트 범위 / 판 이력 위임 열 |

## 순서

### 1. 위임의 할 일 변경 허용과 OAuth `mcp:write`
- 검증: `AgentDelegationRepositoryIT`·위임·동의 DocsTest·`AgentOAuthAuthorizationServerIT`·`AgentOAuthTokenFlowIT`(허용하면 토큰 범위에 `mcp:write`)·`AgentOAuthClientRulesTest`
### 2. 변경 주체 `EXTERNAL_AGENT`
- 검증: 판 이력 IT·`ExposedEnumContractTest`·`ProjectKnowledgeToolsApiTest`(챗봇 변경이 `AGENT_CHAT`)
### 3. 쓰기 도구와 서버 지침
- 검증: 새 `TaskToolsIT` — 허용 안 한 위임 거절, 만들기·완료로 바꾸기, 판 충돌 항목만 거절, 다른 워크스페이스 `NOT_FOUND`, `revisionBy=EXTERNAL_AGENT`

## 마지막 관문

`./gradlew spotlessCheck build` 를 통째로, 그 뒤 `./gradlew clean openapi3` 로 계약 변경이 spec 의 목록과 같은지 본다.

## 안 하는 것

- web 허용 선택·표시(APP-1369), CLI(APP-1370), 결정·검토 항목 쓰기, 할 일 삭제
- docs 계약 미러 — `pro-68` → `dev` 직전
