# APP-940 관리자용 외부 에이전트 연결 목록과 관리자 회수 — 구현 순서

- 이슈: [APP-940](https://linear.app/minswon/issue/APP-940)
- spec: docs `origin/main:projects/PRO-54-외부-에이전트-연결/spec/APP-940/spec.md` @ `fa257c4`
- 프로젝트 브랜치: `pro-54/외부-에이전트-연결` ← `dev` (`02171371`, APP-939 포함. `dev` 는 3개 앞서 있지만 위임·워크스페이스를 건드리지 않는다)
- APP 브랜치: `feat/app-940/admin-agent-connections` ← `pro-54/외부-에이전트-연결`
- 병합: APP → PRO 는 squash, PRO → `dev` 는 rebase(APP-939 와 함께 한 번)
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | 어긋나지 않는다. 경로 둘과 응답 스키마 하나를 더하고, 회수 사유 enum 에 `ADMIN` 을 더한다. 회수 사유는 본인 목록 응답(`AgentDelegationResponse.revokeReason`)과 `ExposedEnumContractTest` 에 노출된 계약이라 그 시험과 문서 설명을 같이 고친다. 권한 오류 코드(`WORKSPACE_ACCESS_DENIED`·`WORKSPACE_NOT_FOUND`·`AGENT_DELEGATION_NOT_FOUND`)는 이미 있다 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | 숫자는 열 길이뿐이다. `AgentDelegationEntity.revokeReason` 은 APP-939 로 `length = 32` 이고 `ADMIN` 은 5자다 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | 목록은 새 포트 메서드라 기존 호출자가 없다. 위임한 사람 이름은 `persistence` 의 조회 구현이 `UserEntity` 를 조인해 읽는다 — 영속 모듈 안의 조인이라 `BoundaryRuleTest` 가 세지 않는다(rule `architecture`). 회수는 기존 `findByIdForUpdate` 를 쓴다. 새 서비스 둘은 `AbstractWebTest` 의 목 목록에 더한다. 마이그레이션 없음 |
| 되돌리기 | 복구 비용은 얼마인가 | 데이터 변경은 관리자 회수뿐이고 되살리지 않는다(spec 「어떻게 실패하나」). 운영에서 회수할 화면은 APP-941 전에는 없다. `ADMIN` 사유가 생긴 뒤 이전 이미지로 롤백하는 경계는 APP-939 와 같고 PR Impact 에 절차를 적는다 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | 열린 질문은 없다. 결정 다섯은 2026-10-08 사용자가 추천대로 확인했다(spec PR docs#195) |

## 무엇을 건드리나

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `core/.../agentdelegation/domain/AgentDelegation.kt` | 회수 사유 넷 | `ADMIN` 추가 |
| `core/.../agentdelegation/application/AgentDelegationQueryDao.kt` | 본인 목록·사용 내역 | 워크스페이스의 살아 있는 위임 목록 `findActiveByWorkspaceId(workspaceId, now)` |
| `core/.../agentdelegation/application/dto/AgentDelegationDtos.kt` | 본인 목록 투영·결과 | 관리자 목록 투영 `WorkspaceAgentDelegationProjection`(`delegationId`·`name`·`credentialKind`·`userId`·`userName`·`createdAt`·`lastUsedAt`) |
| `core/.../agentdelegation/application/GetWorkspaceAgentDelegationsService.kt` | (신규) | 잠금 없이 `requireAdmin` → 조회 |
| `core/.../agentdelegation/application/RevokeWorkspaceAgentDelegationService.kt` | (신규) | `requireAdmin` → 위임 행 잠금 → 같은 워크스페이스인지 → 살아 있으면 `ADMIN` 으로 회수·`save` → INFO 한 줄 |
| `persistence/.../agentdelegation/infra/persistence/WorkspaceAgentDelegationRow.kt` | (신규) | `@QueryProjection` 행과 `toProjection()` |
| `persistence/.../agentdelegation/infra/persistence/AgentDelegationQueryDaoImpl.kt` | 위임·워크스페이스·자격 조인 | 위임·자격·사용자 조인, `revokedAt is null and expiresAt > now`, 연결 시각 최근 순 |
| `api/.../agentdelegation/presentation/api/WorkspaceAgentAccessController.kt` | `PUT …/agent-access` | `GET …/agent-delegations`·`DELETE …/agent-delegations/{delegationId}` 추가, KDoc 을 「워크스페이스 ADMIN 의 외부 에이전트 관리」로 넓힘 |
| `api/.../agentdelegation/presentation/api/dto/WorkspaceAgentDelegationResponses.kt` | (신규) | 응답 DTO 와 목록 감싸개 |
| 시험 | 아래 순서에 단계별로 | 루트 `GetWorkspaceAgentDelegationsServiceIT`·`RevokeWorkspaceAgentDelegationServiceIT`(신규)·`AgentTokenAuthenticationFilterIT`, `api` 의 `WorkspaceAgentAccessControllerDocsTest`·`AgentDelegationControllerDocsTest`·`ExposedEnumContractTest`·`AbstractWebTest` |

**배치를 여기서 정한다.**
- 서비스는 둘로 나눈다(조회·회수). 유스케이스 하나에 서비스 하나라는 rule `architecture` 를 따른다.
- 목록 응답 DTO 는 본인 목록 DTO 를 재사용하지 않고 새로 둔다. 실을 칸이 달라(토큰 앞자리·만료·상태가 없고 사람이 있다) 재사용하면 빈 칸이 계약에 남는다.
- 조회 시각은 서비스가 `Clock` 으로 읽어 포트에 넘긴다. 본인 목록이 조회 시각으로 상태를 계산하는 것과 같은 시계다.

## 순서

### 1. 회수 사유 `ADMIN`

- 바꾸는 것: enum 값, `ExposedEnumContractTest`, `AgentDelegationControllerDocsTest` 의 `revokeReason` 설명
- 검증: `./gradlew :api:test --tests '*ExposedEnumContractTest' --tests '*AgentDelegationControllerDocsTest'`
- 되돌리기: 이 커밋만 revert

### 2. 관리자 목록

- 바꾸는 것: 투영·포트 메서드·행·조회 구현·조회 서비스·`GET` 경로·응답 DTO·`AbstractWebTest` 목
- 시험
  - `GetWorkspaceAgentDelegationsServiceIT`
    - ADMIN 의 목록에 그 워크스페이스의 살아 있는 개인 토큰·OAuth 위임이 위임한 사람 이름과 함께 연결 시각 최근 순으로 나온다
    - 회수된 위임, 만료 시각이 지난 위임(시험에서 `expires_at` 을 과거로 바꿈), 다른 워크스페이스의 위임은 나오지 않는다
    - MEMBER 는 `WorkspaceAccessDeniedException`, 멤버가 아니면 `WorkspaceNotFoundException`
  - `WorkspaceAgentAccessControllerDocsTest`: 200 과 응답 필드(토큰 앞자리·만료·사용 내역 칸이 없음을 문서가 지킨다), 403, 404
- 검증: `./gradlew :api:test --tests '*WorkspaceAgentAccessControllerDocsTest' :test --tests '*GetWorkspaceAgentDelegationsServiceIT'`
- 되돌리기: 이 커밋만 revert. 읽기만 하는 경로다

### 3. 관리자 회수

- 바꾸는 것: 회수 서비스·`DELETE` 경로
- 시험
  - `RevokeWorkspaceAgentDelegationServiceIT`
    - ADMIN 이 회수하면 사유 `ADMIN` 이 남고, 위임한 사람의 본인 목록(`GetAgentDelegationsService`)에 그 사유가 보인다
    - 다른 워크스페이스의 위임 id 로 회수하면 `AgentDelegationNotFoundException` 이고 위임이 그대로다
    - 이미 본인이 회수한 위임은 처음 사유(`USER`)가 그대로다
    - 만료된 위임은 회수되지 않는다(`revokedAt` null 그대로)
    - MEMBER 는 `WorkspaceAccessDeniedException`
  - `AgentTokenAuthenticationFilterIT`: 「관리자가 끊음」을 같은 401 묶음에 일곱 번째로 더한다
  - `WorkspaceAgentAccessControllerDocsTest`: 204, 403, 404(`AGENT_DELEGATION_NOT_FOUND`)
- 검증: `./gradlew :api:test --tests '*WorkspaceAgentAccessControllerDocsTest' :test --tests '*RevokeWorkspaceAgentDelegationServiceIT' --tests '*AgentTokenAuthenticationFilterIT'`
- 되돌리기: 이 커밋만 revert. 배포 전이면 데이터가 남지 않는다

### 4. 계약 생성과 미러

- 바꾸는 것: 코드 없음. `./gradlew clean openapi3` 결과에서 이 이슈가 바꾼 경로·스키마 블록만 docs `contracts/specs/openapi3-server.yml` 에 옮긴다(미러에 APP-927 경로가 먼저 있어 통째로 덮지 않는다). `contracts/server-agent.md` 의 회수 문단에 관리자 회수를 더한다
- docs PR 하나(`docs/pro-54/…` 브랜치)를 server APP PR 병합 전에 올린다
- 검증: 옮긴 미러를 다시 파싱해 「원래 미러 + 이 변경분」과 같은지 본다

## 마지막 관문

3단계까지 커밋한 뒤 `./gradlew --continue spotlessCheck build` 를 한 번 통째로 돌린다.
- docker(JDK 25)로 돌릴 때는 컨테이너에 `git` 을 깔고 메인 `.git` 을 같은 경로로 붙인다(`RepoLayoutTest`).
- 리눅스 나노초 시각 때문에 실패하는 시험 3건(`AgentDelegationRepositoryIT` 2, `NotificationRepositoryImplIT` 1)은 `dev` 에서도 실패하는 것이라 따로 센다.
- 로컬 codex 리뷰(`codex exec review --base pro-54/외부-에이전트-연결`)가 인증 오류면 GitHub codex 봇 리뷰로 대신한다.
- 그 뒤 APP PR 을 PRO 로 연다. PRO → `dev` PR 은 APP-940 이 들어간 뒤 최신 `dev` 로 rebase 하고 다시 돌린다.

## 안 하는 것

- 화면·확인창·문구·web 계약 사본 — APP-941
- 지난 연결 목록, 회수한 관리자 칸, 돌아갈 호스트 — spec 「무엇을 포기했나」
