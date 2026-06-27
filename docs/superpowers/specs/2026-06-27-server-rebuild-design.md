# Realillust Server Initial Implementation Design

## 목적

현재 `main`의 구현 결과는 보존하되, 그 위에 `server initial baseline` 커밋을 새로 만들고 기능별 issue, branch, PR로 다시 쌓는다. 최종 `main`은 현재 `main`과 동일한 동작을 제공해야 한다.

이 작업은 Git history rewrite가 아니다. 기존 커밋은 그대로 두고, 새 커밋과 PR 기록을 현재 `main` 뒤에 추가한다.

## 결정 사항

- 방식은 실제 baseline reset 방식으로 진행한다.
- `main` 끝에 baseline commit을 만든 뒤 `dev`를 분기한다.
- 모든 기능 복구 작업은 `dev`에서 feature branch를 만들고 PR로 `dev`에 squash merge한다.
- 최종 검증이 끝난 `dev`는 release PR 또는 merge commit으로 `main`에 반영한다.
- 중간 feature PR이 항상 완전한 서비스 동작을 보장할 필요는 없다.
- 최종 `main`은 시작 시점의 `main`과 동일한 API, DB migration, 설정, 테스트 결과를 제공해야 한다.

## 기준 커밋

Rebuild 시작 기준은 현재 서버 `main`이다.

```text
7bb2ca0 chore: remove DS Store
```

이 커밋은 현재 완성 결과의 source of truth로 사용한다. baseline reset 후 기능을 복구할 때는 이 커밋의 파일과 동작을 기준으로 parity를 확인한다.

## Git Flow

```mermaid
gitGraph
    commit id: "current main: 7bb2ca0"
    commit id: "chore: server initial baseline"
    branch dev
    checkout dev
    branch chore-env
    checkout chore-env
    commit id: "chore: restore build and test foundation"
    checkout dev
    merge chore-env id: "squash PR"
    branch feat-auth
    checkout feat-auth
    commit id: "feat: restore auth and users"
    checkout dev
    merge feat-auth id: "squash PR"
    branch feat-org
    checkout feat-org
    commit id: "feat: restore organizations and onboarding"
    checkout dev
    merge feat-org id: "squash PR"
    branch feat-api-keys
    checkout feat-api-keys
    commit id: "feat: restore api key management"
    checkout dev
    merge feat-api-keys id: "squash PR"
    checkout main
    merge dev id: "release: merge dev into main"
```

Branch naming follows the shared Git Flow document:

```text
type/issue/slug
```

Examples:

```text
chore/1/server-initial-baseline
chore/2/restore-server-foundation
feat/3/restore-common-support
feat/4/restore-auth-users
feat/5/restore-organization-signup
feat/6/restore-profile-onboarding
feat/7/restore-organization-dashboard
feat/8/restore-inspection-client
feat/9/restore-api-keys
chore/10/restore-server-ops-parity
release/11/server-release
```

## Baseline Reset Scope

The baseline commit should preserve the minimal Spring project shell and remove feature implementation code.

Keep:

- Gradle wrapper and project metadata.
- `settings.gradle.kts`.
- A minimal `build.gradle.kts` that can compile and run tests.
- `Application.kt`.
- Minimal `application.yml`, `application-local.yml`, and `application-prod.yml` needed for startup.
- Basic `.github` templates and CI files.
- Existing design and plan docs.
- Deploy docs only if they remain meaningful without feature modules.

Remove or reset for later feature PRs:

- Domain packages: `auth`, `user`, `organization`, `onboarding`, `inspection`, `apikey`.
- Feature controllers and DTOs.
- Feature services, repositories, JPA entities, QueryDSL code, and exceptions.
- Feature DB migrations beyond the minimal startup baseline.
- Feature tests that reference removed modules.
- Deployment/observability config that depends on removed runtime behavior, unless restored in the foundation PR.

The baseline commit may be intentionally incomplete from a product perspective. It should still be mechanically valid: clean formatting, compiling code, and passing the reduced test suite.

## Rebuild Issue and PR Sequence

### 1. Server Initial Baseline

Purpose:

- Create the explicit initial implementation starting point.
- Reduce the server to a minimal Spring application.
- Keep docs and templates so later PRs can use the same workflow.

Expected branch:

```text
chore/1/server-initial-baseline
```

Expected PR title:

```text
chore: reset server to initial baseline (#1)
```

Verification:

```bash
./gradlew spotlessCheck
./gradlew build
```

### 2. Build, Test, Persistence, and CI Foundation

Purpose:

- Restore dependencies needed by the final application.
- Restore Flyway, JPA, QueryDSL, security, validation, actuator, testcontainers, RestAssured, Kotest, MockK, and Spring test support.
- Align GitHub Actions with the chosen `dev` branch instead of `develop`.
- Restore test support classes and Postgres integration test infrastructure.

Expected branch:

```text
chore/2/restore-server-foundation
```

Acceptance criteria:

- CI runs on PRs and pushes to `main` and `dev`.
- `./gradlew spotlessCheck` passes.
- `./gradlew build` passes with foundation-only tests.
- The final dependency set is either identical to current `main` or intentionally documented if cleaned up.

### 3. Common Web, Error, Security, and Persistence Support

Purpose:

- Restore shared response/error model.
- Restore auditing base entity and JPA auditing configuration.
- Restore cookie bearer token resolver, OAuth authorization request repository, and shared security helpers.
- Restore common presentation behavior needed by auth and feature APIs.

Expected branch:

```text
feat/3/restore-common-support
```

Acceptance criteria:

- Common support tests pass.
- Later auth, organization, onboarding, and API key modules can depend on common support without cyclic dependencies.

### 4. Auth and User Foundation

Purpose:

- Restore user and auth domain models.
- Restore OAuth login, refresh, logout, cookies, JWT, sessions, and account persistence.
- Restore `GET /v1/users/me`.

Expected branch:

```text
feat/4/restore-auth-users
```

Current API scope:

```text
POST /v1/auth/refresh
POST /v1/auth/logout
GET  /v1/users/me
```

Acceptance criteria:

- Auth unit, persistence, and E2E tests pass.
- Cookie behavior matches current `main`.
- Unauthorized and refresh failure behavior matches current `main`.

### 5. Organization Signup Foundation

Purpose:

- Restore organization, organization member, and organization entitlement persistence.
- Restore default personal organization creation during OAuth signup.
- Preserve rollback behavior when organization creation fails.

Expected branch:

```text
feat/5/restore-organization-signup
```

Acceptance criteria:

- Organization persistence tests pass.
- Auth signup integration tests pass.
- New OAuth signup creates the expected default organization graph.

### 6. Profile Onboarding

Purpose:

- Restore onboarding profile persistence and API.
- Restore onboarding-required access control behavior.

Expected branch:

```text
feat/6/restore-profile-onboarding
```

Current API scope:

```text
POST /v1/onboarding/profile
```

Acceptance criteria:

- Onboarding service, persistence, interceptor, and E2E tests pass.
- Onboarding completion state matches current `main`.

### 7. Organization Dashboard APIs

Purpose:

- Restore organization public IDs.
- Restore organization list, detail, member list, and update APIs.
- Preserve authorization rules for organization access.

Expected branch:

```text
feat/7/restore-organization-dashboard
```

Current API scope:

```text
GET   /v1/organizations
GET   /v1/organizations/{publicId}
GET   /v1/organizations/{publicId}/members
PATCH /v1/organizations/{publicId}
```

Acceptance criteria:

- Organization dashboard service and E2E tests pass.
- Public ID format and lookup behavior match current `main`.
- Unauthorized organization access behavior matches current `main`.

### 8. Inspection Worker Client

Purpose:

- Restore the inspection application port and worker client adapter.
- Restore client configuration and error mapping.
- Restore placeholder inspection API surface if it exists in current `main`.

Expected branch:

```text
feat/8/restore-inspection-client
```

Current API scope:

```text
/v1/inspections
```

Acceptance criteria:

- Worker client tests pass.
- Configuration keys match current `main`.
- The restored behavior is no broader than the current implementation.

### 9. API Key Management

Purpose:

- Restore API key persistence, secret generation, hashing, list query, service layer, console endpoints, and public API authenticator.
- Preserve lifecycle behavior: create, list, rename, revoke, authenticate.

Expected branch:

```text
feat/9/restore-api-keys
```

Current API scope:

```text
GET   /v1/organizations/{organizationPublicId}/api-keys
POST  /v1/organizations/{organizationPublicId}/api-keys
PATCH /v1/organizations/{organizationPublicId}/api-keys/{keyId}
POST  /v1/organizations/{organizationPublicId}/api-keys/{keyId}/revoke
```

Lifecycle:

```mermaid
stateDiagram-v2
    [*] --> Active: create
    Active --> Active: rename
    Active --> Revoked: revoke
    Revoked --> [*]
```

Acceptance criteria:

- API key domain, repository, query DAO, service, authenticator, and E2E tests pass.
- Secret is only returned on create.
- Revoked keys cannot authenticate.
- Logs are restored where current `main` emits lifecycle events.

### 10. Deployment, Logging, Observability, and Final Parity

Purpose:

- Restore Docker, compose, logging profile, actuator, metrics, and observability configuration.
- Restore environment documentation.
- Run final parity verification against the initial implementation start point.

Expected branch:

```text
chore/10/restore-server-ops-parity
```

Acceptance criteria:

- `./gradlew spotlessCheck` passes.
- `./gradlew build` passes.
- Resource files and deploy files match current `main` behavior.
- Any intentional cleanup from current `main` is listed in the PR body.

## Dependency Order

```mermaid
flowchart TD
    Baseline["1. server initial baseline"]
    Foundation["2. build/test/persistence/CI foundation"]
    Common["3. common support"]
    AuthUser["4. auth + users"]
    OrgSignup["5. organization signup"]
    Onboarding["6. profile onboarding"]
    OrgDashboard["7. organization dashboard APIs"]
    Inspection["8. inspection worker client"]
    ApiKeys["9. API key management"]
    Ops["10. deployment/logging/observability parity"]
    Release["release: dev -> main"]

    Baseline --> Foundation
    Foundation --> Common
    Common --> AuthUser
    AuthUser --> OrgSignup
    OrgSignup --> Onboarding
    OrgSignup --> OrgDashboard
    OrgDashboard --> ApiKeys
    Common --> Inspection
    ApiKeys --> Ops
    Inspection --> Ops
    Ops --> Release
```

## PR Body Requirements

Each PR should use `.github/pull_request_template.md` and include:

- `Closes #1` style issue closing syntax in the related issue section, using the actual issue number created for that PR.
- A concise Korean summary.
- Mermaid diagrams when the PR changes lifecycle, dependency, request flow, or release flow.
- Verification commands actually run.
- API, DB migration, settings/deploy, and logging/metrics impact.
- Files inspected and assumptions when the PR is agent-authored.

## Issue Body Requirements

Each issue should use `.github/ISSUE_TEMPLATE/feature_request.yml` or `bug_report.yml`.

For initial implementation issues, use:

- Reporter: `Human with AI assistance` or `AI agent`.
- Area: closest affected area.
- Problem: current server history is difficult to review and needs a clean initial implementation record.
- Proposal: restore one bounded part of the current server behavior.
- Acceptance criteria: specific API, DB, test, and parity requirements for that part.
- Non-goals: later implementation steps and unrelated cleanup.
- Evidence / references: this design doc and the relevant existing spec/plan.

## Final Parity Checklist

Before releasing `dev` to `main`, verify:

- Public API routes match current `main`.
- Flyway migrations provide equivalent schema.
- Security, cookie, JWT, and OAuth behavior match current `main`.
- Organization and onboarding flows match current `main`.
- API key lifecycle and authentication match current `main`.
- Worker client configuration and behavior match current `main`.
- Deployment, logging, actuator, metrics, and compose files match current `main`.
- `./gradlew spotlessCheck` passes.
- `./gradlew build` passes.

## Open Decisions

The following details can be decided during execution without changing the implementation strategy:

- Whether the baseline commit keeps Docker/deploy files or restores them later in the ops parity PR.
- Whether dependency cleanup is allowed when behavior remains identical.
- Whether release from `dev` to `main` is done through a GitHub PR or a local merge commit with a release issue.

The following details should be decided before the first code reset PR:

- Exact issue numbers, because branch names include issue numbers.
- Whether old non-main branches such as `api-key-management` and `default-organization-signup` should be left untouched or deleted after the initial implementation work is complete.
