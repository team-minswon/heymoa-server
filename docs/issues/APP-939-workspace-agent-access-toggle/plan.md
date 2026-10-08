# APP-939 워크스페이스 외부 에이전트 허용 켜기·끄기 — 구현 순서

- 이슈: [APP-939](https://linear.app/minswon/issue/APP-939)
- spec: docs `origin/main:projects/PRO-54-외부-에이전트-연결/spec/APP-939/spec.md` @ `7ef03b2`
- 프로젝트 브랜치: `pro-54/외부-에이전트-연결` ← `dev` (`972c310d` 에서 다시 만듦 — 아래 「다시 구현」)
- APP 브랜치: `feat/app-939/workspace-agent-access-toggle` ← `pro-54/외부-에이전트-연결`
- 병합: APP → PRO 는 squash, PRO → `dev` 는 rebase(APP-940 과 함께 한 번)
- 검증: `./gradlew spotlessCheck build`

## 다시 구현 (2026-10-08)

첫 구현(#359, PRO 브랜치 `1c85a69c`)은 PRO 브랜치가 원격에서 지워져 `dev` 에 닿지 못했다. 그 사이 `dev` 가 Gradle 모듈과 영속 분리로 바뀌어(PRO-57, APP-997·999) 그대로 옮길 수 없었고, 같은 설계를 새 구조에 다시 얹었다. 아래 「무엇을 건드리나」의 경로는 첫 구현 기준이고, 바뀐 자리는 이렇다.

- 모듈: 서비스·예외·도메인 모델은 `core`, 엔티티·저장소·마이그레이션은 `persistence`, 컨트롤러·DTO·문서 시험은 `api`, 통합 시험은 루트 `src/test`
- 허용 여부: 도메인 모델 `Workspace`(`agentAccessAllowed`·`changeAgentAccess`·`restore`)와 `WorkspaceEntity`(열·`reflect`·`toDomain`), 요약 조회는 `WorkspaceSummaryRow` 가 싣는다
- 명시 저장: 모델이 영속성 컨텍스트에 붙지 않아, 켜기·끄기는 잠가 읽은 워크스페이스를 바꾼 뒤 `save` 하고 회수한 위임도 하나씩 `save` 한다. `WorkspaceEntity.reflect` 가 허용 여부도 옮기므로 이름 수정이 잠그고 읽어야 하는 이유는 그대로다
- 회수 사유 열 길이는 `AgentDelegationEntity` 에서 32 로 넓힌다
- 시험은 JPA 저장소 대신 `AgentDelegationStore`·`WorkspaceStore` 로 읽는다

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | 어긋나지 않는다. `GET /v1/workspaces`·`/{id}` 응답에 칸을 더하고, 경로·오류 코드·회수 사유 값을 더하기만 한다. 회수 사유 enum 은 `ExposedEnumContractTest` 가 `USER`·`MEMBERSHIP_ENDED`·`REFRESH_TOKEN_REUSED` 로 못박고 있어 값을 더하면 그 시험을 같이 고친다. 동의 허락의 기존 오류(404 `AGENT_OAUTH_REQUEST_NOT_FOUND`·`WORKSPACE_NOT_FOUND`)는 그대로고, 403 이 하나 는다(`contracts/server-agent.md` 「동의」 절). MCP 도구 계약은 건드리지 않는다 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | 숫자는 열 길이 하나다. `V20261001_1526__agent_delegations.sql` 의 `revoke_reason VARCHAR(20)` 과 `AgentDelegation.revokeReason` 의 `@Column(length = 20)` 을 열어 봤고, `AGENT_ACCESS_DISABLED` 는 21자다 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | `WorkspaceMemberChangeHandler.lock` 호출 6곳은 반환값을 쓰지 않아 반환 타입을 `Workspace` 로 바꿔도 그대로다. `WorkspaceSummaryProjection` 은 `WorkspaceQueryDaoImpl.workspaceSummaryProjection()` 한 곳에서 만들고, 직접 만드는 시험은 `WorkspaceControllerDocsTest` 뿐이다. 새 서비스는 `AbstractWebTest` 의 `@MockkBean(types = [...])` 에 더한다. 회수 경로는 본인 회수·이탈 회수·재사용 회수 셋이고, 모두 위임 행을 잠그고 쓴다. **처음에 빠뜨린 것**: 워크스페이스 행을 쓰는 이름·설명 수정(`UpdateWorkspaceService`)이 잠그지 않고 읽어, 끄기와 겹치면 허용 여부를 켜짐으로 덮는다(codex 리뷰 1회차). 같은 잠금을 잡게 고친다 |
| 되돌리기 | 복구 비용은 얼마인가 | 마이그레이션은 칸 추가와 열 넓히기뿐이라 직전 이미지로 되돌려도 옛 코드가 그대로 돈다. 데이터가 남는 지점은 「끄기」로 회수된 위임이고 되살리지 않는다(spec 「어떻게 실패하나」). 운영에서 끌 화면은 APP-941 전에는 없다 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | 열린 질문은 없다. 회수 사유 이름은 결정 확인 뒤 열 길이를 발견해 「이름 유지·열 넓히기」로 사용자가 정했다(spec PR docs#189) |

## 무엇을 건드리나

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `src/main/resources/db/migration/V{yyyyMMdd}_{HHmm}__workspace_agent_access.sql` | (신규) | `workspaces.agent_access_allowed BOOLEAN NOT NULL DEFAULT TRUE`, `agent_delegations.revoke_reason` 을 `VARCHAR(32)` 로. 되돌릴 계획을 SQL 주석에 적는다 |
| `workspace/domain/Workspace.kt` | 이름·설명 | `agentAccessAllowed`(기본 `true`, `protected set`)와 바꾸는 도메인 메서드 |
| `agentdelegation/domain/AgentDelegation.kt` | 회수 사유 셋, 열 길이 20 | `AGENT_ACCESS_DISABLED` 추가, `@Column(length = 32)` |
| `workspace/application/WorkspaceMemberChangeHandler.kt` | `lock()` 이 잠근 행을 버린다 | 잠근 `Workspace` 를 돌려준다 — 생성 두 경로가 다시 읽지 않고 허용 여부를 본다 |
| `workspace/application/UpdateWorkspaceService.kt` | 잠그지 않고 읽고 모든 열을 쓴다 | 같은 잠금으로 읽는다 — 끄기를 덮어 다시 켜지 않게 |
| `workspace/application/dto/WorkspaceSummaryProjection.kt` · `workspace/infra/persistence/WorkspaceQueryDaoImpl.kt` · `workspace/presentation/api/dto/WorkspaceResponse.kt` | 이름·설명·역할 | `agentAccessAllowed` 를 실어 나른다 |
| `agentdelegation/application/exception/AgentAccessDisabledException.kt` | (신규) | 꺼진 워크스페이스로 만들려 할 때 |
| `common/presentation/api/response/AppErrorType.kt` · `common/presentation/api/GlobalExceptionHandler.kt` | — | `AGENT_ACCESS_DISABLED(FORBIDDEN, "이 워크스페이스는 외부 에이전트 연결이 꺼져 있습니다.")` 와 매핑 한 줄 |
| `agentdelegation/application/CreateAgentDelegationService.kt` · `ApproveAgentOAuthConsentService.kt` | 잠금 → 멤버 확인 → 저장 | 멤버 확인 뒤 허용 여부를 보고 꺼졌으면 던진다 |
| `agentdelegation/application/AgentDelegationRepository.kt` · `infra/persistence/AgentDelegationRepositoryImpl.kt` · `AgentDelegationJpaRepository.kt` | 사람·워크스페이스로 회수 안 된 것을 잠가 읽는다 | 워크스페이스 전체로 회수 안 된 것을 잠가 읽는 조회 하나. 인덱스 `(workspace_id, user_id)` 의 앞 칸으로 찾는다 |
| `agentdelegation/application/ChangeWorkspaceAgentAccessService.kt` | (신규) | 잠금 → ADMIN 확인 → 허용 여부 저장 → 끄면 회수 → INFO 한 줄 |
| `agentdelegation/presentation/api/WorkspaceAgentAccessController.kt`(신규) · `dto/ChangeWorkspaceAgentAccessRequest.kt`(신규) | — | `PUT /v1/workspaces/{workspaceId}/agent-access` → 204. `AgentDelegationController` 는 「위임은 맡긴 사람의 것이라 워크스페이스 경로 아래에 두지 않는다」고 정해 둔 자리라, 워크스페이스 설정인 이 경로는 따로 둔다 |
| 시험 | 아래 순서에 단계별로 | `ChangeWorkspaceAgentAccessServiceIT`(신규) · `CreateAgentDelegationServiceIT` · `ApproveAgentOAuthConsentServiceIT` · `AgentTokenAuthenticationFilterIT` · `WorkspaceControllerDocsTest` · `AgentDelegationControllerDocsTest` · `AgentOAuthConsentControllerDocsTest` · `WorkspaceAgentAccessControllerDocsTest`(신규) · `ExposedEnumContractTest` · `AbstractWebTest` |

**배치를 여기서 정한다.** 켜기·끄기 서비스와 경로는 `agentdelegation` 에 둔다.

- 의존은 지금처럼 `agentdelegation → workspace` 한 방향이다. 위임 만들기도 이미 `WorkspaceMemberChangeHandler`·`WorkspaceAccessHandler`·`WorkspaceRepository` 를 쓴다.
- `workspace` 쪽에 두면 회수를 위해 이탈 회수처럼 이벤트와 리스너를 하나씩 더 만들어야 한다.
- 허용 여부의 값 자체는 워크스페이스 행에 있으므로 `Workspace` 의 도메인 메서드로 바꾼다.

## 순서

### 1. 허용 여부 칸과 새 회수 사유

- 바꾸는 것: 마이그레이션(파일 이름은 `date +V%Y%m%d_%H%M__` 로 만든 시각), `Workspace.agentAccessAllowed` 와 도메인 메서드, `AgentDelegationRevokeReason.AGENT_ACCESS_DISABLED`, 열 길이 32, `ExposedEnumContractTest`
- 검증: `./gradlew test --tests '*ExposedEnumContractTest' --tests '*RevokeAgentDelegationsOnMembershipEndedIT'` — 뒤의 IT 가 빈 DB 에 Flyway 를 끝까지 적용하고 위임을 회수한다
- 되돌리기: 이 커밋만 revert 하면 된다. 마이그레이션이 이미 적용된 로컬 DB 는 새 컨테이너로 바꾼다

### 2. 워크스페이스 응답의 허용 여부

- 바꾸는 것: `WorkspaceSummaryProjection`·`WorkspaceQueryDaoImpl`·`WorkspaceResponse` 에 `agentAccessAllowed`, `WorkspaceControllerDocsTest` 의 응답 필드 설명
- 검증: `./gradlew test --tests '*WorkspaceControllerDocsTest' --tests '*WorkspaceControllerApiTest'`
- 되돌리기: 이 커밋만 revert 하면 된다

### 3. 꺼진 워크스페이스에서 위임을 만들지 않음

- 바꾸는 것: `AgentAccessDisabledException`, `AppErrorType`·`GlobalExceptionHandler` 매핑, `lock()` 반환값, 생성 두 서비스의 확인
- 시험
  - `CreateAgentDelegationServiceIT`: 꺼진 워크스페이스로 만들면 거절되고 위임·자격이 남지 않는다
  - `ApproveAgentOAuthConsentServiceIT`
    - 꺼진 워크스페이스로 허락하면 거절되고 위임·인가 코드가 남지 않는다
    - 같은 요청을 켜진 다른 워크스페이스로 허락하면 된다. 이것으로 요청이 남아 있음을 본다
  - 멤버가 아닌 사람이 꺼진 워크스페이스로 만들면 지금처럼 `WorkspaceNotFoundException` 이다
  - DocsTest 두 곳에 403 `AGENT_ACCESS_DISABLED` 를 문서화한다
- 꺼진 상태를 만드는 법: 아직 서비스가 없으므로, 시험에서 `Workspace` 의 도메인 메서드로 바꿔 저장한다
- 검증: `./gradlew test --tests '*CreateAgentDelegationServiceIT' --tests '*ApproveAgentOAuthConsentServiceIT' --tests '*BaseExceptionMappingTest' --tests '*AgentDelegationControllerDocsTest' --tests '*AgentOAuthConsentControllerDocsTest'`
- 되돌리기: 이 커밋만 revert 하면 된다. 아직 아무도 끌 수 없으므로 운영 동작은 그대로다

### 4. 켜기·끄기 API 와 끄면 회수

- 바꾸는 것: 워크스페이스 단위 잠금 조회, `ChangeWorkspaceAgentAccessService`, 요청 DTO, 컨트롤러 메서드, `AbstractWebTest` 목
- 시험 — `ChangeWorkspaceAgentAccessServiceIT`
  - 끄면 개인 토큰 위임과 OAuth 위임(`fixtures.oauthDelegation`)이 모두 `AGENT_ACCESS_DISABLED` 로 회수되고, 다른 워크스페이스의 위임은 남는다
  - 다시 켜도 회수된 채이고, 켠 뒤 새로 만들 수 있다
  - 이미 회수된 위임은 처음 사유를 둔다
  - MEMBER 는 `WorkspaceAccessDeniedException`, 멤버가 아니면 `WorkspaceNotFoundException` 이다
  - 경합(`support/concurrent/commitBehind`)
    - 끄기가 잠근 동안 개인 토큰 만들기·OAuth 허락을 들이밀면 둘 다 거절되고, 회수 안 된 위임이 0 이다
    - 만들기가 잠근 동안 끄기를 들이밀면 끄기가 그 위임까지 회수한다
- 시험 — 그 밖
  - `AgentTokenAuthenticationFilterIT`: 끄면 그 워크스페이스의 개인 토큰 `/mcp` 가 401 이다
  - `WorkspaceAgentAccessControllerDocsTest`: 204·400(본문 없음)·403·404 를 문서화한다
- 검증: `./gradlew test --tests '*ChangeWorkspaceAgentAccessServiceIT' --tests '*AgentTokenAuthenticationFilterIT' --tests '*WorkspaceAgentAccessControllerDocsTest'`
- 되돌리기: 이 커밋만 revert 하면 된다. 배포 전이면 데이터가 남지 않는다

### 5. 계약 생성과 미러

- 바꾸는 것: 코드는 없다. `./gradlew clean openapi3` 결과의 경로·스키마 수를 docs `contracts/specs/openapi3-server.yml` 과 대조한다
- docs PR 두 개
  - `contracts/specs/openapi3-server.yml` 미러
  - `contracts/server-agent.md` 「동의」 절: 403 `AGENT_ACCESS_DISABLED`, 회수 사유 `AGENT_ACCESS_DISABLED`
  - 둘 다 server APP PR 병합 전에 올리고, 브랜치는 `docs/pro-54/…` 로 해서 Linear 자동 닫힘을 피한다
- web 사본(`openapi3.yml`)과 `pnpm orval` 은 APP-941 이 한다
- 검증: `./gradlew clean openapi3` — 경로가 하나 늘었는지 센다. 지운 경로가 없으므로 그 밖의 수는 같아야 한다

## 마지막 관문

4단계까지 커밋한 뒤 APP PR 을 열기 전에 `./gradlew spotlessCheck build` 를 한 번 통째로 돌린다.

- 이어서 `codex exec review --base pro-54/외부-에이전트-연결` 로 리뷰하고 P1·P2 를 고친다.
- PRO → `dev` PR 은 APP-940 까지 PRO 에 들어간 뒤 최신 `dev` 로 rebase 하고 다시 돌린다.
- CI 는 `CI_TESTS=true` 일 때만 시험을 돌므로, 로컬 관문이 유일한 시험이다.

배포 뒤 볼 것(spec 「어떻게 실패하나」)
- Flyway 적용 로그
- 기존 워크스페이스 `agentAccessAllowed=true`
- 개인 토큰·OAuth `/mcp` 200
- 기동 오류 0

## 안 하는 것

- 관리자 목록·관리자 회수 — APP-940. 둘 다 회수 사유 enum 과 위임 저장소를 고치므로, 나중에 PRO 에 들어가는 쪽이 rebase 로 맞춘다
- web 계약 사본·화면 — APP-941
- `/mcp` 요청마다 허용 여부 확인 — spec 「무엇을 포기했나」
