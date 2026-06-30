# Analysis Admission Async Scaffold Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** Rename the public inspection scaffold to analysis and add rate limit, monthly quota reservation, analysis job scaffold, organization webhooks, and scheduler entry points.

**Architecture:** Keep public API authentication in the existing API-key security chain, move the existing inspection module to `com.realillust.analysis`, and add `com.realillust.webhook` as an organization-owned webhook module. Admission remains synchronous up to receipt/job creation; schedulers drive job expiration, webhook delivery retry, and stale usage cleanup without real worker dispatch.

**Tech Stack:** Kotlin 2.3, Spring Boot 4.1, Spring Security, Spring MVC, Spring Data JPA, Flyway, PostgreSQL JSONB, Caffeine, RestAssured, Kotest, MockK.

**Implementation note:** Quota was implemented with `usage_periods` aggregate rows rather than summing `analysis_usage_reservations.period`. A successful admission atomically increments `usage_periods.reserved_count`, then creates `analyses`, `analysis_usage_reservations`, and `analysis_jobs` in the same request flow. `analysis_usage_reservations` remains the per-analysis usage history table and now references `usage_period_id`.

```mermaid
flowchart TD
    A["POST /v1/analyses"] --> B["API key authentication"]
    B --> C["Caffeine rate limit<br/>10 rps + 600 / 10m"]
    C --> D["usage_periods conditional UPDATE<br/>reserved_count + 1"]
    D --> E["Analysis RECEIVED"]
    E --> F["Usage reservation history"]
    F --> G["Analysis job AVAILABLE"]
    G --> H["202 Accepted"]
```

---

## File Structure

### Build And Config

- Modify: `build.gradle.kts`
  - Add Caffeine dependency.
- Modify: `src/main/resources/application.yml`
  - Rename `inspection.image-analysis-worker` to `analysis.image-analysis-worker`.
  - Add `analysis.rate-limit`, `analysis.quota`, `analysis.job`, `analysis.usage-cleanup`, and `webhook.delivery` defaults.

### Database

- Modify: `src/main/resources/db/migration/V5__create_inspections.sql`
  - Replace the current development migration with analysis tables because this is not production.
  - Create `analyses`, `analysis_jobs`, `analysis_usage_reservations`, `webhook_endpoints`, and `webhook_deliveries`.

### Analysis Module

- Move/rename existing files under `src/main/kotlin/com/realillust/inspection` to `src/main/kotlin/com/realillust/analysis`.
- Create:
  - `src/main/kotlin/com/realillust/analysis/domain/Analysis.kt`
  - `src/main/kotlin/com/realillust/analysis/domain/AnalysisStatus.kt`
  - `src/main/kotlin/com/realillust/analysis/domain/AnalysisSource.kt`
  - `src/main/kotlin/com/realillust/analysis/domain/AnalysisJob.kt`
  - `src/main/kotlin/com/realillust/analysis/domain/AnalysisJobStatus.kt`
  - `src/main/kotlin/com/realillust/analysis/domain/AnalysisUsageReservation.kt`
  - `src/main/kotlin/com/realillust/analysis/domain/AnalysisUsageReservationStatus.kt`
  - `src/main/kotlin/com/realillust/analysis/application/AnalysisRepository.kt`
  - `src/main/kotlin/com/realillust/analysis/application/AnalysisJobRepository.kt`
  - `src/main/kotlin/com/realillust/analysis/application/AnalysisUsageReservationRepository.kt`
  - `src/main/kotlin/com/realillust/analysis/application/AnalysisReceiptService.kt`
  - `src/main/kotlin/com/realillust/analysis/application/AnalysisQueryService.kt`
  - `src/main/kotlin/com/realillust/analysis/application/AnalysisAdmissionPipeline.kt`
  - `src/main/kotlin/com/realillust/analysis/application/CaffeineRateLimitGate.kt`
  - `src/main/kotlin/com/realillust/analysis/application/MonthlyQuotaGate.kt`
  - `src/main/kotlin/com/realillust/analysis/application/AnalysisUsageService.kt`
  - `src/main/kotlin/com/realillust/analysis/application/AnalysisJobService.kt`
  - `src/main/kotlin/com/realillust/analysis/application/exception/RateLimitExceededException.kt`
  - `src/main/kotlin/com/realillust/analysis/application/exception/QuotaExceededException.kt`
  - `src/main/kotlin/com/realillust/analysis/application/exception/AnalysisNotFoundException.kt`
  - `src/main/kotlin/com/realillust/analysis/infra/persistence/*`
  - `src/main/kotlin/com/realillust/analysis/presentation/AnalysisV1Controller.kt`
  - `src/main/kotlin/com/realillust/analysis/presentation/scheduler/AnalysisJobScheduler.kt`
  - `src/main/kotlin/com/realillust/analysis/presentation/scheduler/AnalysisUsageCleanupScheduler.kt`

### Webhook Module

- Create:
  - `src/main/kotlin/com/realillust/webhook/domain/WebhookEndpoint.kt`
  - `src/main/kotlin/com/realillust/webhook/domain/WebhookDelivery.kt`
  - `src/main/kotlin/com/realillust/webhook/domain/WebhookDeliveryStatus.kt`
  - `src/main/kotlin/com/realillust/webhook/domain/WebhookEventType.kt`
  - `src/main/kotlin/com/realillust/webhook/application/WebhookEndpointRepository.kt`
  - `src/main/kotlin/com/realillust/webhook/application/WebhookDeliveryRepository.kt`
  - `src/main/kotlin/com/realillust/webhook/application/WebhookEndpointService.kt`
  - `src/main/kotlin/com/realillust/webhook/application/WebhookDeliveryService.kt`
  - `src/main/kotlin/com/realillust/webhook/application/WebhookHttpClient.kt`
  - `src/main/kotlin/com/realillust/webhook/application/WebhookDeliveryProperties.kt`
  - `src/main/kotlin/com/realillust/webhook/application/exception/WebhookEndpointNotFoundException.kt`
  - `src/main/kotlin/com/realillust/webhook/infra/persistence/*`
  - `src/main/kotlin/com/realillust/webhook/infra/client/RestTemplateWebhookHttpClient.kt`
  - `src/main/kotlin/com/realillust/webhook/presentation/WebhookV1Controller.kt`
  - `src/main/kotlin/com/realillust/webhook/presentation/scheduler/WebhookDeliveryScheduler.kt`

### Common

- Modify: `src/main/kotlin/com/realillust/common/presentation/GlobalExceptionHandler.kt`
  - Map analysis/webhook exceptions.
- Modify: `src/main/kotlin/com/realillust/common/presentation/response/AppErrorType.kt`
  - Add `RATE_LIMIT_EXCEEDED`, `QUOTA_EXCEEDED`, and `WEBHOOK_NOT_FOUND`.
- Modify: `src/main/kotlin/com/realillust/common/presentation/security/SecurityConfig.kt`
  - Replace `/v1/inspections/**` API-key matcher with `/v1/analyses/**`.
- Modify: `src/main/kotlin/com/realillust/common/presentation/security/ApiKeyAuthenticationFilter.kt`
  - Replace inspection path guard with analysis path guard.
- Modify: `src/main/kotlin/com/realillust/Application.kt`
  - Add `@EnableScheduling` if not already present.

---

## Task 1: Build Dependency And Configuration

**Files:**
- Modify: `build.gradle.kts`
- Modify: `src/main/resources/application.yml`

- [x] **Step 1: Add Caffeine dependency**

Add the dependency near existing infrastructure dependencies:

```kotlin
implementation("com.github.ben-manes.caffeine:caffeine")
```

- [x] **Step 2: Add analysis and webhook configuration**

Replace `inspection:` in `src/main/resources/application.yml` with:

```yaml
analysis:
  image-analysis-worker:
    base-url: ${IMAGE_ANALYSIS_WORKER_BASE_URL:http://localhost:8000}
    connect-timeout: 2s
    read-timeout: 18s
  rate-limit:
    per-second-limit: 10
    ten-minute-limit: 600
    cache-ttl: 11m
    maximum-size: 100000
  quota:
    free-monthly-limit: 100
    reservation-ttl: 10m
  job:
    fixed-delay: 10s
    stale-timeout: 10m
    batch-size: 20
  usage-cleanup:
    fixed-delay: 5m
    batch-size: 100

webhook:
  delivery:
    fixed-delay: 10s
    connect-timeout: 2s
    read-timeout: 5s
    max-attempts: 17
    max-backoff: 6h
    batch-size: 20
```

- [x] **Step 3: Run compile to catch dependency/config binding issues**

Run:

```bash
./gradlew compileKotlin
```

Expected: fails until later tasks add the referenced configuration classes, or passes if no classes bind these properties yet.

- [x] **Step 4: Commit**

```bash
git add build.gradle.kts src/main/resources/application.yml
git commit -m "chore: add analysis async configuration"
```

---

## Task 2: Rename Inspection Scaffold To Analysis

**Files:**
- Move: `src/main/kotlin/com/realillust/inspection/**` to `src/main/kotlin/com/realillust/analysis/**`
- Move: `src/test/kotlin/com/realillust/inspection/**` to `src/test/kotlin/com/realillust/analysis/**`
- Modify: `src/main/kotlin/com/realillust/common/presentation/security/SecurityConfig.kt`
- Modify: `src/main/kotlin/com/realillust/common/presentation/security/ApiKeyAuthenticationFilter.kt`

- [x] **Step 1: Move packages**

Run:

```bash
mkdir -p src/main/kotlin/com/realillust/analysis src/test/kotlin/com/realillust/analysis
git mv src/main/kotlin/com/realillust/inspection/* src/main/kotlin/com/realillust/analysis/
git mv src/test/kotlin/com/realillust/inspection/* src/test/kotlin/com/realillust/analysis/
rmdir src/main/kotlin/com/realillust/inspection src/test/kotlin/com/realillust/inspection
```

- [x] **Step 2: Replace Kotlin package/import/type names**

Use IDE rename or a careful mechanical replacement:

```text
com.realillust.inspection -> com.realillust.analysis
Inspection -> Analysis
inspection -> analysis
inspections -> analyses
insp_ -> remove by replacing generator with UUID generator
```

The public controller annotation must become:

```kotlin
@RestController
@RequestMapping("/v1/analyses")
class AnalysisV1Controller(private val analysisReceiptService: AnalysisReceiptService) {
```

The response DTO must be:

```kotlin
data class AnalysisReceiptResponse(val analysisId: String, val status: String)
```

- [x] **Step 3: Replace public ID generator with UUID**

Create `src/main/kotlin/com/realillust/analysis/domain/AnalysisPublicIdGenerator.kt`:

```kotlin
package com.realillust.analysis.domain

import org.springframework.stereotype.Component
import java.util.UUID

@Component
class AnalysisPublicIdGenerator {
    fun generate(): UUID = UUID.randomUUID()
}
```

Update `Analysis.publicId` to `UUID`:

```kotlin
@Column(name = "public_id", nullable = false, unique = true)
val publicId: UUID,
```

- [x] **Step 4: Update API key security path**

In `ApiKeyAuthenticationFilter`, use:

```kotlin
private const val ANALYSIS_API_PATH_PREFIX = "/v1/analyses"

override fun shouldNotFilter(request: HttpServletRequest): Boolean {
    val path = request.servletPath
    return path != ANALYSIS_API_PATH_PREFIX && !path.startsWith("$ANALYSIS_API_PATH_PREFIX/")
}
```

In `SecurityConfig`, replace inspection matchers with `/v1/analyses/**`.

- [x] **Step 5: Run renamed focused tests**

Run:

```bash
./gradlew test --tests 'com.realillust.analysis.*'
```

Expected: tests fail only where DB migration still uses inspection table names.

- [x] **Step 6: Commit**

```bash
git add src/main/kotlin src/test/kotlin
git commit -m "refactor: rename inspection scaffold to analysis"
```

---

## Task 3: Replace Development Migration With Analysis Schema

**Files:**
- Modify: `src/main/resources/db/migration/V5__create_inspections.sql`
- Test: `src/test/kotlin/com/realillust/analysis/infra/persistence/AnalysisRepositoryTest.kt`

- [x] **Step 1: Replace migration content**

Because this is not production, replace the existing V5 migration with:

```sql
create table analyses (
    id bigserial primary key,
    public_id uuid not null unique,
    organization_id bigint not null references organizations(id) on delete cascade,
    api_key_id bigint not null references api_keys(id),
    source varchar(32) not null,
    status varchar(32) not null,
    request_payload jsonb not null,
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null
);

create index idx_analyses_organization_created
    on analyses (organization_id, created_at desc);

create index idx_analyses_api_key_created
    on analyses (api_key_id, created_at desc);

create index idx_analyses_status_created
    on analyses (status, created_at desc);

create table analysis_jobs (
    id bigserial primary key,
    analysis_id bigint not null unique references analyses(id) on delete cascade,
    status varchar(32) not null,
    attempts integer not null,
    available_at timestamp with time zone not null,
    locked_at timestamp with time zone,
    locked_by varchar(128),
    last_error_code varchar(64),
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null
);

create index idx_analysis_jobs_status_available
    on analysis_jobs (status, available_at);

create table analysis_usage_reservations (
    id bigserial primary key,
    analysis_id bigint not null unique references analyses(id) on delete cascade,
    organization_id bigint not null references organizations(id) on delete cascade,
    period varchar(7) not null,
    units integer not null,
    status varchar(32) not null,
    reserved_at timestamp with time zone not null,
    committed_at timestamp with time zone,
    released_at timestamp with time zone,
    expires_at timestamp with time zone not null,
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null
);

create index idx_analysis_usage_org_period_status
    on analysis_usage_reservations (organization_id, period, status);

create index idx_analysis_usage_status_expires
    on analysis_usage_reservations (status, expires_at);

create table webhook_endpoints (
    id bigserial primary key,
    public_id uuid not null unique,
    organization_id bigint not null references organizations(id) on delete cascade,
    url varchar(2048) not null,
    secret varchar(255),
    enabled boolean not null,
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null
);

create index idx_webhook_endpoints_organization
    on webhook_endpoints (organization_id);

create table webhook_deliveries (
    id bigserial primary key,
    public_id uuid not null unique,
    endpoint_id bigint not null references webhook_endpoints(id) on delete cascade,
    analysis_id bigint not null references analyses(id) on delete cascade,
    event_type varchar(64) not null,
    status varchar(32) not null,
    payload jsonb not null,
    attempts integer not null,
    next_attempt_at timestamp with time zone not null,
    locked_at timestamp with time zone,
    locked_by varchar(128),
    last_status_code integer,
    last_error_message varchar(1024),
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null
);

create index idx_webhook_deliveries_status_next
    on webhook_deliveries (status, next_attempt_at);

create index idx_webhook_deliveries_analysis
    on webhook_deliveries (analysis_id);
```

- [x] **Step 2: Update repository test assertions**

In `AnalysisRepositoryTest`, assert UUID public IDs and `analyses` persistence:

```kotlin
saved.publicId.toString().shouldNotBeBlank()
saved.status shouldBe AnalysisStatus.RECEIVED
analysisRepository.findByPublicId(saved.publicId)!!.organizationId shouldBe organization.id
```

- [x] **Step 3: Run persistence tests**

Run:

```bash
./gradlew test --tests 'com.realillust.analysis.infra.persistence.*'
```

Expected: PASS.

- [x] **Step 4: Commit**

```bash
git add src/main/resources/db/migration/V5__create_inspections.sql src/test/kotlin/com/realillust/analysis
git commit -m "feat: create analysis async schema"
```

---

## Task 4: Add Analysis Job And Usage Domain

**Files:**
- Create/modify: `src/main/kotlin/com/realillust/analysis/domain/*`
- Create/modify: `src/main/kotlin/com/realillust/analysis/application/*`
- Create/modify: `src/main/kotlin/com/realillust/analysis/infra/persistence/*`
- Test: `src/test/kotlin/com/realillust/analysis/application/AnalysisUsageServiceTest.kt`
- Test: `src/test/kotlin/com/realillust/analysis/application/AnalysisJobServiceTest.kt`

- [x] **Step 1: Add enums**

Create `AnalysisStatus.kt`:

```kotlin
package com.realillust.analysis.domain

enum class AnalysisStatus {
    RECEIVED,
    QUEUED,
    PROCESSING,
    SUCCEEDED,
    FAILED,
    CANCELED,
    EXPIRED,
}
```

Create `AnalysisJobStatus.kt`:

```kotlin
package com.realillust.analysis.domain

enum class AnalysisJobStatus {
    AVAILABLE,
    PROCESSING,
    SUCCEEDED,
    FAILED,
    EXPIRED,
}
```

Create `AnalysisUsageReservationStatus.kt`:

```kotlin
package com.realillust.analysis.domain

enum class AnalysisUsageReservationStatus {
    RESERVED,
    COMMITTED,
    RELEASED,
    EXPIRED,
}
```

- [x] **Step 2: Add domain methods**

`Analysis` must expose transition methods:

```kotlin
fun markQueued() {
    status = AnalysisStatus.QUEUED
}

fun markProcessing() {
    status = AnalysisStatus.PROCESSING
}

fun markExpired() {
    status = AnalysisStatus.EXPIRED
}
```

Use `var status` in the entity so JPA can persist transitions.

`AnalysisUsageReservation` must expose:

```kotlin
fun commit(now: Instant) {
    status = AnalysisUsageReservationStatus.COMMITTED
    committedAt = now
}

fun release(now: Instant) {
    status = AnalysisUsageReservationStatus.RELEASED
    releasedAt = now
}

fun expire(now: Instant) {
    status = AnalysisUsageReservationStatus.EXPIRED
    releasedAt = now
}
```

- [x] **Step 3: Add repositories**

Repository ports:

```kotlin
interface AnalysisJobRepository {
    fun save(job: AnalysisJob): AnalysisJob
    fun findDue(limit: Int, now: Instant): List<AnalysisJob>
}

interface AnalysisUsageReservationRepository {
    fun save(reservation: AnalysisUsageReservation): AnalysisUsageReservation
    fun findByAnalysisId(analysisId: Long): AnalysisUsageReservation?
    fun countActiveUnits(organizationId: Long, period: String): Int
    fun findExpiredReserved(now: Instant, limit: Int): List<AnalysisUsageReservation>
}
```

- [x] **Step 4: Write usage service tests first**

Create tests named:

```kotlin
class AnalysisUsageServiceTest {
    @Test
    fun `FREE quota reserves one unit when capacity remains`() {
        val analysis = saveAnalysis()

        val reservation = analysisUsageService.reserve(organization.id, analysis.id)

        reservation.status shouldBe AnalysisUsageReservationStatus.RESERVED
        reservation.units shouldBe 1
        reservation.period shouldBe "2026-06"
    }

    @Test
    fun `FREE quota rejects when reserved plus committed reaches monthly limit`() {
        repeat(100) {
            saveReservedUsageReservation(organization.id, period = "2026-06")
        }
        val analysis = saveAnalysis()

        shouldThrow<QuotaExceededException> {
            analysisUsageService.reserve(organization.id, analysis.id)
        }
    }

    @Test
    fun `reservation can be committed released and expired`() {
        val committed = saveReservedUsageReservation(organization.id, period = "2026-06")
        val released = saveReservedUsageReservation(organization.id, period = "2026-06")
        val expired = saveReservedUsageReservation(organization.id, period = "2026-06")

        analysisUsageService.commit(committed.analysisId)
        analysisUsageService.release(released.analysisId)
        analysisUsageService.expire(expired.analysisId)

        reservationRepository.findByAnalysisId(committed.analysisId)!!.status shouldBe AnalysisUsageReservationStatus.COMMITTED
        reservationRepository.findByAnalysisId(released.analysisId)!!.status shouldBe AnalysisUsageReservationStatus.RELEASED
        reservationRepository.findByAnalysisId(expired.analysisId)!!.status shouldBe AnalysisUsageReservationStatus.EXPIRED
    }
}
```

Use existing integration test fixture style from `InspectionReceiptServiceTest`, updated to `Analysis`.

- [x] **Step 5: Implement usage service**

Create `AnalysisQuotaProperties`:

```kotlin
@ConfigurationProperties(prefix = "analysis.quota")
data class AnalysisQuotaProperties(
    val freeMonthlyLimit: Int,
    val reservationTtl: Duration,
)
```

Create `AnalysisUsageService`:

```kotlin
@Service
class AnalysisUsageService(
    private val reservationRepository: AnalysisUsageReservationRepository,
    private val entitlementRepository: OrganizationEntitlementRepository,
    private val properties: AnalysisQuotaProperties,
    private val clock: Clock,
) {
    fun reserve(organizationId: Long, analysisId: Long): AnalysisUsageReservation {
        val period = YearMonth.now(clock).toString()
        val activeUnits = reservationRepository.countActiveUnits(organizationId, period)
        if (activeUnits >= monthlyLimit(organizationId)) {
            throw QuotaExceededException()
        }
        val now = Instant.now(clock)
        return reservationRepository.save(
            AnalysisUsageReservation(
                analysisId = analysisId,
                organizationId = organizationId,
                period = period,
                units = 1,
                status = AnalysisUsageReservationStatus.RESERVED,
                reservedAt = now,
                expiresAt = now.plus(properties.reservationTtl),
            ),
        )
    }

    private fun monthlyLimit(organizationId: Long): Int {
        val entitlement = entitlementRepository.findByOrganizationId(organizationId)
            ?: throw QuotaExceededException("Organization entitlement is missing.")
        return when (entitlement.planCode) {
            PlanCode.FREE -> properties.freeMonthlyLimit
        }
    }
}
```

- [x] **Step 6: Run usage/job tests**

Run:

```bash
./gradlew test --tests 'com.realillust.analysis.application.AnalysisUsageServiceTest' --tests 'com.realillust.analysis.application.AnalysisJobServiceTest'
```

Expected: PASS.

- [x] **Step 7: Commit**

```bash
git add src/main/kotlin/com/realillust/analysis src/test/kotlin/com/realillust/analysis
git commit -m "feat: add analysis job and usage domain"
```

---

## Task 5: Implement Caffeine Rate Limit Gate

**Files:**
- Create: `src/main/kotlin/com/realillust/analysis/application/AnalysisRateLimitProperties.kt`
- Create: `src/main/kotlin/com/realillust/analysis/application/CaffeineRateLimitGate.kt`
- Create: `src/main/kotlin/com/realillust/analysis/application/exception/RateLimitExceededException.kt`
- Test: `src/test/kotlin/com/realillust/analysis/application/CaffeineRateLimitGateTest.kt`

- [x] **Step 1: Write rate limit tests**

Create tests:

```kotlin
class CaffeineRateLimitGateTest {
    @Test
    fun `allows ten requests per second and rejects the eleventh`() {
        val context = AnalysisAdmissionContext(organizationId = 1L, apiKeyId = 10L, requestPayload = objectNode())

        repeat(10) { gate.check(context) }

        shouldThrow<RateLimitExceededException> {
            gate.check(context)
        }
    }

    @Test
    fun `allows six hundred requests per ten minutes and rejects the six hundred first`() {
        val context = AnalysisAdmissionContext(organizationId = 1L, apiKeyId = 10L, requestPayload = objectNode())
        repeat(600) {
            clock.advanceSeconds(1)
            gate.check(context)
        }

        shouldThrow<RateLimitExceededException> {
            gate.check(context)
        }
    }
}
```

Use a mutable `Clock` test helper with an `advanceSeconds(seconds: Long)` method so the 10-minute test does not trip the 10 rps rule. The expected exception is `RateLimitExceededException`.

- [x] **Step 2: Implement properties and exception**

```kotlin
@ConfigurationProperties(prefix = "analysis.rate-limit")
data class AnalysisRateLimitProperties(
    val perSecondLimit: Int,
    val tenMinuteLimit: Int,
    val cacheTtl: Duration,
    val maximumSize: Long,
)
```

```kotlin
class RateLimitExceededException(message: String = "Rate limit exceeded.") : BaseException(message)
```

- [x] **Step 3: Implement Caffeine gate**

```kotlin
data class RateLimitBucketKey(
    val apiKeyId: Long,
    val window: String,
    val bucket: Long,
)

@Service
class CaffeineRateLimitGate(
    properties: AnalysisRateLimitProperties,
    private val clock: Clock,
) : RateLimitGate {
    private val cache: Cache<RateLimitBucketKey, AtomicInteger> = Caffeine.newBuilder()
        .expireAfterWrite(properties.cacheTtl)
        .maximumSize(properties.maximumSize)
        .build()

    private val perSecondLimit = properties.perSecondLimit
    private val tenMinuteLimit = properties.tenMinuteLimit

    override fun check(context: AnalysisAdmissionContext) {
        val epochSecond = Instant.now(clock).epochSecond
        checkWindow(context.apiKeyId, "1s", epochSecond, perSecondLimit)
        checkWindow(context.apiKeyId, "10m", epochSecond / 600, tenMinuteLimit)
    }

    private fun checkWindow(apiKeyId: Long, window: String, bucket: Long, limit: Int) {
        val key = RateLimitBucketKey(apiKeyId, window, bucket)
        val count = cache.get(key) { AtomicInteger(0) }.incrementAndGet()
        if (count > limit) {
            throw RateLimitExceededException()
        }
    }
}
```

- [x] **Step 4: Run rate limit tests**

```bash
./gradlew test --tests 'com.realillust.analysis.application.CaffeineRateLimitGateTest'
```

Expected: PASS.

- [x] **Step 5: Commit**

```bash
git add src/main/kotlin/com/realillust/analysis src/test/kotlin/com/realillust/analysis
git commit -m "feat: add caffeine analysis rate limit"
```

---

## Task 6: Wire Analysis Receipt Admission

**Files:**
- Modify: `src/main/kotlin/com/realillust/analysis/application/AnalysisReceiptService.kt`
- Modify: `src/main/kotlin/com/realillust/analysis/application/AnalysisAdmissionPipeline.kt`
- Modify: `src/main/kotlin/com/realillust/analysis/presentation/AnalysisV1Controller.kt`
- Modify: `src/main/kotlin/com/realillust/common/presentation/GlobalExceptionHandler.kt`
- Modify: `src/main/kotlin/com/realillust/common/presentation/response/AppErrorType.kt`
- Test: `src/test/kotlin/com/realillust/analysis/presentation/AnalysisE2eTest.kt`

- [x] **Step 1: Add error types**

Add enum values:

```kotlin
RATE_LIMIT_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS, "요청 한도를 초과했습니다."),
QUOTA_EXCEEDED(HttpStatus.PAYMENT_REQUIRED, "월간 사용량 한도를 초과했습니다."),
ANALYSIS_NOT_FOUND(HttpStatus.NOT_FOUND, "존재하지 않는 analysis입니다."),
```

Map exceptions in `GlobalExceptionHandler`:

```kotlin
is RateLimitExceededException -> AppErrorType.RATE_LIMIT_EXCEEDED
is QuotaExceededException -> AppErrorType.QUOTA_EXCEEDED
is AnalysisNotFoundException -> AppErrorType.ANALYSIS_NOT_FOUND
```

- [x] **Step 2: Update admission pipeline**

The pipeline must call only rate limit and quota:

```kotlin
class AnalysisAdmissionPipeline(
    private val rateLimitGate: RateLimitGate,
    private val quotaGate: QuotaGate,
) {
    fun admit(context: AnalysisAdmissionContext) {
        rateLimitGate.check(context)
        quotaGate.reserve(context)
    }
}
```

Remove idempotency from the pipeline for this issue.

- [x] **Step 3: Create analysis and job in one transaction**

`AnalysisReceiptService.create` must:

```text
1. create Analysis(RECEIVED)
2. save Analysis
3. reserve usage for saved analysis id
4. create AnalysisJob(AVAILABLE)
5. return UUID analysisId and RECEIVED status
```

Keep this transactional. If quota reservation fails, the analysis row must roll back.

- [x] **Step 4: Add GET endpoint**

In `AnalysisV1Controller`:

```kotlin
@GetMapping("/{analysisId}")
fun get(
    @AuthenticationPrincipal principal: ApiKeyPrincipal,
    @PathVariable analysisId: UUID,
): ResponseEntity<AppResponse<AnalysisResponse>> {
    val result = analysisQueryService.get(principal.organizationId, analysisId)
    return ResponseEntity.ok(AppResponse.success(result.toResponse()))
}
```

- [x] **Step 5: Run E2E tests**

```bash
./gradlew test --tests 'com.realillust.analysis.presentation.AnalysisE2eTest'
```

Expected: PASS for create/read/auth failures/rate limit/quota cases.

- [x] **Step 6: Commit**

```bash
git add src/main/kotlin src/test/kotlin
git commit -m "feat: wire analysis admission receipt"
```

---

## Task 7: Add Organization Webhook Endpoint CRUD

**Files:**
- Create: `src/main/kotlin/com/realillust/webhook/domain/WebhookEndpoint.kt`
- Create: `src/main/kotlin/com/realillust/webhook/application/WebhookEndpointService.kt`
- Create: `src/main/kotlin/com/realillust/webhook/presentation/WebhookV1Controller.kt`
- Create: `src/main/kotlin/com/realillust/webhook/presentation/dto/*`
- Test: `src/test/kotlin/com/realillust/webhook/presentation/WebhookE2eTest.kt`

- [x] **Step 1: Write endpoint E2E tests**

Cover:

```text
organization member can create webhook
organization member can list webhooks
organization member can update url enabled secret
organization member can delete webhook
non-member receives 403
```

Use the same JWT cookie/auth fixture style as `OrganizationE2eTest`.

- [x] **Step 2: Implement endpoint entity**

```kotlin
@Entity
@Table(name = "webhook_endpoints")
class WebhookEndpoint(
    @Column(name = "public_id", nullable = false, unique = true)
    val publicId: UUID,

    @Column(name = "organization_id", nullable = false)
    val organizationId: Long,

    @Column(nullable = false, length = 2048)
    var url: String,

    @Column(length = 255)
    var secret: String?,

    @Column(nullable = false)
    var enabled: Boolean,
) : AuditableEntity() {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0L
}
```

- [x] **Step 3: Implement service authorization**

Every service method must call an organization membership check equivalent to existing organization-owned APIs:

```kotlin
organizationService.get(userId, organizationPublicIdOrId)
```

Use the existing organization service/repository pattern rather than adding a new authorization concept.

- [x] **Step 4: Implement REST controller**

Use:

```kotlin
@RequestMapping("/v1/organizations/{organizationId}/webhooks")
```

Path variable `organizationId` should match the existing organization public ID style used by current organization APIs.

- [x] **Step 5: Run webhook endpoint tests**

```bash
./gradlew test --tests 'com.realillust.webhook.presentation.WebhookE2eTest'
```

Expected: PASS.

- [x] **Step 6: Commit**

```bash
git add src/main/kotlin/com/realillust/webhook src/test/kotlin/com/realillust/webhook
git commit -m "feat: add organization webhook endpoints"
```

---

## Task 8: Add Webhook Delivery And Retry Scheduler

**Files:**
- Create: `src/main/kotlin/com/realillust/webhook/domain/WebhookDelivery.kt`
- Create: `src/main/kotlin/com/realillust/webhook/application/WebhookDeliveryService.kt`
- Create: `src/main/kotlin/com/realillust/webhook/application/WebhookHttpClient.kt`
- Create: `src/main/kotlin/com/realillust/webhook/infra/client/RestTemplateWebhookHttpClient.kt`
- Create: `src/main/kotlin/com/realillust/webhook/presentation/scheduler/WebhookDeliveryScheduler.kt`
- Test: `src/test/kotlin/com/realillust/webhook/application/WebhookDeliveryServiceTest.kt`

- [x] **Step 1: Write retry behavior tests**

Cover:

```text
2xx marks delivery SUCCEEDED
timeout schedules retry
408 schedules retry
5xx schedules retry
non-408 4xx marks ABANDONED
17th failed attempt marks ABANDONED
backoff sequence starts 1s 2s 4s 8s
backoff is capped at 6h
```

- [x] **Step 2: Implement delivery status**

```kotlin
enum class WebhookDeliveryStatus {
    PENDING,
    DELIVERING,
    SUCCEEDED,
    ABANDONED,
}
```

- [x] **Step 3: Implement backoff**

```kotlin
fun nextBackoff(attempts: Int): Duration {
    val seconds = 1L shl (attempts - 1).coerceAtMost(30)
    return Duration.ofSeconds(seconds).coerceAtMost(properties.maxBackoff)
}
```

Use attempts after the failed attempt. The first failure schedules `1s`.

- [x] **Step 4: Implement scheduler entry point**

```kotlin
@Component
class WebhookDeliveryScheduler(
    private val webhookDeliveryService: WebhookDeliveryService,
    private val properties: WebhookDeliveryProperties,
) {
    @Scheduled(fixedDelayString = "\${webhook.delivery.fixed-delay}")
    fun run() {
        webhookDeliveryService.deliverDue(properties.batchSize)
    }
}
```

- [x] **Step 5: Run webhook delivery tests**

```bash
./gradlew test --tests 'com.realillust.webhook.application.WebhookDeliveryServiceTest'
```

Expected: PASS.

- [x] **Step 6: Commit**

```bash
git add src/main/kotlin/com/realillust/webhook src/test/kotlin/com/realillust/webhook
git commit -m "feat: add webhook delivery retry scheduler"
```

---

## Task 9: Add Analysis Job And Usage Cleanup Schedulers

**Files:**
- Create: `src/main/kotlin/com/realillust/analysis/application/AnalysisJobProperties.kt`
- Create: `src/main/kotlin/com/realillust/analysis/application/AnalysisUsageCleanupProperties.kt`
- Create: `src/main/kotlin/com/realillust/analysis/presentation/scheduler/AnalysisJobScheduler.kt`
- Create: `src/main/kotlin/com/realillust/analysis/presentation/scheduler/AnalysisUsageCleanupScheduler.kt`
- Modify: `src/main/kotlin/com/realillust/Application.kt`
- Test: `src/test/kotlin/com/realillust/analysis/application/AnalysisJobServiceTest.kt`

- [x] **Step 1: Enable scheduling**

Add:

```kotlin
@EnableScheduling
@SpringBootApplication
class Application
```

- [x] **Step 2: Implement job scheduler**

```kotlin
@Component
class AnalysisJobScheduler(
    private val analysisJobService: AnalysisJobService,
    private val properties: AnalysisJobProperties,
) {
    @Scheduled(fixedDelayString = "\${analysis.job.fixed-delay}")
    fun run() {
        analysisJobService.processDueJobs(properties.batchSize)
    }
}
```

- [x] **Step 3: Implement usage cleanup scheduler**

```kotlin
@Component
class AnalysisUsageCleanupScheduler(
    private val analysisUsageService: AnalysisUsageService,
    private val properties: AnalysisUsageCleanupProperties,
) {
    @Scheduled(fixedDelayString = "\${analysis.usage-cleanup.fixed-delay}")
    fun run() {
        analysisUsageService.expireStaleReservations(properties.batchSize)
    }
}
```

- [x] **Step 4: Implement stale job behavior**

`AnalysisJobService.processDueJobs` must:

```text
find due jobs
mark available job QUEUED then PROCESSING
because real worker is excluded, do not call worker
expire jobs/analyses older than stale timeout
expire usage reservation
create analysis.expired webhook deliveries
```

- [x] **Step 5: Run scheduler service tests**

```bash
./gradlew test --tests 'com.realillust.analysis.application.AnalysisJobServiceTest'
```

Expected: PASS.

- [x] **Step 6: Commit**

```bash
git add src/main/kotlin/com/realillust/analysis src/test/kotlin/com/realillust/analysis src/main/kotlin/com/realillust/Application.kt
git commit -m "feat: add analysis schedulers"
```

---

## Task 10: Final Verification, Docs, And PR

**Files:**
- Modify: `docs/superpowers/plans/2026-06-30-analysis-admission-async-scaffold.md`
- PR body uses: `.github/pull_request_template.md`

- [x] **Step 1: Run formatting**

```bash
./gradlew spotlessApply
./gradlew spotlessCheck
```

Expected: PASS.

- [x] **Step 2: Run full build**

```bash
./gradlew build
```

Expected: PASS.

- [x] **Step 3: Search for accidental public inspection API remnants**

```bash
rg -n 'v1/inspections|InspectionV1Controller|inspection receipt|insp_' src/main src/test docs/superpowers/specs/2026-06-30-analysis-admission-async-scaffold-design.md
```

Expected: no public API remnants. Mentions in historical docs outside this spec are acceptable.

- [x] **Step 4: Commit any final formatting/test updates**

```bash
git status --short
git add .
git commit -m "test: verify analysis admission async scaffold"
```

Skip this commit if `git status --short` is clean.

- [x] **Step 5: Push branch**

```bash
git push -u origin feat/26/analysis-admission-async-scaffold
```

- [x] **Step 6: Open PR**

```bash
gh pr create \
  --base dev \
  --head feat/26/analysis-admission-async-scaffold \
  --title "feat: add analysis admission async scaffold (#26)" \
  --body-file /tmp/analysis-admission-async-scaffold-pr.md
```

Use this PR body:

```markdown
## Related Issue

- Closes #26

## Summary

- Renames the public inspection scaffold to analysis and exposes `/v1/analyses`.
- Adds Caffeine API-key rate limiting, FREE monthly quota reservation, and analysis job scaffold.
- Adds organization-owned webhook endpoints and at-least-once webhook delivery retry scheduler.
- Adds usage cleanup and job scheduler entry points without real worker dispatch.

```mermaid
flowchart TD
    A["POST /v1/analyses"] --> B["API key auth"]
    B --> C["Rate limit<br/>10 rps + 600 / 10m"]
    C --> D["Quota reserve<br/>FREE 100/month"]
    D --> E["Analysis RECEIVED"]
    E --> F["Analysis job scaffold"]
    F --> G["Schedulers"]
    G --> H["Usage cleanup"]
    G --> I["Webhook delivery retry"]
```

```mermaid
flowchart TD
    A["Issue #26"] --> B["Feature branch"]
    B --> C["Spec"]
    C --> D["Plan"]
    D --> E["Implementation"]
    E --> F["PR"]
    F --> G["CI / Review"]
    G --> H["Merge to dev"]
```

## Verification

- [x] `./gradlew spotlessCheck`
- [x] `./gradlew build`
- [x] 수동 검증: not run

## Impact

- API: `/v1/inspections` is replaced by `/v1/analyses`; webhooks use `/v1/organizations/{organizationId}/webhooks`.
- DB / 마이그레이션: replaces development V5 inspection migration with analysis, usage, job, and webhook tables.
- 설정 / 배포: adds Caffeine and scheduler configuration.
- 모니터링 / 로그 / 메트릭: none.

## Checklist

- [x] PR 범위가 issue의 scope와 일치합니다.
- [x] 필요한 테스트, 문서, 설정, 마이그레이션을 함께 반영했습니다.
- [x] secret, token, 개인정보가 포함되지 않았습니다.
- [x] AI가 생성하거나 크게 수정한 내용은 사람이 검토했습니다.

## Notes

- Idempotency and real worker dispatch are intentionally excluded.
- Webhook delivery is at-least-once; duplicate delivery is possible by design.
```

---

## Self-Review

- Spec coverage: This plan covers naming migration, analysis public API, Caffeine rate limit, quota reservation, analysis jobs, webhooks, schedulers, error mapping, testing, Mermaid issue/PR diagrams, and PR creation.
- Intentional exclusions preserved: idempotency, real worker dispatch, request callback URLs, API-key-owned webhooks, webhook signing, paid billing, typed analysis request contract.
- Type consistency: public resource is `Analysis`, path is `/v1/analyses`, public ID is UUID, webhooks are `WebhookEndpoint`/`WebhookDelivery`, quota status values are `RESERVED`, `COMMITTED`, `RELEASED`, and `EXPIRED`.
