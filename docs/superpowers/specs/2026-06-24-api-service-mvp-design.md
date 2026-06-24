# Realillust API Service MVP Design

Date: 2026-06-24

## Purpose

Realillust will start with a personal API service MVP, but it should not be modeled as a throwaway single-user feature. The later product direction includes contest administrators, institutions, review teams, and organization-owned workflows. The first version should therefore expose a simple personal developer experience while using an organization-centered ownership model internally.

The MVP should let an authenticated individual use Realillust as an API product:

- Get a default personal organization on signup.
- Create and revoke API keys.
- Register webhook endpoints.
- Use a monthly free inspection quota.
- Submit AI image inspection requests through a public API.
- See core dashboard usage and integration status.

The MVP will not implement billing, team invitations, contest management, or enterprise administration yet.

## References

- Copyleaks API overview: https://docs.copyleaks.com/using-the-apis/overview
- Copyleaks authentication: https://docs.copyleaks.com/using-the-apis/authentication
- Copyleaks rate limits: https://docs.copyleaks.com/using-the-apis/rate-limits
- Copyleaks webhooks: https://docs.copyleaks.com/using-the-apis/webhooks
- Copyleaks API errors: https://docs.copyleaks.com/using-the-apis/api-errors
- Current Realillust auth design: `docs/superpowers/specs/2026-06-22-auth-cookie-oauth-design.md`
- Current inspection planning notes: `docs/superpowers/specs/2026-06-23-inspection-module-planning-notes.md`
- Current guest rate-limit planning: `docs/superpowers/specs/2026-06-23-guest-ai-rate-limit-planning.md`

The external product examples reviewed in discussion included Copyleaks, Hive, and Reality Defender. The common pattern is that API keys, webhooks, plan limits, usage, and settings are attached to an account-level workspace or organization, even when the first user experience looks personal.

## Product Stages

```mermaid
flowchart TD
    S0["Current base\nAuth / User / OAuth session"] --> S1["Stage 1\nPersonal API Console MVP"]
    S1 --> S2["Stage 2\nContest Admin Workspace"]
    S2 --> S3["Stage 3\nTeam / Enterprise"]

    S1 --> A["Personal organization\nAPI keys\nWebhooks\nMonthly free quota\nDashboard"]
    S2 --> B["Contest projects\nAdmin/reviewer roles\nSubmission inspection history\nOperational reports"]
    S3 --> C["Member invites\nGranular roles\nBilling or contract plans\nSSO\nAudit logs"]
```

Stage 1 is the implementation target for this design. Stages 2 and 3 are included only to protect the core ownership model from a migration-heavy redesign later.

## Confirmed Decisions

- A personal organization is created automatically for each new authenticated user.
- The first user is added to that organization as `OWNER`.
- API keys, webhook endpoints, usage, quotas, and inspections are owned by `organization_id`.
- The first UI can still feel like a personal account console. It does not need to expose full organization management.
- Billing is out of scope.
- The MVP uses a free entitlement with configurable limits.
- The default monthly scan limit can start at 50, but the exact number is a policy value and should not be hard-coded into application logic.
- API key authentication starts with direct bearer API key usage.
- Copyleaks-style API key to short-lived access-token exchange is a later option, not MVP scope.
- Webhooks are included in the MVP, but only with a small event set and simple endpoint management.
- Team invites, multiple organization switching, contest projects, and role management are future scope.

## MVP Scope

### Included

- `organizations`
- `organization_members`
- `organization_entitlements`
- `api_keys`
- `webhook_endpoints`
- `webhook_deliveries`
- `monthly_usage_counters`
- `inspections`
- Public API key authentication
- Monthly quota check
- Basic rate limiting
- Public API error response shape
- Dashboard summary API

### Excluded

- Payment and subscriptions
- Email member invitations
- Multiple organization switcher
- Granular roles beyond the owner relationship needed for the personal organization
- Contest creation and submission management
- API key scopes
- IP allowlist
- Service accounts
- SSO
- Enterprise contract management
- Project/environment separation
- Redis-backed rate limiting
- Advanced webhook delivery UI

## Domain Model

```mermaid
erDiagram
    USERS ||--o{ ORGANIZATION_MEMBERS : joins
    ORGANIZATIONS ||--o{ ORGANIZATION_MEMBERS : has
    ORGANIZATIONS ||--|| ORGANIZATION_ENTITLEMENTS : has
    ORGANIZATIONS ||--o{ API_KEYS : owns
    ORGANIZATIONS ||--o{ WEBHOOK_ENDPOINTS : owns
    ORGANIZATIONS ||--o{ INSPECTIONS : owns
    ORGANIZATIONS ||--o{ MONTHLY_USAGE_COUNTERS : tracks

    API_KEYS ||--o{ INSPECTIONS : authenticates
    WEBHOOK_ENDPOINTS ||--o{ WEBHOOK_DELIVERIES : sends
    INSPECTIONS ||--o{ WEBHOOK_DELIVERIES : triggers

    ORGANIZATIONS ||--o{ CONTESTS : "future"
    CONTESTS ||--o{ CONTEST_SUBMISSIONS : "future"
    CONTEST_SUBMISSIONS ||--o{ INSPECTIONS : "future link"

    ORGANIZATIONS {
        bigint id PK
        varchar name
        varchar type "PERSONAL, TEAM"
        bigint created_by_user_id
        instant created_at
        instant updated_at
    }

    ORGANIZATION_MEMBERS {
        bigint id PK
        bigint organization_id FK
        bigint user_id FK
        varchar role "OWNER now; ADMIN/REVIEWER later"
        instant joined_at
        instant created_at
        instant updated_at
    }

    ORGANIZATION_ENTITLEMENTS {
        bigint id PK
        bigint organization_id FK
        varchar plan_code "FREE"
        int monthly_scan_limit
        int api_key_limit
        int webhook_limit
        boolean webhook_enabled
        instant created_at
        instant updated_at
    }

    API_KEYS {
        bigint id PK
        bigint organization_id FK
        varchar name
        varchar key_hash
        varchar key_prefix
        instant last_used_at
        instant revoked_at
        instant created_at
        instant updated_at
    }

    WEBHOOK_ENDPOINTS {
        bigint id PK
        bigint organization_id FK
        varchar url
        varchar secret_hash
        boolean enabled
        instant created_at
        instant updated_at
    }

    WEBHOOK_DELIVERIES {
        bigint id PK
        bigint webhook_endpoint_id FK
        bigint inspection_id FK
        varchar event_type
        varchar status
        int attempt_count
        varchar last_error_code
        instant next_retry_at
        instant created_at
        instant updated_at
    }

    INSPECTIONS {
        bigint id PK
        bigint organization_id FK
        bigint requested_by_user_id
        bigint api_key_id
        varchar source "WEB, API, FUTURE_CONTEST"
        varchar status
        bigint file_size
        varchar content_type
        int duration_ms
        varchar error_code
        instant created_at
        instant completed_at
    }

    MONTHLY_USAGE_COUNTERS {
        bigint id PK
        bigint organization_id FK
        varchar period "YYYY-MM"
        int scan_count
        instant created_at
        instant updated_at
    }
```

The future `CONTESTS` and `CONTEST_SUBMISSIONS` nodes are not part of the MVP schema. They show where contest administrator workflows can attach later without moving API keys, webhooks, usage, or inspections away from the organization boundary.

## Ownership Model

`organization_id` is the ownership boundary for API resources.

This is intentionally different from storing API resources directly under `user_id`. The personal user experience is still simple, but the data model can support later contest teams and administrator workspaces.

```mermaid
flowchart TD
    User["User"] --> Org["Personal Organization"]
    Org --> Entitlement["Free Entitlement"]
    Org --> ApiKey["API Keys"]
    Org --> Webhook["Webhook Endpoints"]
    Org --> Inspection["Inspections"]
    Org --> Usage["Usage Counters"]
    Org --> FutureContest["Future Contest Workspace"]

    FutureContest --> FutureRoles["Admin / Reviewer Roles"]
    FutureContest --> FutureReports["Contest Reports"]
```

## Signup and Login Flow

The OAuth login flow should continue to create or update `User`, `Account`, and `Session`. It should additionally ensure that a personal organization exists.

```mermaid
sequenceDiagram
    actor Browser as Browser
    participant Auth as OAuth Success Handler
    participant UserSvc as Auth/User Services
    participant OrgSvc as Organization Service
    participant DB as PostgreSQL

    Browser->>Auth: Google OAuth callback
    Auth->>UserSvc: handleOAuth2Login(...)
    UserSvc->>DB: find or create user
    UserSvc->>DB: find or create OAuth account
    UserSvc->>OrgSvc: ensurePersonalOrganization(userId)
    OrgSvc->>DB: find organization member for user
    alt no personal organization
        OrgSvc->>DB: create organization type=PERSONAL
        OrgSvc->>DB: create organization_member role=OWNER
        OrgSvc->>DB: create organization_entitlement plan_code=FREE
    end
    UserSvc->>DB: create refresh session
    Auth-->>Browser: set access/refresh cookies
```

The organization creation should be idempotent. A repeated login must not create multiple personal organizations for the same user.

## API Authentication

The MVP uses direct API key bearer authentication:

```text
Authorization: Bearer ri_live_xxx
```

Storage rules:

- Show the raw key only once at creation time.
- Store only a hash of the key.
- Store a non-secret prefix for display and lookup hints.
- Store `last_used_at`.
- Store `revoked_at` instead of deleting keys immediately.

Copyleaks uses a two-step flow where the long-lived API key is exchanged for a temporary access token. That is useful later, but the direct bearer key model is simpler for the first Realillust API version.

## API Key Limits

API key limits are not a core product monetization feature for the MVP. They are a security and operability guardrail.

Recommended default:

```text
api_key_limit = 5
```

The limit should live in `organization_entitlements`, not in code. A personal developer can use keys for local, development, production, test, and rotation workflows without creating an unbounded number of credentials.

## Quota and Rate Limits

Quota and rate limits solve different problems.

```text
Monthly quota: how many inspections this organization can use this month.
Rate limit: how quickly this organization or API key can send requests.
```

MVP quota:

```text
plan_code = FREE
monthly_scan_limit = 50
```

The number is an initial policy value and can change. The application should read it from entitlements or configuration-backed seed data.

MVP rate limit:

- Apply a small default protection limit to public API requests.
- Track by organization and/or API key.
- Return `429 Too Many Requests` when exceeded.
- PostgreSQL is acceptable for the initial implementation because Redis is not currently operated.
- Keep the rate-limit storage behind a port so Redis can replace PostgreSQL later.

Copyleaks documents account-level and endpoint-specific rate limits, stricter login limits, and recommends exponential backoff for `429` responses. Realillust should expose similarly predictable behavior in API docs.

## Public Inspection API

The public inspection API should authenticate through API key and resolve the owning organization. It should then validate quota, validate the file, call the worker, persist metadata, update usage, and optionally trigger webhook delivery.

```mermaid
sequenceDiagram
    actor Client as API Client
    participant API as Realillust API
    participant DB as PostgreSQL
    participant Worker as Image Worker
    participant Hook as Webhook URL

    Client->>API: POST /api/v1/inspections with Bearer API key
    API->>DB: validate API key and organization
    API->>DB: check monthly quota
    API->>API: validate file
    API->>DB: create inspection PENDING
    API->>Worker: analyze image
    alt success
        Worker-->>API: result
        API->>DB: mark inspection COMPLETED
        API->>DB: increment monthly usage
        API-->>Client: 200 result
        API->>DB: create webhook delivery completed
        API->>Hook: POST inspection.completed
    else failure
        Worker-->>API: error
        API->>DB: mark inspection FAILED
        API-->>Client: error response
        API->>DB: create webhook delivery failed
        API->>Hook: POST inspection.failed
    end
```

The existing inspection planning says original images should not be stored long-term. This design keeps that policy. The `inspections` table stores metadata, status, timing, error code, and ownership information.

## Webhooks

MVP webhook events:

```text
inspection.completed
inspection.failed
```

Webhook endpoint rules:

- Endpoint belongs to an organization.
- Endpoint must be HTTPS in production.
- Endpoint has a generated secret.
- Delivery should include an event id and inspection id.
- Delivery should be idempotent from the receiver's perspective.
- Delivery failures should be retried with a bounded retry policy.

Copyleaks emphasizes public HTTPS endpoints, shared-secret or certificate validation, at-least-once delivery, retry behavior, and idempotency. Realillust should adopt the same reliability model, even if the first retry implementation is modest.

```mermaid
stateDiagram-v2
    [*] --> PENDING
    PENDING --> DELIVERING
    DELIVERING --> SUCCEEDED: 2xx
    DELIVERING --> RETRY_SCHEDULED: timeout or 5xx
    RETRY_SCHEDULED --> DELIVERING: next_retry_at reached
    RETRY_SCHEDULED --> FAILED: attempts exhausted
    SUCCEEDED --> [*]
    FAILED --> [*]
```

## Public API Error Format

Realillust should use a stable error shape for public API clients. It can be separate from internal browser-oriented responses if needed.

Recommended shape:

```json
{
  "error": {
    "type": "invalid_request_error",
    "code": "unsupported_image_format",
    "message": "Image format is not supported.",
    "details": [
      {
        "param": "file",
        "message": "Allowed formats: jpg, png, webp"
      }
    ]
  }
}
```

Initial error types:

- `invalid_request_error`
- `authentication_error`
- `quota_error`
- `rate_limit_error`
- `api_error`

Copyleaks uses structured error responses with type, code/id, message, optional documentation URL, and optional parameter details. Realillust should follow the same general pattern.

## Dashboard MVP

The dashboard should show integration and usage status, not a full admin suite.

```mermaid
flowchart LR
    Dashboard["Dashboard"] --> A["Monthly scans left"]
    Dashboard --> B["Scans used this month"]
    Dashboard --> C["Recent inspections"]
    Dashboard --> D["API keys"]
    Dashboard --> E["Webhook status"]
    Dashboard --> F["Recent errors"]
```

Recommended dashboard cards:

- Monthly scans left.
- Monthly scans used.
- Recent inspection history.
- API key count and recent usage.
- Webhook enabled status and recent failures.
- Recent API errors.

Contest-specific reporting is future scope.

## Dependency Graph

```mermaid
flowchart TD
    Auth["Auth/User\nexisting"] --> Org["Organization"]
    Org --> Member["Organization Member\nOWNER"]
    Org --> Entitlement["Free Entitlement"]
    Entitlement --> Quota["Monthly Quota"]
    Org --> ApiKey["API Key"]
    Org --> Webhook["Webhook Endpoint"]

    ApiKey --> PublicAPI["Public Inspection API"]
    Quota --> PublicAPI
    PublicAPI --> Inspection["Inspection Metadata"]
    Inspection --> Usage["Usage Summary"]
    Inspection --> Delivery["Webhook Delivery"]
    Webhook --> Delivery
    Usage --> Dashboard["Dashboard"]

    Org --> FutureContest["Future Contest Workspace"]
    FutureContest --> FutureRoles["Admin / Reviewer Roles"]
    FutureContest --> FutureReports["Contest Reports"]
```

## Implementation Priority

```mermaid
flowchart TD
    P0["0. Existing Auth/User stable"] --> P1["1. Organization / Member"]
    P1 --> P2["2. Free Entitlement"]
    P2 --> P3["3. API Key"]
    P2 --> P4["4. Monthly Usage / Quota"]
    P3 --> P5["5. Public Inspection API"]
    P4 --> P5
    P5 --> P6["6. Inspection Metadata"]
    P6 --> P7["7. Dashboard Summary"]
    P1 --> P8["8. Webhook Endpoint"]
    P6 --> P9["9. Webhook Delivery"]
    P8 --> P9
    P5 --> P10["10. Rate Limit"]
    P5 --> P11["11. Public API Error Format"]
    P7 --> P12["12. Future Contest Model"]
```

Recommended implementation order:

1. Add organization and organization member domain.
2. Ensure personal organization on OAuth login.
3. Add free entitlement domain.
4. Add API key creation, listing, and revocation.
5. Add monthly usage counter and quota check.
6. Connect public API key authentication to inspection requests.
7. Persist inspection metadata.
8. Add dashboard summary endpoints.
9. Add webhook endpoint management.
10. Add webhook delivery and retry.
11. Add basic public API rate limiting.
12. Normalize public API error responses.

## Future Contest Administrator Expansion

Contest administrator workflows should attach under organizations later:

```mermaid
flowchart TD
    Org["Organization"] --> Contest["Contest / Project"]
    Contest --> Submission["Contest Submission"]
    Submission --> Inspection["Inspection"]
    Contest --> Roles["Contest Admin / Reviewer Roles"]
    Contest --> Reports["Contest Reports"]
    Inspection --> Evidence["Detection Evidence / Metadata"]
```

The MVP does not create contests yet. It only keeps the ownership boundary compatible with them. Later, `inspections` can gain `contest_submission_id` or a related join table without changing API keys, webhook endpoints, usage counters, or organization ownership.

## Open Questions for Later

- Should web uploads and API uploads share exactly the same monthly quota?
- Should quota be consumed only on successful worker responses, or reserved before worker calls and restored on system failures?
- Should webhook retry run synchronously in the API process first, or through a background worker?
- Should rate limit be enforced before or after quota checks?
- Should `WEB` inspections require the same organization context as API inspections?
- When contest mode is added, should contests have their own quota pool or consume organization quota?

## Design Summary

Realillust should use an organization-centered API service model from the MVP. The first organization is personal and mostly invisible, but it gives a stable owner for API keys, webhooks, monthly quota, usage, dashboard data, and future contest workspaces.

This avoids a later migration from `user_id` ownership to `organization_id` ownership while keeping the initial user experience simple.
