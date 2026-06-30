# Analysis Admission And Async Scaffold Design

작성일: 2026-06-30

## 목적

이번 작업은 기존 `inspection` scaffold를 `analysis` 용어로 정리하고, 외부 개발자용 analysis API의 Phase 1 admission 및 비동기 처리 골격을 만든다.

운영 환경이 아니므로 이번 이슈에서는 큰 용어 변경과 DB migration 변경을 감수한다. 앞으로의 public API, webhook event, usage, scheduler 구현은 모두 `analysis` 기준으로 확장한다.

## Issue / PR Flow

```mermaid
flowchart TD
    A["Issue #26<br/>analysis admission async scaffold"] --> B["Feature branch<br/>feat/26/analysis-admission-async-scaffold"]
    B --> C["Spec<br/>analysis naming and scope"]
    C --> D["Plan<br/>step-by-step implementation"]
    D --> E["Implementation<br/>rename + rate limit + quota + webhook"]
    E --> F["PR<br/>target dev"]
    F --> G["Review / CI"]
    G --> H["Merge to dev"]
```

## Naming Decisions

Public API resource:

```text
/v1/analyses
```

Domain naming:

```text
Analysis
AnalysisJob
AnalysisUsageReservation
AnalysisStatus
```

Package naming:

```text
com.realillust.analysis
com.realillust.webhook
```

Public ID:

```text
UUID string
```

The public ID does not use a short prefix such as `ana_`. Internal bigint IDs remain private and must not be exposed by public APIs.

## Scope

### Included

- Rename existing `inspection` scaffold to `analysis`.
- Replace public `POST /v1/inspections` with `POST /v1/analyses`.
- Add `GET /v1/analyses/{analysisId}` for status lookup.
- Keep API key authentication for public analysis APIs.
- Implement Caffeine-based rate limiting.
- Implement monthly FREE quota reservation.
- Add analysis job/status scaffold.
- Add organization-owned webhook endpoint CRUD.
- Add webhook delivery persistence and scheduler.
- Add usage cleanup scheduler.
- Add focused tests for admission, quota, rate limit, webhook, and scheduler behavior.

### Excluded

- Idempotency key storage or conflict handling.
- Real worker dispatch.
- Worker callback or result parsing.
- Request-specific callback URLs.
- API key-specific webhook endpoint ownership.
- Webhook signature generation or verification.
- Billing or paid plan support.
- Multipart upload or typed analysis request contract.

## Public Analysis API

Create analysis:

```http
POST /v1/analyses
Authorization: Bearer sk_live_...
Content-Type: application/json
```

Request body:

```json
{
  "any": "json object"
}
```

Response:

```http
HTTP/1.1 202 Accepted
Content-Type: application/json
```

```json
{
  "success": true,
  "data": {
    "analysisId": "018f7c2e-7d8a-7b91-a3e2-3b5a5c7a91aa",
    "status": "RECEIVED"
  },
  "error": null
}
```

Status lookup:

```http
GET /v1/analyses/{analysisId}
Authorization: Bearer sk_live_...
```

The lookup must be scoped to the authenticated API key organization. An API key from another organization cannot read the analysis.

## Admission Flow

Idempotency is intentionally excluded from this issue.

```mermaid
flowchart TD
    A["POST /v1/analyses"] --> B["API key auth"]
    B --> C["Rate limit<br/>10 rps and 600 / 10m"]
    C --> D["Quota reserve<br/>FREE 100/month"]
    D --> E["Analysis create<br/>RECEIVED"]
    E --> F["Analysis job create"]
    F --> G["202 Accepted"]
```

Application order:

```text
API key authentication
-> rate limit check
-> quota reserve
-> analysis creation
-> analysis job creation
```

## Rate Limit

Rate limit uses Caffeine as an in-memory fixed-window counter.

Rules:

```text
Subject: apiKeyId
Scope: POST /v1/analyses
Rule 1: 10 requests / second
Rule 2: 600 requests / 10 minutes
```

Both rules must pass. If either rule is exceeded, the API returns `429 RATE_LIMIT_EXCEEDED`.

Caffeine is a good fit for this phase because the service is not in production and does not require distributed counters yet. The implementation should stay behind `RateLimitGate` so a future Redis-backed limiter can replace it without changing the controller or receipt service.

Known limitations:

- Counters reset on server restart.
- Multiple server instances do not share counters.
- Fixed windows allow boundary bursts.

Resilience4j is not used for this public API rate limit. Its rate limiter is more appropriate for protecting method calls or outbound dependencies, while this use case needs dynamic API-key-scoped counters and two windows.

## Quota

FREE plan monthly quota:

```text
100 analyses / month
```

Quota counts both committed and reserved usage.

```text
available = monthlyLimit - committedUnits - reservedUnits
```

On successful admission, the service creates one `RESERVED` usage reservation. The unit count is `1`.

Usage reservation status:

```mermaid
stateDiagram-v2
    [*] --> RESERVED: POST accepted
    RESERVED --> COMMITTED: analysis SUCCEEDED
    RESERVED --> RELEASED: analysis FAILED/CANCELED
    RESERVED --> EXPIRED: analysis EXPIRED or reservation timeout
```

This issue does not implement real worker success. `COMMITTED` is still modeled and tested at the application-service level so the worker integration can call it later.

## Analysis Status And Job Scaffold

Analysis status:

```text
RECEIVED
QUEUED
PROCESSING
SUCCEEDED
FAILED
CANCELED
EXPIRED
```

This issue mainly uses `RECEIVED`, `QUEUED`, `PROCESSING`, and `EXPIRED`.

```mermaid
stateDiagram-v2
    [*] --> RECEIVED: POST /v1/analyses
    RECEIVED --> QUEUED: job scheduler picks up
    QUEUED --> PROCESSING: job scaffold starts
    PROCESSING --> EXPIRED: timeout
    RECEIVED --> EXPIRED: stale cleanup
    EXPIRED --> [*]
```

`AnalysisJobScheduler` does not call the real worker in this issue. It exists to establish the job ownership, lock, attempt, timeout, and status boundaries.

## Webhook Ownership

Webhook endpoint is an organization setting.

```text
Organization
-> WebhookEndpoint
-> WebhookDelivery
```

API key is the public API credential and tracking subject, not the webhook endpoint owner. Delivery rows are created from `analysis.organizationId` and the organization's enabled webhook endpoints.

Request-specific `callbackUrl` and API-key-owned webhooks are excluded from this issue.

## Webhook API

Webhook endpoints use JWT user authentication and organization membership authorization.

```http
POST /v1/organizations/{organizationId}/webhooks
GET /v1/organizations/{organizationId}/webhooks
GET /v1/organizations/{organizationId}/webhooks/{webhookId}
PATCH /v1/organizations/{organizationId}/webhooks/{webhookId}
DELETE /v1/organizations/{organizationId}/webhooks/{webhookId}
```

MVP fields:

```json
{
  "url": "https://example.com/webhooks/realillust",
  "enabled": true,
  "secret": "optional-shared-secret"
}
```

The secret is stored for future signing support. This issue does not generate webhook signature headers.

## Webhook Delivery

Initial event types:

```text
analysis.succeeded
analysis.failed
analysis.expired
```

This issue can generate `analysis.expired` from scheduler-driven timeout paths. Success and failure event creation should be represented by service methods and tests, but real worker success/failure is not part of the scope.

Payload shape:

```json
{
  "eventId": "018f7c2e-7d8a-7b91-a3e2-3b5a5c7a91aa",
  "eventType": "analysis.expired",
  "analysisId": "018f7c2e-7d8a-7b91-a3e2-3b5a5c7a91ab",
  "status": "EXPIRED",
  "createdAt": "2026-06-30T00:00:00Z"
}
```

Delivery status:

```mermaid
stateDiagram-v2
    [*] --> PENDING
    PENDING --> DELIVERING: scheduler locks delivery
    DELIVERING --> SUCCEEDED: 2xx
    DELIVERING --> PENDING: timeout/408/5xx/network error
    DELIVERING --> ABANDONED: non-408 4xx or attempts exhausted
```

Retry policy:

```text
On timeout or 5xx, retry automatically.
Retry up to 17 attempts.
Use exponential backoff: 1s, 2s, 4s, 8s, ...
Cap delay at 6h.
Delivery is at-least-once, so the same webhook can occasionally arrive twice.
```

## Schedulers

Schedulers live under the presentation boundary because they are application entry points, similar to controllers.

```text
analysis.presentation.scheduler.AnalysisJobScheduler
webhook.presentation.scheduler.WebhookDeliveryScheduler
analysis.presentation.scheduler.AnalysisUsageCleanupScheduler
```

`AnalysisJobScheduler`:

- Finds due jobs.
- Transitions job/analysis through scaffold states.
- Expires stale jobs.
- Releases or expires usage reservation when analysis expires.
- Creates `analysis.expired` webhook deliveries.

`WebhookDeliveryScheduler`:

- Finds due pending deliveries.
- Locks one delivery for sending.
- Posts payload to webhook endpoint.
- Marks `SUCCEEDED`, schedules retry, or marks `ABANDONED`.

`AnalysisUsageCleanupScheduler`:

- Finds stale `RESERVED` usage reservations.
- Marks them `EXPIRED`.
- Reconciles dangling reservation state caused by interrupted job processing.

## Data Model

```text
analyses
- id bigint primary key
- public_id uuid not null unique
- organization_id bigint not null references organizations(id)
- api_key_id bigint not null references api_keys(id)
- source varchar(32) not null
- status varchar(32) not null
- request_payload jsonb not null
- created_at timestamptz not null
- updated_at timestamptz not null

analysis_jobs
- id bigint primary key
- analysis_id bigint not null unique references analyses(id)
- status varchar(32) not null
- attempts int not null
- available_at timestamptz not null
- locked_at timestamptz null
- locked_by varchar(128) null
- last_error_code varchar(64) null
- created_at timestamptz not null
- updated_at timestamptz not null

analysis_usage_reservations
- id bigint primary key
- analysis_id bigint not null unique references analyses(id)
- organization_id bigint not null references organizations(id)
- period varchar(7) not null
- units int not null
- status varchar(32) not null
- reserved_at timestamptz not null
- committed_at timestamptz null
- released_at timestamptz null
- expires_at timestamptz not null
- created_at timestamptz not null
- updated_at timestamptz not null

webhook_endpoints
- id bigint primary key
- public_id uuid not null unique
- organization_id bigint not null references organizations(id)
- url varchar(2048) not null
- secret varchar(255) null
- enabled boolean not null
- created_at timestamptz not null
- updated_at timestamptz not null

webhook_deliveries
- id bigint primary key
- public_id uuid not null unique
- endpoint_id bigint not null references webhook_endpoints(id)
- analysis_id bigint not null references analyses(id)
- event_type varchar(64) not null
- status varchar(32) not null
- payload jsonb not null
- attempts int not null
- next_attempt_at timestamptz not null
- locked_at timestamptz null
- locked_by varchar(128) null
- last_status_code int null
- last_error_message varchar(1024) null
- created_at timestamptz not null
- updated_at timestamptz not null
```

## Error Responses

The API keeps the existing `AppResponse.error(...)` envelope.

```text
401 API_KEY_AUTHENTICATION_FAILED
429 RATE_LIMIT_EXCEEDED
402 QUOTA_EXCEEDED
400 BAD_REQUEST
403 FORBIDDEN
404 NOT_FOUND
```

## Testing

Application tests:

- Caffeine rate limit allows 10 requests in a second and rejects the 11th.
- Caffeine rate limit allows 600 requests in 10 minutes and rejects the 601st.
- Monthly quota rejects requests when reserved plus committed usage reaches 100 for FREE plan.
- Usage service reserves, commits, releases, and expires reservations.
- Analysis job service expires stale jobs and emits analysis expired flow.
- Webhook delivery service marks 2xx as success.
- Webhook delivery service retries timeout, 408, and 5xx.
- Webhook delivery service abandons non-408 4xx.
- Webhook delivery service abandons after 17 attempts.

Persistence tests:

- Analysis can be found by UUID public ID and organization.
- Usage reservation period queries count reserved and committed units.
- Webhook endpoint list is scoped by organization.
- Webhook delivery due query skips disabled endpoints.

E2E tests:

- API key can create an analysis with `POST /v1/analyses`.
- API key can read an analysis from its organization.
- API key from another organization cannot read the analysis.
- Rate limit overflow returns `429 RATE_LIMIT_EXCEEDED`.
- Quota overflow returns `402 QUOTA_EXCEEDED`.
- Organization member can CRUD webhooks.
- Non-member cannot access another organization's webhooks.

## Open Decisions Closed In This Spec

- Use `analysis` and `/v1/analyses`, not `inspection`, `scan`, `detection`, or `check`.
- Use UUID public IDs without `ana_` prefix.
- Use Caffeine fixed-window counters, not Resilience4j, for public API rate limiting.
- Use organization-owned webhooks, not API-key-owned webhooks.
- Exclude idempotency until a later issue.
- Exclude real worker dispatch until a later issue.
