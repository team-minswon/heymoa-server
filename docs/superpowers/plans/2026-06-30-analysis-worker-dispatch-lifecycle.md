# Analysis Worker Dispatch Lifecycle Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make scheduled analysis jobs call the worker client and close the analysis/job/usage/webhook lifecycle for success, retryable failure, exhausted retry, non-retryable failure, and stale expiration.

**Architecture:** Keep public analysis requests and worker results as temporary contracts. `AnalysisJobService` orchestrates short transactional state changes around an external worker call; usage and webhook side effects are applied only when a job reaches a terminal state. Retry behavior is configured through `analysis.job`.

**Tech Stack:** Kotlin, Spring Boot, Spring Scheduling, Spring transaction management, Spring HTTP Interface, JPA/Hibernate, MockK, AssertJ, Gradle, Spotless.

---

## File Map

- Modify `src/main/kotlin/com/realillust/analysis/domain/Analysis.kt`
  - Add explicit terminal transition methods.
- Modify `src/main/kotlin/com/realillust/analysis/domain/AnalysisJob.kt`
  - Add success, failure, and retry transition methods.
- Modify `src/main/kotlin/com/realillust/analysis/application/AnalysisJobProperties.kt`
  - Add `maxAttempts` and `retryBackoffs`.
- Modify `src/main/resources/application.yml`
  - Add development retry defaults under `analysis.job`.
- Modify `src/main/kotlin/com/realillust/analysis/application/dto/ImageAnalysisWorkerRequest.kt`
  - Replace multipart temporary DTO with raw JSON temporary DTO.
- Modify `src/main/kotlin/com/realillust/analysis/application/dto/ImageAnalysisWorkerResponse.kt`
  - Keep a minimal empty success DTO.
- Modify `src/main/kotlin/com/realillust/analysis/infra/client/ImageAnalysisWorkerHttpClient.kt`
  - Change worker call to JSON POST.
- Modify `src/main/kotlin/com/realillust/analysis/infra/client/ImageAnalysisWorkerRestClient.kt`
  - Pass the raw JSON worker request to the HTTP interface.
- Modify `src/main/kotlin/com/realillust/analysis/application/AnalysisJobService.kt`
  - Inject `ImageAnalysisWorkerClient`.
  - Lock jobs, call worker, and apply lifecycle outcomes.
- Modify `src/test/kotlin/com/realillust/analysis/application/AnalysisJobServiceTest.kt`
  - Replace scaffold tests with lifecycle tests.

## Current Starting Point

The current `AnalysisJobService.processDueJobs` only marks fresh jobs as `PROCESSING`:

```kotlin
analysis.markQueued()
analysis.markProcessing()
it.markProcessing(now, WORKER_ID)
```

After this plan, fresh jobs should call `ImageAnalysisWorkerClient.analyze(...)` and then move to success, retry, or failure outcomes.

### Task 1: Add Failing Lifecycle Tests

**Files:**
- Modify: `src/test/kotlin/com/realillust/analysis/application/AnalysisJobServiceTest.kt`

- [x] **Step 1: Replace the test fixture with a worker-aware fixture**

Replace the current service fixture fields with this version. This adds `workerClient` and retry backoff properties.

```kotlin
private val analysisJobRepository = mockk<AnalysisJobRepository>()
private val analysisRepository = mockk<AnalysisRepository>()
private val analysisUsageService = mockk<AnalysisUsageService>()
private val webhookDeliveryService = mockk<WebhookDeliveryService>()
private val workerClient = mockk<ImageAnalysisWorkerClient>()
private val properties = AnalysisJobProperties(
    fixedDelay = Duration.ofSeconds(10),
    staleTimeout = Duration.ofMinutes(10),
    batchSize = 20,
    maxAttempts = 3,
    retryBackoffs = listOf(Duration.ofSeconds(5), Duration.ofSeconds(15), Duration.ofSeconds(45)),
)
private val clock = Clock.fixed(Instant.parse("2026-06-30T00:20:00Z"), ZoneOffset.UTC)
init {
    every { analysisJobRepository.save(any()) } answers { firstArg() }
    every { analysisRepository.save(any()) } answers { firstArg() }
}
private val service = AnalysisJobService(
    analysisJobRepository = analysisJobRepository,
    analysisRepository = analysisRepository,
    analysisUsageService = analysisUsageService,
    webhookDeliveryService = webhookDeliveryService,
    workerClient = workerClient,
    properties = properties,
    clock = clock,
)
```

- [x] **Step 2: Replace the fresh processing scaffold test with a success test**

Remove `fresh due job is marked processing without real worker dispatch` and add:

```kotlin
@Test
fun `fresh due job dispatches worker succeeds commits usage and creates succeeded webhook`() {
    val job = job(availableAt = Instant.now(clock).minusSeconds(60))
    val analysis = analysis()
    every { analysisJobRepository.findDue(1, Instant.now(clock)) } returns listOf(job)
    every { analysisRepository.findById(0L) } returns analysis
    every { workerClient.analyze(any()) } returns ImageAnalysisWorkerResponse()
    every { analysisUsageService.commit(0L) } returns true
    every {
        webhookDeliveryService.createForAnalysis(analysis, WebhookEventType.ANALYSIS_SUCCEEDED)
    } returns 1

    val processedCount = service.processDueJobs(1)

    assertThat(processedCount).isEqualTo(1)
    assertThat(job.status).isEqualTo(AnalysisJobStatus.SUCCEEDED)
    assertThat(job.attempts).isEqualTo(1)
    assertThat(analysis.status).isEqualTo(AnalysisStatus.SUCCEEDED)
    verify {
        workerClient.analyze(
            match {
                it.analysisId == analysis.publicId.toString() &&
                    it.organizationId == 10L &&
                    it.requestPayload == analysis.requestPayload
            },
        )
    }
    verify { analysisUsageService.commit(0L) }
    verify { webhookDeliveryService.createForAnalysis(analysis, WebhookEventType.ANALYSIS_SUCCEEDED) }
}
```

- [x] **Step 3: Add retryable failure with attempts remaining test**

Add:

```kotlin
@Test
fun `retryable worker failure reschedules job and keeps usage reserved`() {
    val job = job(availableAt = Instant.now(clock).minusSeconds(60))
    val analysis = analysis()
    every { analysisJobRepository.findDue(1, Instant.now(clock)) } returns listOf(job)
    every { analysisRepository.findById(0L) } returns analysis
    every { workerClient.analyze(any()) } throws RetryableImageAnalysisWorkerClientException("worker unavailable")

    val processedCount = service.processDueJobs(1)

    assertThat(processedCount).isEqualTo(1)
    assertThat(job.status).isEqualTo(AnalysisJobStatus.AVAILABLE)
    assertThat(job.attempts).isEqualTo(1)
    assertThat(job.availableAt).isEqualTo(Instant.parse("2026-06-30T00:20:05Z"))
    assertThat(job.lastErrorCode).isEqualTo("WORKER_RETRYABLE_FAILURE")
    assertThat(analysis.status).isEqualTo(AnalysisStatus.PROCESSING)
    verify(exactly = 0) { analysisUsageService.commit(any()) }
    verify(exactly = 0) { analysisUsageService.release(any()) }
    verify(exactly = 0) { webhookDeliveryService.createForAnalysis(any(), WebhookEventType.ANALYSIS_FAILED) }
}
```

- [x] **Step 4: Add exhausted retryable failure test**

Add:

```kotlin
@Test
fun `exhausted retryable worker failure fails analysis releases usage and creates failed webhook`() {
    val job = job(availableAt = Instant.now(clock).minusSeconds(60), attempts = 2)
    val analysis = analysis()
    every { analysisJobRepository.findDue(1, Instant.now(clock)) } returns listOf(job)
    every { analysisRepository.findById(0L) } returns analysis
    every { workerClient.analyze(any()) } throws RetryableImageAnalysisWorkerClientException("worker unavailable")
    every { analysisUsageService.release(0L) } returns true
    every { webhookDeliveryService.createForAnalysis(analysis, WebhookEventType.ANALYSIS_FAILED) } returns 1

    val processedCount = service.processDueJobs(1)

    assertThat(processedCount).isEqualTo(1)
    assertThat(job.status).isEqualTo(AnalysisJobStatus.FAILED)
    assertThat(job.attempts).isEqualTo(3)
    assertThat(job.lastErrorCode).isEqualTo("WORKER_RETRYABLE_FAILURE")
    assertThat(analysis.status).isEqualTo(AnalysisStatus.FAILED)
    verify { analysisUsageService.release(0L) }
    verify { webhookDeliveryService.createForAnalysis(analysis, WebhookEventType.ANALYSIS_FAILED) }
}
```

- [x] **Step 5: Add non-retryable failure test**

Add:

```kotlin
@Test
fun `non retryable worker failure fails analysis commits usage and creates failed webhook`() {
    val job = job(availableAt = Instant.now(clock).minusSeconds(60))
    val analysis = analysis()
    every { analysisJobRepository.findDue(1, Instant.now(clock)) } returns listOf(job)
    every { analysisRepository.findById(0L) } returns analysis
    every { workerClient.analyze(any()) } throws NonRetryableImageAnalysisWorkerClientException("invalid image")
    every { analysisUsageService.commit(0L) } returns true
    every { webhookDeliveryService.createForAnalysis(analysis, WebhookEventType.ANALYSIS_FAILED) } returns 1

    val processedCount = service.processDueJobs(1)

    assertThat(processedCount).isEqualTo(1)
    assertThat(job.status).isEqualTo(AnalysisJobStatus.FAILED)
    assertThat(job.lastErrorCode).isEqualTo("WORKER_NON_RETRYABLE_FAILURE")
    assertThat(analysis.status).isEqualTo(AnalysisStatus.FAILED)
    verify { analysisUsageService.commit(0L) }
    verify { webhookDeliveryService.createForAnalysis(analysis, WebhookEventType.ANALYSIS_FAILED) }
}
```

- [x] **Step 6: Add unknown failure test**

Add:

```kotlin
@Test
fun `unknown worker failure is treated as retryable system failure`() {
    val job = job(availableAt = Instant.now(clock).minusSeconds(60))
    val analysis = analysis()
    every { analysisJobRepository.findDue(1, Instant.now(clock)) } returns listOf(job)
    every { analysisRepository.findById(0L) } returns analysis
    every { workerClient.analyze(any()) } throws IllegalStateException("unexpected")

    val processedCount = service.processDueJobs(1)

    assertThat(processedCount).isEqualTo(1)
    assertThat(job.status).isEqualTo(AnalysisJobStatus.AVAILABLE)
    assertThat(job.availableAt).isEqualTo(Instant.parse("2026-06-30T00:20:05Z"))
    assertThat(job.lastErrorCode).isEqualTo("WORKER_UNKNOWN_FAILURE")
    verify(exactly = 0) { analysisUsageService.commit(any()) }
    verify(exactly = 0) { analysisUsageService.release(any()) }
}
```

- [x] **Step 7: Update existing stale and missing analysis tests for worker mock**

In `stale due job expires analysis usage and creates expired webhook delivery`, add:

```kotlin
verify(exactly = 0) { workerClient.analyze(any()) }
```

In `missing analysis expires job`, add:

```kotlin
verify(exactly = 0) { workerClient.analyze(any()) }
```

- [x] **Step 8: Replace the helper method**

Replace the `job` helper with:

```kotlin
private fun job(
    availableAt: Instant,
    attempts: Int = 0,
): AnalysisJob = AnalysisJob(
    analysisId = 0L,
    status = AnalysisJobStatus.AVAILABLE,
    attempts = attempts,
    availableAt = availableAt,
)
```

- [x] **Step 9: Add imports**

Ensure the test imports include:

```kotlin
import com.realillust.analysis.application.dto.ImageAnalysisWorkerResponse
import com.realillust.analysis.infra.client.NonRetryableImageAnalysisWorkerClientException
import com.realillust.analysis.infra.client.RetryableImageAnalysisWorkerClientException
```

- [x] **Step 10: Run the focused test and verify it fails**

Run:

```bash
rtk ./gradlew test --tests 'com.realillust.analysis.application.AnalysisJobServiceTest'
```

Expected: compilation fails because `AnalysisJobProperties` does not have `maxAttempts`/`retryBackoffs`, `AnalysisJobService` does not accept `workerClient`, `ImageAnalysisWorkerRequest` does not expose `analysisId`/`organizationId`/`requestPayload`, and `ImageAnalysisWorkerResponse()` has no empty constructor.

### Task 2: Add Domain Transitions And Retry Properties

**Files:**
- Modify: `src/main/kotlin/com/realillust/analysis/domain/Analysis.kt`
- Modify: `src/main/kotlin/com/realillust/analysis/domain/AnalysisJob.kt`
- Modify: `src/main/kotlin/com/realillust/analysis/application/AnalysisJobProperties.kt`
- Modify: `src/main/resources/application.yml`

- [x] **Step 1: Add terminal methods to `Analysis`**

In `Analysis.kt`, add these methods below `markProcessing()`:

```kotlin
fun markSucceeded() {
    status = AnalysisStatus.SUCCEEDED
}

fun markFailed() {
    status = AnalysisStatus.FAILED
}
```

Keep the existing `markExpired()` method below them.

- [x] **Step 2: Add transition methods to `AnalysisJob`**

In `AnalysisJob.kt`, add these methods below `markProcessing(...)`:

```kotlin
fun markSucceeded() {
    status = AnalysisJobStatus.SUCCEEDED
    lockedAt = null
    lockedBy = null
    lastErrorCode = null
}

fun markAvailableForRetry(availableAt: Instant, errorCode: String) {
    status = AnalysisJobStatus.AVAILABLE
    this.availableAt = availableAt
    lockedAt = null
    lockedBy = null
    lastErrorCode = errorCode
}

fun markFailed(errorCode: String) {
    status = AnalysisJobStatus.FAILED
    lockedAt = null
    lockedBy = null
    lastErrorCode = errorCode
}
```

- [x] **Step 3: Clear locks in `markExpired`**

Update `markExpired` to clear lock fields:

```kotlin
fun markExpired(errorCode: String = "ANALYSIS_JOB_EXPIRED") {
    status = AnalysisJobStatus.EXPIRED
    lockedAt = null
    lockedBy = null
    lastErrorCode = errorCode
}
```

- [x] **Step 4: Extend `AnalysisJobProperties`**

Replace `AnalysisJobProperties.kt` with:

```kotlin
package com.realillust.analysis.application

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties(prefix = "analysis.job")
data class AnalysisJobProperties(
    val fixedDelay: Duration,
    val staleTimeout: Duration,
    val batchSize: Int,
    val maxAttempts: Int,
    val retryBackoffs: List<Duration>,
) {
    init {
        require(maxAttempts > 0) { "analysis.job.max-attempts must be positive." }
        require(retryBackoffs.isNotEmpty()) { "analysis.job.retry-backoffs must not be empty." }
    }

    fun backoffForAttempt(attempts: Int): Duration {
        val index = (attempts - 1).coerceAtLeast(0).coerceAtMost(retryBackoffs.lastIndex)
        return retryBackoffs[index]
    }
}
```

- [x] **Step 5: Add retry config defaults**

In `application.yml`, update `analysis.job`:

```yaml
  job:
    fixed-delay: 10s
    stale-timeout: 10m
    batch-size: 20
    max-attempts: 3
    retry-backoffs:
      - 5s
      - 15s
      - 45s
```

- [x] **Step 6: Run focused test and verify remaining failures**

Run:

```bash
rtk ./gradlew test --tests 'com.realillust.analysis.application.AnalysisJobServiceTest'
```

Expected: failures now point to worker DTO/service behavior, not missing `AnalysisJobProperties`.

### Task 3: Replace Temporary Worker DTO With Raw JSON Contract

**Files:**
- Modify: `src/main/kotlin/com/realillust/analysis/application/dto/ImageAnalysisWorkerRequest.kt`
- Modify: `src/main/kotlin/com/realillust/analysis/application/dto/ImageAnalysisWorkerResponse.kt`
- Modify: `src/main/kotlin/com/realillust/analysis/infra/client/ImageAnalysisWorkerHttpClient.kt`
- Modify: `src/main/kotlin/com/realillust/analysis/infra/client/ImageAnalysisWorkerRestClient.kt`

- [x] **Step 1: Replace worker request DTO**

Replace `ImageAnalysisWorkerRequest.kt` with:

```kotlin
package com.realillust.analysis.application.dto

import tools.jackson.databind.JsonNode

data class ImageAnalysisWorkerRequest(
    val analysisId: String,
    val organizationId: Long,
    val requestPayload: JsonNode,
)
```

- [x] **Step 2: Replace worker response DTO**

Replace `ImageAnalysisWorkerResponse.kt` with:

```kotlin
package com.realillust.analysis.application.dto

data class ImageAnalysisWorkerResponse(val accepted: Boolean = true)
```

- [x] **Step 3: Change HTTP interface to JSON POST**

Replace `ImageAnalysisWorkerHttpClient.kt` with:

```kotlin
package com.realillust.analysis.infra.client

import com.realillust.analysis.application.dto.ImageAnalysisWorkerRequest
import com.realillust.analysis.application.dto.ImageAnalysisWorkerResponse
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.service.annotation.HttpExchange
import org.springframework.web.service.annotation.PostExchange

@HttpExchange
interface ImageAnalysisWorkerHttpClient {

    @PostExchange(
        url = "/analyses",
        contentType = MediaType.APPLICATION_JSON_VALUE,
        accept = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun analyze(@RequestBody request: ImageAnalysisWorkerRequest): ImageAnalysisWorkerResponse
}
```

- [x] **Step 4: Update REST client adapter**

Replace the body of `ImageAnalysisWorkerRestClient.analyze` with:

```kotlin
override fun analyze(request: ImageAnalysisWorkerRequest): ImageAnalysisWorkerResponse {
    val startedAt = System.nanoTime()
    val response = httpClient.analyze(request)
    val durationMs = (System.nanoTime() - startedAt).toDuration(DurationUnit.NANOSECONDS).inWholeMilliseconds
    log.info("image_analysis_worker_completed analysisId={} durationMs={}", request.analysisId, durationMs)
    return response
}
```

- [x] **Step 5: Run compile**

Run:

```bash
rtk ./gradlew compileKotlin
```

Expected: compile still fails until `AnalysisJobService` constructor and worker call are implemented.

### Task 4: Implement Analysis Job Dispatch Lifecycle

**Files:**
- Modify: `src/main/kotlin/com/realillust/analysis/application/AnalysisJobService.kt`

- [x] **Step 1: Add imports**

Add:

```kotlin
import com.realillust.analysis.application.dto.ImageAnalysisWorkerRequest
import com.realillust.analysis.infra.client.NonRetryableImageAnalysisWorkerClientException
import com.realillust.analysis.infra.client.RetryableImageAnalysisWorkerClientException
```

- [x] **Step 2: Inject worker client**

Update the constructor:

```kotlin
class AnalysisJobService(
    private val analysisJobRepository: AnalysisJobRepository,
    private val analysisRepository: AnalysisRepository,
    private val analysisUsageService: AnalysisUsageService,
    private val webhookDeliveryService: WebhookDeliveryService,
    private val workerClient: ImageAnalysisWorkerClient,
    private val properties: AnalysisJobProperties,
    private val clock: Clock,
)
```

- [x] **Step 3: Replace `processDueJobs` implementation**

Remove `@Transactional` from `processDueJobs`. Replace the method with:

```kotlin
fun processDueJobs(limit: Int): Int {
    val now = Instant.now(clock)
    return analysisJobRepository.findDue(limit, now).onEach { processJob(it, now) }.size
}
```

- [x] **Step 4: Add `processJob`**

Add this private method below `processDueJobs`:

```kotlin
private fun processJob(job: AnalysisJob, now: Instant) {
    val analysis = analysisRepository.findById(job.analysisId)
    if (analysis == null) {
        job.markExpired("ANALYSIS_NOT_FOUND")
        analysisJobRepository.save(job)
        return
    }

    if (isStale(job, now)) {
        expireJob(job, analysis)
        return
    }

    analysis.markQueued()
    analysis.markProcessing()
    job.markProcessing(now, WORKER_ID)
    analysisRepository.save(analysis)
    analysisJobRepository.save(job)

    val request = ImageAnalysisWorkerRequest(
        analysisId = analysis.publicId.toString(),
        organizationId = analysis.organizationId,
        requestPayload = analysis.requestPayload,
    )

    try {
        workerClient.analyze(request)
        completeSuccess(job, analysis)
    } catch (exception: NonRetryableImageAnalysisWorkerClientException) {
        completeNonRetryableFailure(job, analysis)
    } catch (exception: RetryableImageAnalysisWorkerClientException) {
        handleRetryableFailure(job, analysis, "WORKER_RETRYABLE_FAILURE")
    } catch (exception: RuntimeException) {
        handleRetryableFailure(job, analysis, "WORKER_UNKNOWN_FAILURE")
    }
}
```

- [x] **Step 5: Add lifecycle helper methods**

Add these private methods below `processJob`:

```kotlin
private fun isStale(job: AnalysisJob, now: Instant): Boolean {
    val staleCutoff = now.minus(properties.staleTimeout)
    return !job.availableAt.isAfter(staleCutoff)
}

private fun completeSuccess(job: AnalysisJob, analysis: Analysis) {
    analysis.markSucceeded()
    job.markSucceeded()
    analysisRepository.save(analysis)
    analysisJobRepository.save(job)
    analysisUsageService.commit(analysis.id)
    webhookDeliveryService.createForAnalysis(analysis, WebhookEventType.ANALYSIS_SUCCEEDED)
}

private fun completeNonRetryableFailure(job: AnalysisJob, analysis: Analysis) {
    analysis.markFailed()
    job.markFailed("WORKER_NON_RETRYABLE_FAILURE")
    analysisRepository.save(analysis)
    analysisJobRepository.save(job)
    analysisUsageService.commit(analysis.id)
    webhookDeliveryService.createForAnalysis(analysis, WebhookEventType.ANALYSIS_FAILED)
}

private fun handleRetryableFailure(job: AnalysisJob, analysis: Analysis, errorCode: String) {
    if (job.attempts >= properties.maxAttempts) {
        analysis.markFailed()
        job.markFailed(errorCode)
        analysisRepository.save(analysis)
        analysisJobRepository.save(job)
        analysisUsageService.release(analysis.id)
        webhookDeliveryService.createForAnalysis(analysis, WebhookEventType.ANALYSIS_FAILED)
        return
    }

    val nextAvailableAt = Instant.now(clock).plus(properties.backoffForAttempt(job.attempts))
    job.markAvailableForRetry(nextAvailableAt, errorCode)
    analysisJobRepository.save(job)
}

private fun expireJob(job: AnalysisJob, analysis: Analysis) {
    analysis.markExpired()
    job.markExpired()
    analysisRepository.save(analysis)
    analysisJobRepository.save(job)
    analysisUsageService.expire(analysis.id)
    webhookDeliveryService.createForAnalysis(analysis, WebhookEventType.ANALYSIS_EXPIRED)
}
```

- [x] **Step 6: Save processing and missing-analysis state**

In `processJob`, after marking a missing-analysis job expired, save it:

```kotlin
job.markExpired("ANALYSIS_NOT_FOUND")
analysisJobRepository.save(job)
return
```

After `job.markProcessing(now, WORKER_ID)`, save processing state before calling the worker:

```kotlin
analysisRepository.save(analysis)
analysisJobRepository.save(job)
```

- [x] **Step 7: Remove broad transaction and stale cutoff local from old code**

The old `val staleCutoff = now.minus(properties.staleTimeout)` inside `processDueJobs` should no longer exist.

The import below should also be removed because `processDueJobs` no longer holds a transaction across the external worker call:

```kotlin
import org.springframework.transaction.annotation.Transactional
```

- [x] **Step 8: Run focused test**

Run:

```bash
rtk ./gradlew test --tests 'com.realillust.analysis.application.AnalysisJobServiceTest'
```

Expected: all `AnalysisJobServiceTest` tests pass.

### Task 5: Compile And Fix Constructor Call Sites

**Files:**
- Modify test files that manually construct `AnalysisJobProperties` or `AnalysisJobService`.

- [x] **Step 1: Search for constructor call sites**

Run:

```bash
rtk rg -n "AnalysisJobProperties\\(|AnalysisJobService\\(" src/test src/main
```

Expected: at least `AnalysisJobServiceTest` and Spring-managed constructor locations.

- [x] **Step 2: Update any remaining test `AnalysisJobProperties` constructors**

Any manual test constructor must use:

```kotlin
AnalysisJobProperties(
    fixedDelay = Duration.ofSeconds(10),
    staleTimeout = Duration.ofMinutes(10),
    batchSize = 20,
    maxAttempts = 3,
    retryBackoffs = listOf(Duration.ofSeconds(5), Duration.ofSeconds(15), Duration.ofSeconds(45)),
)
```

- [x] **Step 3: Run compile**

Run:

```bash
rtk ./gradlew compileKotlin compileTestKotlin
```

Expected: compilation succeeds. If a test fixture lacks `ImageAnalysisWorkerClient`, add a MockK `workerClient` and pass it before `properties`.

### Task 6: Run Analysis And Webhook Test Suite

**Files:**
- No planned source changes. Fix only failures caused by this feature.

- [x] **Step 1: Run analysis and webhook tests**

Run:

```bash
rtk ./gradlew test --tests 'com.realillust.analysis.*' --tests 'com.realillust.webhook.*'
```

Expected: all selected tests pass.

- [x] **Step 2: Fix any behavior mismatches**

If `AnalysisE2eTest` fails because config binding needs retry properties, confirm `application.yml` has:

```yaml
analysis:
  job:
    max-attempts: 3
    retry-backoffs:
      - 5s
      - 15s
      - 45s
```

If webhook assertions fail, confirm `WebhookEventType` already contains:

```kotlin
ANALYSIS_SUCCEEDED("analysis.succeeded"),
ANALYSIS_FAILED("analysis.failed"),
ANALYSIS_EXPIRED("analysis.expired"),
```

- [x] **Step 3: Commit implementation**

Run:

```bash
rtk git add src/main src/test src/main/resources/application.yml
rtk git commit -m "feat: dispatch analysis jobs to worker"
```

Expected: commit succeeds.

### Task 7: Final Verification And PR

**Files:**
- Modify: `docs/superpowers/plans/2026-06-30-analysis-worker-dispatch-lifecycle.md`

- [x] **Step 1: Mark completed plan checkboxes**

As tasks finish, change completed checkboxes from:

```markdown
- [ ] **Step N: ...
```

to:

```markdown
- [x] **Step N: ...
```

- [x] **Step 2: Run Spotless**

Run:

```bash
rtk ./gradlew spotlessCheck
```

Expected: pass.

- [x] **Step 3: Run full build**

Run:

```bash
rtk ./gradlew build
```

Expected: pass.

- [x] **Step 4: Commit plan checkbox updates if needed**

Run:

```bash
rtk git add docs/superpowers/plans/2026-06-30-analysis-worker-dispatch-lifecycle.md
rtk git commit -m "docs: complete analysis worker dispatch plan"
```

Expected: commit succeeds if the plan file changed.

- [x] **Step 5: Push branch**

Run:

```bash
rtk git push -u origin feat/28/analysis-worker-dispatch-lifecycle
```

Expected: branch is pushed.

- [x] **Step 6: Open PR to `dev`**

Use this PR title:

```text
feat: add analysis worker dispatch lifecycle
```

Use this PR body:

````markdown
## Summary
- Dispatch due analysis jobs through `ImageAnalysisWorkerClient`.
- Close success, retry, exhausted retry, non-retryable failure, and stale expiration lifecycle paths.
- Keep public analysis request and worker result contracts temporary.

## Implementation Flow

```mermaid
flowchart TD
    A["analysis job AVAILABLE"] --> B["scheduler picks due job"]
    B --> C["mark PROCESSING and increment attempts"]
    C --> D["call ImageAnalysisWorkerClient"]
    D --> E{"worker outcome"}
    E -->|"success"| F["analysis/job SUCCEEDED<br/>usage COMMITTED<br/>analysis.succeeded webhook"]
    E -->|"retryable + attempts remain"| G["job AVAILABLE later<br/>usage stays RESERVED"]
    E -->|"retryable exhausted"| H["analysis/job FAILED<br/>usage RELEASED<br/>analysis.failed webhook"]
    E -->|"non-retryable"| I["analysis/job FAILED<br/>usage COMMITTED<br/>analysis.failed webhook"]
    B -->|"stale"| J["analysis/job EXPIRED<br/>usage EXPIRED<br/>analysis.expired webhook"]
```

## Temporary Contract Boundary

```mermaid
flowchart LR
    API["/v1/analyses raw requestPayload"] --> DB["analyses.request_payload"]
    DB --> WorkerReq["temporary ImageAnalysisWorkerRequest"]
    WorkerReq --> Worker["ImageAnalysisWorkerClient"]
    Worker --> Signal["success or exception only"]
    Signal --> Lifecycle["status + usage + webhook"]
```

## Verification
- [ ] `rtk ./gradlew spotlessCheck`
- [ ] `rtk ./gradlew test --tests 'com.realillust.analysis.*' --tests 'com.realillust.webhook.*'`
- [ ] `rtk ./gradlew build`

Closes #28
````

- [x] **Step 7: Merge after review**

After PR checks pass and the user approves:

```bash
rtk gh pr merge --squash --delete-branch
rtk git switch dev
rtk git pull --ff-only origin dev
```

Expected: PR is merged into `dev`, local `dev` is up to date, and working tree is clean.

## Self-Review Notes

- Spec coverage: Covers worker dispatch, temporary raw worker request, success, retry, exhausted retry, non-retryable failure, stale expiration, usage finalization, webhook creation, retry config, tests, PR Mermaid diagrams.
- Placeholder scan: No `TBD`, `TODO`, or undefined "fill in" steps remain.
- Type consistency: The plan consistently uses `ImageAnalysisWorkerRequest(analysisId, organizationId, requestPayload)`, `ImageAnalysisWorkerResponse(accepted = true)`, `AnalysisJobProperties(maxAttempts, retryBackoffs)`, and the existing `WebhookEventType` values.
