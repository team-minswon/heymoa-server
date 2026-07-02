# Acceptance Test Flows Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add the first `com.realillust.acceptance` tests for user dashboard and developer API flows.

**Architecture:** Reuse `AbstractE2eTest` for real HTTP, Security filters, and PostgreSQL. Keep scheduler behavior deterministic by calling application handlers directly instead of waiting for `@Scheduled`.

**Tech Stack:** Kotlin, Spring Boot test, RestAssured, Testcontainers PostgreSQL, MockK/SpringMockK.

---

### Task 1: Acceptance Spec And Package Scaffold

**Files:**
- Create: `src/test/kotlin/com/realillust/acceptance/AcceptanceSupport.kt`
- Create: `src/test/kotlin/com/realillust/acceptance/UserDashboardAcceptanceTest.kt`
- Create: `src/test/kotlin/com/realillust/acceptance/DeveloperApiAnalysisAcceptanceTest.kt`
- Create: `src/test/kotlin/com/realillust/acceptance/AnalysisJobLifecycleAcceptanceTest.kt`

- [ ] **Step 1: Create `AcceptanceSupport`**

Create shared fixture and HTTP helper functions with Korean names. Include helpers for users, organizations, onboarding, API key creation, webhook creation, analysis creation, and usage lookup.

- [ ] **Step 2: Add `UserDashboardAcceptanceTest`**

Implement the flow:

```text
온보딩 필요 사용자 생성
온보딩 제출
내 정보 조회
조직 목록 조회
API key 생성
API key 목록 조회
webhook endpoint 등록
webhook endpoint 목록 조회
현재 사용량 조회
```

- [ ] **Step 3: Add `DeveloperApiAnalysisAcceptanceTest`**

Implement the flow:

```text
대시보드 사용자와 조직 생성
API key 생성
API key로 POST /v1/analyses 호출
GET /v1/analyses/{analysisId} 조회
조직 analysis 목록 조회
현재 사용량 조회
repository로 analysis/job/reservation 생성 확인
```

- [ ] **Step 4: Add `AnalysisJobLifecycleAcceptanceTest`**

Implement the flow:

```text
webhook endpoint 등록
API key로 POST /v1/analyses 호출
fake worker success 설정
AnalysisJobHandler.processDueJobs(10) 직접 호출
analysis 상태 SUCCEEDED 확인
usage reserved_count 감소 / used_count 증가 확인
webhook delivery 생성 확인
```

### Task 2: Verification

**Files:**
- Test: `src/test/kotlin/com/realillust/acceptance/*AcceptanceTest.kt`

- [ ] **Step 1: Format tests**

Run:

```bash
./gradlew spotlessApply
```

Expected: formatting completes without errors.

- [ ] **Step 2: Run acceptance tests**

Run:

```bash
./gradlew test --tests '*AcceptanceTest'
```

Expected: all acceptance tests pass.

- [ ] **Step 3: Run full test suite**

Run:

```bash
./gradlew test
```

Expected: full test suite passes.

### Task 3: Commit

- [ ] **Step 1: Review diff**

Run:

```bash
git diff --stat
git diff -- docs/superpowers src/test/kotlin/com/realillust/acceptance
```

- [ ] **Step 2: Commit**

Run:

```bash
git add docs/superpowers/specs/2026-07-02-acceptance-test-flows-design.md \
  docs/superpowers/plans/2026-07-02-acceptance-test-flows.md \
  src/test/kotlin/com/realillust/acceptance
git commit -m "test: add acceptance flow tests"
```
