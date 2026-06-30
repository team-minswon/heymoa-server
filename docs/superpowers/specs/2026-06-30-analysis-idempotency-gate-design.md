# Analysis Idempotency Gate Design

작성일: 2026-06-30

## Purpose

이번 작업은 `POST /v1/analyses`에 optional `Idempotency-Key` 처리를 추가해 같은 클라이언트 재시도가 중복 analysis, usage reservation, analysis job을 만들지 않도록 한다.

중요한 전제는 public analysis request schema가 아직 확정되지 않았다는 점이다. 이번 이슈는 request payload를 계속 raw JSON으로 유지하고, 멱등성 판단은 payload의 canonical hash와 idempotency key만으로 처리한다.

## Issue And Branch

- Issue: #30
- Branch: `feat/30/analysis-idempotency-gate`
- Base: `dev`
- Target PR branch: `dev`

```mermaid
flowchart LR
    Dev["dev"] --> Branch["feat/30/analysis-idempotency-gate"]
    Branch --> Spec["spec"]
    Spec --> Plan["plan"]
    Plan --> Impl["idempotency gate"]
    Impl --> PR["PR to dev"]
```

## Scope

Included:

- Accept `Idempotency-Key` as an optional header on `POST /v1/analyses`.
- Keep requests without `Idempotency-Key` on the current create-new path.
- Add persistent idempotency storage for analysis creation.
- Scope idempotency uniqueness to `(organization_id, api_key_id, idempotency_key)`.
- Store a canonical request hash for conflict detection.
- Store the successful `202 Accepted` receipt response for replay.
- Replay the same response for the same key and same request body after completion.
- Return `409 IDEMPOTENCY_CONFLICT` for the same key with a different body.
- Return `409 IDEMPOTENCY_IN_PROGRESS` when a duplicate same-body request arrives while the first request is still processing.
- Ensure replay does not run rate limit, quota reserve, analysis creation, usage reservation creation, or job creation again.
- Add focused application, persistence, concurrency, and E2E tests.

Excluded:

- Making `Idempotency-Key` required.
- Finalizing the public analysis request schema.
- Caching arbitrary failed responses.
- Idempotency cleanup scheduler.
- Webhook delivery idempotency.
- Worker result schema or result persistence.
- Billing or paid plan behavior.

## Public API Behavior

`Idempotency-Key` is optional.

Without the header:

- `POST /v1/analyses` behaves as it does today.
- Every valid request attempts a new admission and creates a new analysis.

With the header:

- The first valid request creates an idempotency record in `PROCESSING`.
- On successful analysis receipt creation, the record becomes `COMPLETED` and stores the `202 Accepted` response payload.
- A later request with the same organization, API key, idempotency key, and request hash receives the stored response.
- A later request with the same organization, API key, idempotency key, and different request hash receives `409 IDEMPOTENCY_CONFLICT`.
- A concurrent duplicate while the first request is still `PROCESSING` receives `409 IDEMPOTENCY_IN_PROGRESS`.

## Data Model

Add `analysis_idempotency_keys`.

Columns:

- `id`
- `organization_id`
- `api_key_id`
- `idempotency_key`
- `request_hash`
- `status`
- `analysis_id`
- `response_status_code`
- `response_payload`
- `created_at`
- `updated_at`

Constraints and indexes:

- Unique `(organization_id, api_key_id, idempotency_key)`.
- `organization_id` references `organizations(id)`.
- `api_key_id` references `api_keys(id)`.
- `analysis_id` references `analyses(id)` and remains nullable while processing.

Status values:

- `PROCESSING`: the first request owns the key and is still creating the analysis receipt.
- `COMPLETED`: the analysis receipt was created and the success response can be replayed.

No `FAILED` status is added in this issue. If the transaction fails before completion, the idempotency row rolls back with the analysis admission transaction and a later retry can try again.

## Request Hash

Hashing uses canonical JSON serialization of the request payload plus SHA-256.

The hash exists only to decide whether a repeated idempotency key is being reused for the same logical request. It does not define the public analysis schema and should remain independent of future `imageUrl`, upload ID, media metadata, or analysis-type fields.

## Admission Flow

```mermaid
flowchart TD
    A["POST /v1/analyses"] --> B["API key authentication"]
    B --> C{"Idempotency-Key present?"}
    C -->|No| D["rate limit"]
    C -->|Yes| E["compute request hash"]
    E --> F["try insert PROCESSING idempotency row"]
    F -->|inserted| D
    F -->|existing row| G{"request hash matches?"}
    G -->|No| H["409 IDEMPOTENCY_CONFLICT"]
    G -->|Yes| I{"status"}
    I -->|COMPLETED| J["replay stored 202 response"]
    I -->|PROCESSING| K["409 IDEMPOTENCY_IN_PROGRESS"]
    D --> L["quota reserve"]
    L --> M["analysis create"]
    M --> N["usage reservation create"]
    N --> O["analysis job create"]
    O --> P{"idempotency row?"}
    P -->|No| Q["202 Accepted"]
    P -->|Yes| R["mark COMPLETED with response"]
    R --> Q
```

The idempotency gate must sit before rate limit and quota. A completed replay should not consume rate limit capacity or quota because it is not a new analysis request.

## Concurrency Policy

Database uniqueness is the concurrency boundary.

```mermaid
sequenceDiagram
    participant A as "Request A"
    participant B as "Request B"
    participant DB as "Database"
    participant S as "AnalysisReceiptService"

    A->>DB: "insert idempotency row"
    DB-->>A: "success"
    B->>DB: "insert same organization/api key/key"
    DB-->>B: "unique conflict"
    B->>DB: "read existing row"
    DB-->>B: "PROCESSING + same hash"
    B-->>S: "IDEMPOTENCY_IN_PROGRESS"
    A->>S: "create analysis, usage, job"
    A->>DB: "mark idempotency row COMPLETED"
```

The duplicate request does not wait for the first request. This keeps the server behavior simple and avoids request thread blocking. Clients can retry the same key after a short delay; once the first request is complete, the same request will replay the stored response.

## Error Mapping

Add analysis error types:

- `IDEMPOTENCY_CONFLICT`: HTTP `409 Conflict`.
- `IDEMPOTENCY_IN_PROGRESS`: HTTP `409 Conflict`.

Both errors should use the existing `AppResponse.error(...)` envelope.

## Component Changes

### AnalysisV1Controller

Read optional `Idempotency-Key` and pass it into `CreateAnalysisReceiptCommand`.

### CreateAnalysisReceiptCommand And AnalysisAdmissionContext

Carry `idempotencyKey: String?`.

The idempotency key is request metadata, not part of `requestPayload`.

### IdempotencyGate

Replace the no-op contract with a persistent gate that can return one of these outcomes:

- no key present, proceed normally
- new key claimed, proceed and complete later
- existing completed key, replay response
- existing same-body processing key, throw in-progress
- existing different-body key, throw conflict

The exact Kotlin shape can be chosen in the implementation plan, but the service boundary should keep controller logic thin.

### AnalysisReceiptService

Own the high-level create-or-replay flow:

1. Build the admission context.
2. Ask idempotency gate whether to proceed or replay.
3. If replay, return the stored `AnalysisReceiptResult`.
4. If proceed, run the existing admission flow.
5. After successful analysis/job creation, mark the idempotency record as completed with the response payload.

### Persistence

Add a domain entity and repository adapter following existing analysis repository patterns:

- application repository port
- JPA repository
- repository implementation

The insert-or-read behavior must be backed by database uniqueness, not in-memory locks.

## Testing

Required tests:

- No `Idempotency-Key` creates a new analysis on each request.
- Same key and same body returns the same `analysisId`.
- Same key replay does not create additional analysis rows.
- Same key replay does not create additional job rows.
- Same key replay does not create additional usage reservation rows.
- Same key replay does not reserve quota again.
- Same key and different body returns `409 IDEMPOTENCY_CONFLICT`.
- Duplicate same-key same-body request while the first row is `PROCESSING` returns `409 IDEMPOTENCY_IN_PROGRESS`.
- Concurrent same-key same-body requests cannot create more than one analysis.

Concurrency coverage should use the real database and the unique constraint. Unit-only locking tests are not sufficient.

## Risks And Follow-Ups

Risks:

- Canonical JSON serialization must be stable enough that semantically identical JSON object field order does not create different hashes.
- Stale `PROCESSING` rows can block a key if a failure happens outside the transaction boundary in the future.

Follow-ups:

- Add cleanup or expiry for old idempotency records.
- Decide whether selected failed responses should be cached.
- Document client retry guidance in public API docs.
- Extend idempotency semantics if batch analysis, upload IDs, or richer request contracts are introduced.
