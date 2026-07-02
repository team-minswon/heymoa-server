# Acceptance Test Flows Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add `com.realillust.acceptance` tests for user dashboard, developer API, and scheduler/handler-backed asynchronous flows.

**Architecture:** Reuse `AbstractE2eTest` for real HTTP, Security filters, and PostgreSQL. Keep scheduler behavior deterministic by calling application handlers directly instead of waiting for `@Scheduled`.

**Tech Stack:** Kotlin, Spring Boot test, RestAssured, Testcontainers PostgreSQL, MockK/SpringMockK.

---

### Task 1: Acceptance Spec And Package Scaffold

**Files:**
- Create: `src/test/kotlin/com/realillust/acceptance/AcceptanceSupport.kt`
- Create: `src/test/kotlin/com/realillust/acceptance/UserDashboardAcceptanceTest.kt`
- Create: `src/test/kotlin/com/realillust/acceptance/DeveloperApiAnalysisAcceptanceTest.kt`
- Create: `src/test/kotlin/com/realillust/acceptance/AnalysisJobLifecycleAcceptanceTest.kt`
- Create: `src/test/kotlin/com/realillust/acceptance/DeveloperApiIdempotencyAcceptanceTest.kt`
- Create: `src/test/kotlin/com/realillust/acceptance/DeveloperApiQuotaAcceptanceTest.kt`
- Create: `src/test/kotlin/com/realillust/acceptance/DeveloperApiRateLimitAcceptanceTest.kt`
- Create: `src/test/kotlin/com/realillust/acceptance/WebhookDeliveryAcceptanceTest.kt`
- Create: `src/test/kotlin/com/realillust/acceptance/UsageReservationCleanupAcceptanceTest.kt`

- [x] **Step 1: Create `AcceptanceSupport`**

Create shared fixture and HTTP helper functions with Korean names. Include helpers for users, organizations, onboarding, API key creation, webhook creation, analysis creation, and usage lookup.

- [x] **Step 2: Add `UserDashboardAcceptanceTest`**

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

- [x] **Step 3: Add `DeveloperApiAnalysisAcceptanceTest`**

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

- [x] **Step 4: Add `AnalysisJobLifecycleAcceptanceTest`**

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

- [x] **Step 5: Add `DeveloperApiIdempotencyAcceptanceTest`**

Implement the flow:

```text
API key 생성
Idempotency-Key와 같은 payload로 POST /v1/analyses 호출
같은 key와 같은 payload로 재시도
같은 analysisId 재응답 확인
같은 key와 다른 payload는 409 IDEMPOTENCY_CONFLICT 확인
usage reserved_count가 중복 증가하지 않는지 확인
```

- [x] **Step 6: Add `DeveloperApiQuotaAcceptanceTest`**

Implement the flow:

```text
현재 월 usage_periods를 limit 도달 상태로 준비
API key로 POST /v1/analyses 호출
402 QUOTA_EXCEEDED 확인
usage counter가 바뀌지 않는지 확인
```

- [x] **Step 7: Add `DeveloperApiRateLimitAcceptanceTest`**

Implement the flow:

```text
테스트용 낮은 rate limit 설정 적용
같은 조직에서 연속 분석 접수
한도 초과 요청이 429 RATE_LIMIT_EXCEEDED로 차단되는지 확인
```

- [x] **Step 8: Add `WebhookDeliveryAcceptanceTest`**

Implement the flow:

```text
webhook endpoint 등록
analysis job 성공 처리로 webhook delivery 생성
WebhookDeliveryHandler.deliverDue(10) 직접 호출
fake customer endpoint 200 응답
delivery SUCCEEDED와 webhook attempt 조회 확인
```

- [x] **Step 9: Add `UsageReservationCleanupAcceptanceTest`**

Implement the flow:

```text
API key로 POST /v1/analyses 호출
예약 만료 시간을 과거로 준비
AnalysisUsageHandler.expireStaleReservations(10) 직접 호출
reservation EXPIRED와 reserved_count 감소 확인
```

### Task 2: Verification

**Files:**
- Test: `src/test/kotlin/com/realillust/acceptance/*AcceptanceTest.kt`

- [x] **Step 1: Format tests**

Run:

```bash
./gradlew spotlessApply
```

Expected: formatting completes without errors.

- [x] **Step 2: Run acceptance tests**

Run:

```bash
./gradlew test --tests '*AcceptanceTest'
```

Expected: all acceptance tests pass.

- [x] **Step 3: Run full test suite**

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
