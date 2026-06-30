# Analysis Worker Dispatch Lifecycle Design

작성일: 2026-06-30

## Purpose

이번 작업은 analysis admission 이후 멈춰 있던 비동기 job lifecycle을 한 단계 더 닫는다. `AnalysisJobScheduler`는 due job을 선택하고 `ImageAnalysisWorkerClient`를 호출하며, 호출 결과에 따라 analysis/job 상태, usage reservation, webhook delivery를 일관되게 반영한다.

중요한 전제는 public analysis request schema와 worker result contract가 아직 확정되지 않았다는 점이다. 이번 이슈는 그 계약을 굳히지 않는다. worker request는 기존 `analyses.request_payload`의 raw JSON을 넘기는 임시 껍데기로 유지하고, worker result는 DB에 저장하지 않는다.

## Issue And Branch

- Issue: #28
- Branch: `feat/28/analysis-worker-dispatch-lifecycle`
- Base: `dev`
- Target PR branch: `dev`

```mermaid
flowchart LR
    Dev["dev"] --> Branch["feat/28/analysis-worker-dispatch-lifecycle"]
    Branch --> Spec["spec"]
    Spec --> Plan["plan"]
    Plan --> Impl["worker dispatch lifecycle"]
    Impl --> PR["PR to dev"]
```

## Scope

Included:

- Connect due analysis jobs to `ImageAnalysisWorkerClient`.
- Keep worker request payload temporary and raw JSON based.
- Mark successful jobs as `SUCCEEDED`.
- Commit usage on worker success.
- Create `analysis.succeeded` webhook deliveries on worker success.
- Reschedule retryable failures while attempts remain.
- Mark exhausted retryable failures as `FAILED`.
- Release usage for exhausted retryable/system failures.
- Mark non-retryable failures as `FAILED`.
- Commit usage for non-retryable/user-request failures.
- Create `analysis.failed` webhook deliveries for terminal failures.
- Preserve stale expiration behavior with usage expiration and `analysis.expired` webhook.
- Configure retry attempts and backoff through application properties.
- Add focused lifecycle tests.

Excluded:

- Public `/v1/analyses` request schema finalization.
- Worker result schema finalization.
- Worker result persistence.
- Multipart upload.
- S3 or object storage.
- Billing or paid plan behavior.
- Idempotency key storage or replay.
- Production retry tuning.

## Lifecycle

```mermaid
stateDiagram-v2
    [*] --> AVAILABLE: "analysis accepted"
    AVAILABLE --> PROCESSING: "scheduler locks job"
    PROCESSING --> SUCCEEDED: "worker success"
    PROCESSING --> AVAILABLE: "retryable failure and attempts remain"
    PROCESSING --> FAILED: "non-retryable failure"
    PROCESSING --> FAILED: "retryable failure and attempts exhausted"
    AVAILABLE --> EXPIRED: "stale before dispatch"
    PROCESSING --> EXPIRED: "stale after lock timeout"
```

## Data Flow

`AnalysisJobService` remains the orchestration boundary. It should avoid holding a broad database transaction while calling the external worker. Job selection and state persistence should be short transactional operations; the worker call should happen outside those transactions.

```mermaid
sequenceDiagram
    participant Scheduler
    participant JobService
    participant DB
    participant Worker
    participant Usage
    participant Webhook

    Scheduler->>JobService: "processDueJobs(limit)"
    JobService->>DB: "find due AVAILABLE jobs"
    JobService->>DB: "mark PROCESSING, attempts + 1"
    JobService->>Worker: "analyze(raw requestPayload)"
    alt success
        JobService->>DB: "analysis/job SUCCEEDED"
        JobService->>Usage: "commit reservation"
        JobService->>Webhook: "create analysis.succeeded"
    else retryable failure with attempts remaining
        JobService->>DB: "job AVAILABLE at next backoff"
    else terminal retryable failure
        JobService->>DB: "analysis/job FAILED"
        JobService->>Usage: "release reservation"
        JobService->>Webhook: "create analysis.failed"
    else non-retryable failure
        JobService->>DB: "analysis/job FAILED"
        JobService->>Usage: "commit reservation"
        JobService->>Webhook: "create analysis.failed"
    end
```

## Temporary Worker Contract

The worker request remains intentionally temporary:

- Include `analysisId`.
- Include `organizationId`.
- Include raw `requestPayload: JsonNode`.

The server must not infer a permanent public request schema from this structure. If the public API later standardizes `imageUrl`, upload IDs, content type, metadata, or multiple analysis targets, this worker request can be replaced without changing the job lifecycle semantics.

The worker response is only a success/failure signal in this issue. Any detailed model output, score, media classification, adult content result, local detection box, or explanation text remains out of scope.

## Failure And Usage Policy

Failure classification drives usage finalization:

- Success: `COMMITTED`.
- Retryable/system failure while attempts remain: keep `RESERVED`.
- Retryable/system failure after attempts are exhausted: `RELEASED`.
- Non-retryable/user-request failure: `COMMITTED`.
- Stale expiration: `EXPIRED`.

Examples of retryable/system failure:

- `RetryableImageAnalysisWorkerClientException`.
- Worker timeout.
- Worker 5xx.
- Unknown runtime exception during dispatch.

Examples of non-retryable/user-request failure:

- `NonRetryableImageAnalysisWorkerClientException`.
- Worker 4xx caused by request contract or invalid input.

This policy avoids charging customers for system-side failures while still letting invalid or unsupported user requests consume quota when the worker deterministically rejects them.

## Retry Policy

Retry behavior is configuration based.

Development defaults:

- `maxAttempts`: `3`
- `retryBackoffs`: `5s`, `15s`, `45s`

Production values are intentionally deferred. The property shape should allow later tuning without code changes.

When a retryable failure occurs:

- If attempts remain, the job returns to `AVAILABLE`.
- `availableAt` is moved to `now + configuredBackoff`.
- `lastErrorCode` records a stable classification.
- Usage stays `RESERVED`.

When attempts are exhausted:

- The job becomes `FAILED`.
- The analysis becomes `FAILED`.
- Usage is `RELEASED`.
- `analysis.failed` webhook delivery is created.

## Component Changes

### AnalysisJobService

Extend `processDueJobs(limit)` from status marking to full lifecycle processing.

Responsibilities:

- Find due jobs.
- Expire stale jobs before dispatch.
- Mark dispatchable jobs as `PROCESSING`.
- Build a temporary worker request from the analysis record.
- Call `ImageAnalysisWorkerClient`.
- Apply success, retry, or terminal failure effects.

The worker call should not be wrapped in the same broad transaction that finds and iterates over due jobs.

### Domain Models

`Analysis` needs explicit terminal transition methods:

- `markSucceeded()`
- `markFailed()`

`AnalysisJob` needs lifecycle helpers:

- `markSucceeded()`
- `markFailed(errorCode)`
- `markAvailableForRetry(availableAt, errorCode)`

If `AnalysisJobStatus` is missing terminal states, add `SUCCEEDED` and `FAILED`.

### Worker DTO

Replace the current temporary `Resource` based request with a raw JSON temporary request:

- `analysisId: String`
- `organizationId: Long`
- `requestPayload: JsonNode`

Keep the DTO name generic enough for later replacement. Do not model permanent public request fields in this issue.

### Webhook

Use the existing webhook delivery creation boundary. Add or use event types:

- `analysis.succeeded`
- `analysis.failed`
- existing `analysis.expired`

Webhook delivery retry semantics remain unchanged.

## API Behavior

The public admission flow remains unchanged:

```mermaid
flowchart TD
    A["POST /v1/analyses"] --> B["API key auth"]
    B --> C["rate limit"]
    C --> D["quota reserve"]
    D --> E["analysis created"]
    E --> F["job AVAILABLE"]
    F --> G["202 Accepted"]
```

`GET /v1/analyses/{analysisId}` continues to expose status. This issue does not add result fields.

## Testing

Add or update application-level tests for:

- Worker success marks analysis/job `SUCCEEDED`.
- Worker success commits usage.
- Worker success creates `analysis.succeeded` delivery.
- Retryable failure with attempts remaining reschedules the job and keeps usage `RESERVED`.
- Retryable failure after attempts are exhausted marks `FAILED`, releases usage, and creates `analysis.failed`.
- Non-retryable failure marks `FAILED`, commits usage, and creates `analysis.failed`.
- Unknown dispatch failure follows retryable/system behavior.
- Stale expiration still marks `EXPIRED`, expires usage, and creates `analysis.expired`.

Minimum verification:

```bash
./gradlew spotlessCheck
./gradlew test --tests 'com.realillust.analysis.*' --tests 'com.realillust.webhook.*'
./gradlew build
```

## PR Requirements

The PR should close issue #28 and include implementation-focused Mermaid diagrams. The diagrams should show lifecycle behavior, not only the GitHub process.

Expected PR visual:

```mermaid
flowchart TD
    A["analysis job AVAILABLE"] --> B["scheduler dispatch"]
    B --> C["worker call"]
    C --> D{"result"}
    D -->|"success"| E["SUCCEEDED + usage COMMITTED + succeeded webhook"]
    D -->|"retryable, attempts remain"| F["AVAILABLE later + usage RESERVED"]
    D -->|"retryable exhausted"| G["FAILED + usage RELEASED + failed webhook"]
    D -->|"non-retryable"| H["FAILED + usage COMMITTED + failed webhook"]
    B -->|"stale"| I["EXPIRED + usage EXPIRED + expired webhook"]
```
