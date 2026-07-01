# Common Idempotency Layer Design

작성일: 2026-07-01

## Purpose

이번 작업은 analysis 전용 멱등성 구현을 버리고, Stripe 방식에 가까운 공통 멱등성 레이어를 만든다.

핵심 기준은 application result를 재사용하는 것이 아니라 첫 요청의 HTTP status, body, content type을 저장하고 같은 요청 재시도에 그대로 replay하는 것이다. `analysis`는 멱등성 내부 구현을 모르게 두고, 우선 적용 대상은 `POST /v1/analyses`로 제한한다.

현재 analysis request/response contract는 아직 회색지대로 남겨 둔다. 이 설계는 raw request body fingerprint와 HTTP response replay에 집중하며, 최종 analysis schema 확정과 분리한다.

## Scope

Included:

- 새 패키지 `com.realillust.idempotency` 추가.
- PostgreSQL 기반 `idempotency_keys` 테이블 추가.
- `Idempotency-Key` optional header 지원.
- `POST /v1/analyses`에만 우선 적용.
- API key 인증 이후 idempotency filter 실행.
- request body를 안전하게 재사용할 수 있는 cached request wrapper 적용.
- HTTP response status/body/content type capture 및 저장.
- 같은 key + 같은 request fingerprint 재요청 시 저장된 HTTP response replay.
- 같은 key + 다른 request fingerprint 재요청 시 `409 IDEMPOTENCY_CONFLICT`.
- 같은 key + 동일 request가 처리 중이면 `409 IDEMPOTENCY_IN_PROGRESS`.
- 처리 중 서버 장애를 고려한 `locked_until` 기반 stale claim 복구.
- 기존 analysis 전용 `IdempotencyGate` 계열 제거.

Excluded:

- `Idempotency-Key` 필수화.
- GET, DELETE 멱등성 처리.
- 모든 POST route 자동 적용.
- 최종 analysis request/response schema 확정.
- multipart upload 멱등성.
- paid plan 또는 billing 멱등성.
- 외부 분산락 도입.

## Public API Behavior

`Idempotency-Key`는 optional이다.

Without the header:

- `POST /v1/analyses`는 일반 요청처럼 동작한다.
- 매번 새 analysis admission flow를 실행한다.

With the header:

- key 길이는 최대 255자다.
- 첫 요청은 DB에 `PROCESSING` row를 claim하고 endpoint를 실행한다.
- endpoint 실행 이후 나온 HTTP response는 성공/실패와 무관하게 저장한다.
- 이후 같은 organization, API key, idempotency key, request fingerprint 요청은 저장 응답을 그대로 받는다.
- 같은 key를 다른 request fingerprint로 재사용하면 `409 IDEMPOTENCY_CONFLICT`를 받는다.
- 같은 key 요청이 아직 처리 중이면 `409 IDEMPOTENCY_IN_PROGRESS`를 받는다.

저장하지 않는 응답:

- API key 인증 실패.
- idempotency key 형식 오류.
- idempotency conflict.
- idempotency in-progress.
- route policy 밖 요청.
- endpoint 실행 전 Spring binding 또는 body parsing 단계에서 실패한 요청.

Stripe와 같은 방향으로, endpoint 실행이 시작된 뒤 나온 response는 `2xx`, `4xx`, `5xx` 모두 저장한다. 따라서 controller/service에서 `500`이 발생하고 `GlobalExceptionHandler`가 응답을 만든 경우에도 저장 대상이다.

## Package Boundary

```text
com.realillust.idempotency
├── application
│   ├── IdempotencyCoordinator
│   ├── IdempotencyRequestContext
│   ├── IdempotencyClaimResult
│   ├── IdempotencyKeyRepository
│   └── exception
├── domain
│   ├── IdempotencyKey
│   └── IdempotencyKeyStatus
├── infra
│   └── persistence
│       ├── IdempotencyKeyJpaRepository
│       └── IdempotencyKeyRepositoryImpl
└── presentation
    ├── IdempotencyFilter
    ├── CachedBodyHttpServletRequest
    ├── CachedBodyHttpServletResponse
    └── IdempotencyRoutePolicy
```

Dependency direction:

```mermaid
flowchart LR
    ApiKeyFilter["ApiKeyAuthenticationFilter"] --> IdemFilter["IdempotencyFilter"]
    IdemFilter --> AnalysisController["AnalysisV1Controller"]
    AnalysisController --> AnalysisService["AnalysisReceiptService"]

    IdemFilter --> IdemCoordinator["idempotency.application"]
    IdemCoordinator --> IdemRepo["idempotency.infra.persistence"]

    IdemFilter --> Principal["ApiKeyPrincipal from common"]
    GlobalExceptionHandler["GlobalExceptionHandler"] --> IdemExceptions["idempotency exceptions"]

    AnalysisService -. "no dependency" .- IdemCoordinator
```

`analysis`는 idempotency repository, status, coordinator를 의존하지 않는다. `common`은 security principal과 exception mapping만 제공한다.

## Filter Strategy

filter와 interceptor를 둘 다 쓰지 않는다. `OncePerRequestFilter` 하나로 처리한다.

이유:

- request body를 읽고 controller에서 다시 읽게 하려면 request wrapper가 필요하다.
- response status/body/content type을 저장하려면 response wrapper가 필요하다.
- replay는 controller 진입 전에 끝낼 수 있어야 한다.
- `HandlerInterceptor`는 raw body 재사용과 response body capture에 적합하지 않다.

Spring MVC binding 또는 body parsing 실패를 저장하지 않기 위해 interceptor를 추가하지는 않는다. 대신 `GlobalExceptionHandler`가 `HttpMessageNotReadableException`, `MethodArgumentNotValidException` 같은 endpoint method 실행 전 오류를 처리할 때 request attribute로 `idempotency.skipPersist=true`를 표시한다. `IdempotencyFilter`는 filter chain 이후 이 attribute가 있으면 response를 저장하지 않는다. Controller/service 실행 중 발생한 application exception은 skip 표시가 없으므로 저장 대상이다.

Filter order:

```text
ApiKeyAuthenticationFilter
  -> IdempotencyFilter
    -> Spring MVC controller
```

idempotency scope에 `organizationId`, `apiKeyId`가 필요하므로 API key 인증이 먼저 끝나야 한다. 인증 실패는 멱등키 저장 대상이 아니다.

## Data Model

Add `idempotency_keys`.

```mermaid
erDiagram
    organizations ||--o{ idempotency_keys : owns
    api_keys ||--o{ idempotency_keys : scopes

    idempotency_keys {
        bigint id PK
        bigint organization_id FK
        bigint api_key_id FK
        varchar idempotency_key
        varchar request_fingerprint
        varchar status
        int response_status_code
        text response_body
        varchar response_content_type
        timestamptz locked_until
        timestamptz completed_at
        timestamptz expires_at
        timestamptz created_at
        timestamptz updated_at
    }
```

Constraints:

- Unique `(organization_id, api_key_id, idempotency_key)`.
- `organization_id` references `organizations(id)`.
- `api_key_id` references `api_keys(id)`.
- `idempotency_key` length is 255.
- `request_fingerprint` length is 64 if only SHA-256 is stored.

Statuses:

- `PROCESSING`: first request owns the key and endpoint execution is in progress.
- `COMPLETED`: response has been stored and can be replayed.

Retention:

- `expires_at = created_at + 24 hours` by default.
- Pruning is not required in the first implementation plan, but the schema supports it.
- If a key is pruned later, the same key is treated as new.

운영 전이면 기존 `analysis_idempotency_keys` migration은 새 공통 테이블 migration으로 정리할 수 있다. 운영 데이터 호환은 이번 설계의 목표가 아니다.

## Request Fingerprint

Fingerprint는 request misuse를 막기 위한 비교값이다.

Recommended input:

```text
HTTP method + "\n" + route policy id + "\n" + raw request body SHA-256
```

Route policy id는 우선 `POST /v1/analyses`처럼 고정 문자열로 둔다. Path variable이 있는 route까지 확장할 때 실제 URL 대신 route pattern을 쓰면 같은 logical endpoint 비교가 쉬워진다.

Body hash는 raw cached body bytes 기준으로 계산한다. JSON canonicalization에 의존하지 않는다. Stripe식 HTTP replay 계층에서는 application DTO가 아니라 실제 HTTP 요청 바이트를 기준으로 보는 편이 계층 경계에 맞다.

## Request Flow

```mermaid
flowchart TD
    A["Incoming request"] --> B{"POST and idempotency route?"}
    B -->|No| C["pass through"]
    B -->|Yes| D{"Idempotency-Key present?"}
    D -->|No| C
    D -->|Yes| E{"key length <= 255?"}
    E -->|No| F["400 BAD_REQUEST"]
    E -->|Yes| G["wrap/cache raw body"]
    G --> H["fingerprint = method + route id + body hash"]
    H --> I["claim/replay via DB"]
    I -->|Replay| J["write stored status/body/content-type"]
    I -->|Conflict| K["409 IDEMPOTENCY_CONFLICT"]
    I -->|In progress| L["409 IDEMPOTENCY_IN_PROGRESS"]
    I -->|Claimed| M["execute controller/service"]
    M --> N["capture response"]
    N --> O["store status/body/content-type as COMPLETED"]
    O --> P["return captured response"]
```

Replay should not run:

- rate limit check,
- quota reserve,
- analysis creation,
- usage reservation creation,
- analysis job creation.

Because replay ends inside the idempotency filter before controller/service execution.

## Transactions And Concurrency

Idempotency uses separate transactions around endpoint execution.

```mermaid
sequenceDiagram
    participant Client
    participant F as "IdempotencyFilter"
    participant DB as "PostgreSQL"
    participant MVC as "Controller/Service"

    Client->>F: "POST /v1/analyses + Idempotency-Key"
    F->>DB: "TX1 insert PROCESSING"
    DB-->>F: "claimed"
    F->>MVC: "execute endpoint"
    MVC-->>F: "HTTP status/body"
    F->>DB: "TX2 mark COMPLETED with response"
    F-->>Client: "return captured response"
```

Concurrent same-key requests:

```mermaid
sequenceDiagram
    participant A as "Request A"
    participant B as "Request B"
    participant DB as "PostgreSQL"

    A->>DB: "insert PROCESSING"
    DB-->>A: "success"
    B->>DB: "insert same scoped key"
    DB-->>B: "unique conflict"
    B->>DB: "read existing row"
    DB-->>B: "PROCESSING + same fingerprint"
    B-->>B: "409 IDEMPOTENCY_IN_PROGRESS"
    A->>DB: "complete with response"
```

The unique constraint is the concurrency boundary. The duplicate request does not wait for the first request.

Stale `PROCESSING` handling:

- Claim sets `locked_until = now() + 5 minutes`.
- If an existing `PROCESSING` row has `locked_until > now()`, return `IDEMPOTENCY_IN_PROGRESS`.
- If an existing `PROCESSING` row has `locked_until <= now()` and the fingerprint matches, re-claim it by extending `locked_until` and execute endpoint again.
- If fingerprint differs, return `IDEMPOTENCY_CONFLICT`.

Known limitation:

- If endpoint side effects commit but the process crashes before idempotency completion, a stale retry can execute endpoint again.
- Full recovery for that edge case requires endpoint-specific correlation or making idempotency completion part of the same durable business transaction.
- For Phase 1, this limitation is acceptable because the current goal is a common HTTP idempotency layer, not full distributed exactly-once semantics.

## Error Mapping

Add or move idempotency exceptions under `com.realillust.idempotency.application.exception`.

- `IdempotencyConflictException` -> `409 IDEMPOTENCY_CONFLICT`.
- `IdempotencyInProgressException` -> `409 IDEMPOTENCY_IN_PROGRESS`.
- `IdempotencyInvalidKeyException` -> `400 IDEMPOTENCY_INVALID_KEY`.

The response envelope continues to use `AppResponse.error(...)`.

Idempotency filter must not persist the idempotency-generated error responses for invalid key, conflict, or in-progress cases.

## Existing Analysis Changes

Remove analysis-owned idempotency responsibilities:

- Remove `@RequestHeader("Idempotency-Key")` from `AnalysisV1Controller`.
- Remove `idempotencyKey` from `CreateAnalysisReceiptCommand`.
- Remove `idempotencyKey` from `AnalysisAdmissionContext`.
- Remove `IdempotencyGate` dependency from `AnalysisReceiptService`.
- Remove idempotency `DataIntegrityViolationException` catch from `AnalysisReceiptService`.
- Remove analysis-specific idempotency domain/repository/gate classes.
- Replace `analysis_idempotency_keys` tests with common idempotency tests.

`AnalysisReceiptService` should return to a straightforward create flow:

```text
admission pipeline
  -> analysis create
  -> usage reservation create
  -> analysis job create
  -> receipt result
```

## Testing

Required tests:

- No `Idempotency-Key` creates a new analysis on each request.
- Same key and same body returns the same HTTP status/body.
- Same key replay does not create additional analysis rows.
- Same key replay does not create additional analysis job rows.
- Same key replay does not create additional usage reservation rows.
- Same key and different body returns `409 IDEMPOTENCY_CONFLICT`.
- Concurrent same key and same body allows one endpoint execution and returns `409 IDEMPOTENCY_IN_PROGRESS` for the rest.
- Endpoint-generated `500` after execution begins is stored and replayed.
- API key authentication failure does not create an idempotency row.
- Key length greater than 255 returns `400` and does not create an idempotency row.
- Stale `PROCESSING` with same fingerprint can be re-claimed.
- Stale `PROCESSING` with different fingerprint returns conflict.

## Implementation Notes

The implementation plan should decide exact Spring mechanics, but the intended shape is:

- `IdempotencyFilter : OncePerRequestFilter`
- `CachedBodyHttpServletRequest` reads request input stream once and exposes it repeatedly.
- `ContentCachingResponseWrapper` or a local response wrapper captures status, content type, and body.
- `IdempotencyCoordinator.claim(...)` runs in `REQUIRES_NEW`.
- `IdempotencyCoordinator.complete(...)` runs in `REQUIRES_NEW`.
- `IdempotencyRoutePolicy` keeps the first route list small and explicit.

The first implementation should keep the route list conservative:

```text
POST /v1/analyses
```

Future expansion can add more POST routes by policy, without changing analysis code.
