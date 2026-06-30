# Inspection Public API Scaffold Design

작성일: 2026-06-30

## 목적

이번 라운드의 목적은 `realillust-server`에 외부 개발자용 inspection API의 최소 골격을 만든다.

아직 inspection 요청/응답 타입, 이미지 전달 방식, worker dispatch, quota 차감 정책이 확정되지 않았으므로 기능 완성을 목표로 하지 않는다. 대신 앞으로 Phase 1의 admission gate를 순서대로 끼워 넣을 수 있는 서버 구조를 먼저 만든다.

Phase 1 문서의 장기 요청 순서는 다음이다.

```text
API key authentication
-> idempotency check
-> rate limit check
-> quota reservation
-> inspection creation
-> worker dispatch
-> webhook delivery
```

이번 라운드의 구현 대상은 이 중 다음으로 제한한다.

```text
API key authentication
-> no-op admission ports
-> thin inspection receipt creation
```

## 배경

현재 서버에는 다음이 이미 구현되어 있다.

- 사용자 인증과 세션
- 조직, 조직 멤버, 조직 entitlement
- API key 생성, 목록, 이름 변경, 폐기
- `ApiKeyAuthenticator`
- 비어 있는 `InspectionV1Controller`
- image analysis worker client adapter

아직 없는 것은 외부 개발자 API 요청을 Spring Security 또는 controller boundary에서 API key로 인증하고, 인증된 organization/api key context로 inspection 요청을 생성하는 흐름이다.

운영 환경이 아니므로 이번 라운드는 production-hardening보다 의존 관계와 확장 지점을 명확히 하는 데 집중한다.

## 범위

### 포함

- `POST /v1/inspections` public developer API 골격
- `Authorization: Bearer sk_live_...` API key 인증 연결
- API key principal 또는 request context
- admission gate 인터페이스
- no-op idempotency gate
- no-op rate limit gate
- no-op quota gate
- `inspections` 테이블
- inspection receipt 생성
- 최소 응답 DTO
- E2E/API key 인증 테스트
- inspection persistence/application 테스트

### 제외

- 멱등성 저장 테이블
- idempotency conflict 처리
- rate limit bucket 저장
- quota counter/reservation/event 저장
- worker dispatch
- worker callback
- webhook event/delivery 생성
- 이미지 URL 검증
- multipart upload
- request payload 의미 해석
- dashboard usage 반영
- API key scope, environment, IP allowlist

## Public API

Endpoint:

```http
POST /v1/inspections
Authorization: Bearer sk_live_...
Content-Type: application/json
```

Request body:

```json
{
  "any": "json object"
}
```

이번 라운드에서는 body를 JSON object로만 요구한다. `imageUrl`, multipart file, asset id, callback option 같은 세부 계약은 확정하지 않는다.

Success response:

```http
HTTP/1.1 202 Accepted
Content-Type: application/json
```

```json
{
  "success": true,
  "data": {
    "inspectionId": "insp_...",
    "status": "RECEIVED"
  },
  "error": null
}
```

Errors:

| 상황 | 응답 |
| --- | --- |
| API key 누락 | `401 API_KEY_AUTHENTICATION_FAILED` |
| API key prefix/hash 불일치 | `401 API_KEY_AUTHENTICATION_FAILED` |
| revoked API key | `401 API_KEY_AUTHENTICATION_FAILED` |
| JSON object가 아닌 request body | `400 BAD_REQUEST` |

No-op admission gate는 이번 라운드에서 실패를 만들지 않는다.

## Data Model

이번 라운드는 `inspections` 테이블만 추가한다.

```text
inspections
- id bigint primary key
- public_id varchar(64) not null unique
- organization_id bigint not null references organizations(id)
- api_key_id bigint not null references api_keys(id)
- source varchar(32) not null
- status varchar(32) not null
- request_payload jsonb not null
- created_at timestamptz not null
- updated_at timestamptz not null
```

초기 값:

```text
source = API
status = RECEIVED
```

`request_payload`는 장기 도메인 모델이 아니라 임시 완충재다. 다음 라운드에서 요청 타입이 확정되면 typed DTO와 typed column으로 승격하거나, 필요한 필드만 별도 column으로 분리한다.

`public_id`는 외부 응답에 노출되는 ID다. 내부 bigint `id`는 API 응답에 노출하지 않는다. 형식은 `insp_` prefix를 사용한다.

## Component Design

### Security Boundary

브라우저 사용자 JWT 인증과 개발자 API key 인증은 분리한다.

권장 구조:

```text
common.presentation.security
- ApiKeyAuthenticationFilter
- ApiKeyPrincipal
- ApiKeyAuthenticationToken
```

필터는 `POST /v1/inspections` 요청에서 `Authorization: Bearer ...`를 읽고 `ApiKeyAuthenticator`를 호출한다. 성공하면 organization id, api key id, key id를 가진 `ApiKeyPrincipal`을 SecurityContext에 넣는다.

현재 `ApiKeyAuthenticator`가 `sk_live_` prefix를 요구하므로 이번 라운드는 이 prefix를 그대로 따른다.

### Inspection Application

```text
inspection.application
- InspectionReceiptService
- InspectionRepository
- InspectionAdmissionPipeline
- IdempotencyGate
- RateLimitGate
- QuotaGate
- NoopIdempotencyGate
- NoopRateLimitGate
- NoopQuotaGate
```

`InspectionReceiptService`는 인증된 developer principal과 request payload를 받아 inspection을 생성한다.

`InspectionAdmissionPipeline`은 다음 순서로 port를 호출한다.

```text
idempotencyGate.check(context)
rateLimitGate.check(context)
quotaGate.reserve(context)
```

이번 라운드의 구현체는 모두 no-op이다. 이 순서를 코드에 남겨 두는 이유는 다음 구현에서 Phase 1 순서를 뒤집지 않기 위해서다.

### Inspection Domain

```text
inspection.domain
- Inspection
- InspectionPublicIdGenerator
- InspectionSource
- InspectionStatus
```

초기 상태 enum:

```text
InspectionSource.API
InspectionStatus.RECEIVED
```

`QUEUED` 대신 `RECEIVED`를 사용한다. 아직 worker queue에 들어간 상태가 아니기 때문이다. 다음 라운드에서 worker dispatch가 붙으면 `QUEUED`, `PROCESSING`, `SUCCEEDED`, `FAILED` 같은 상태 전이를 추가한다.

### Persistence

기존 패턴을 따른다.

```text
inspection.infra.persistence
- InspectionJpaRepository
- InspectionRepositoryImpl
```

PostgreSQL `jsonb`에는 Jackson `JsonNode`를 저장한다. Controller boundary에서는 `ObjectNode`를 받아 request body가 JSON object임을 HTTP message conversion 단계에서 보장하고, application/service boundary는 "JSON object payload"라는 의미를 유지한다. 문자열로 직접 직렬화해 저장하는 방식은 이번 라운드에서 사용하지 않는다.

## Dependency Direction

의존 관계는 다음 방향을 유지한다.

```text
inspection.presentation
-> inspection.application
-> inspection.domain

inspection.application
-> inspection.application ports
-> apikey application result type, or security principal value

inspection.infra.persistence
-> inspection.application repository port
-> inspection.domain

common.presentation.security
-> apikey.application.ApiKeyAuthenticator
```

`inspection`은 organization service를 호출하지 않는다. API key 인증 결과의 `organizationId`와 `apiKeyId`를 신뢰하고 저장한다. 조직 소유권 확인은 API key 발급 시점과 authenticator가 맡는다.

idempotency, rate limit, quota는 inspection application port로만 둔다. 다음 라운드에서 DB 기반 구현을 추가해도 controller와 receipt service가 저장소 세부사항에 직접 묶이지 않게 한다.

## Data Flow

```text
1. Client calls POST /v1/inspections with Bearer API key.
2. API key auth filter authenticates secret key.
3. Filter stores ApiKeyPrincipal in SecurityContext.
4. Controller receives JSON object body.
5. Controller passes principal and payload to InspectionReceiptService.
6. Service calls InspectionAdmissionPipeline.
7. No-op idempotency, rate limit, and quota gates pass.
8. Service creates Inspection with source API and status RECEIVED.
9. Controller returns 202 with public inspection id.
```

## Error Handling

API key authentication failures use the existing `ApiKeyAuthenticationException` and `API_KEY_AUTHENTICATION_FAILED` error type.

Invalid request body uses existing `BAD_REQUEST`. JSON object가 아닌 body는 controller의 수동 `isObject` 검사 대신 `ObjectNode` binding과 `HttpMessageNotReadableException` mapping으로 처리한다. If implementation needs clearer validation details later, add a dedicated `INSPECTION_INVALID_REQUEST` error type in a later PR.

No-op gates should still define domain exceptions in their port contract only when needed. This round should avoid adding unused exception types for rate limit and quota because they cannot be produced yet.

## Testing

Unit and integration coverage should focus on the scaffold behavior.

Recommended tests:

- `ApiKeyAuthenticator` existing tests remain passing.
- API key security test:
  - missing Bearer token returns 401
  - invalid key returns 401
  - revoked key returns 401
  - active key reaches controller/service
- Inspection service test:
  - creates `RECEIVED` inspection with organization id and api key id
  - stores JSON object payload
  - generates external `insp_` public id
- E2E test:
  - create user, organization, API key
  - call `POST /v1/inspections`
  - assert `202`, response public id, status `RECEIVED`
  - assert DB row owner fields

Verification commands:

```bash
./gradlew spotlessCheck
./gradlew build
```

## Suggested Git Flow

The repository is currently on `dev`. Implementation should start from `dev` and use a feature branch.

If a GitHub issue is available:

```text
feat/<issue-number>/inspection-public-api-scaffold
```

If no issue exists yet, create the issue first using the project feature template. The issue should describe this as a scaffold for API key authenticated inspection receipt creation, not as full inspection processing.

Issue #24 has been created for this work. The expected issue, branch, and PR flow is:

```mermaid
flowchart TD
    Dev["dev<br/>integration branch"] --> Branch["feat/24/inspection-public-api-scaffold<br/>feature branch"]
    Issue["GitHub Issue #24<br/>feat: scaffold inspection public API"] --> Branch
    Branch --> Spec["Spec commit<br/>inspection public API scaffold design"]
    Spec --> Plan["Plan commit<br/>implementation plan"]
    Plan --> Impl["Implementation commits<br/>API key auth + inspection receipt"]
    Impl --> PR["Draft PR<br/>feat: scaffold inspection public API (#24)"]
    PR --> Review["Review + CI"]
    Review --> Merge["Squash merge to dev<br/>Closes #24"]
```

## Follow-up Work

Recommended follow-up sequence:

1. Decide typed inspection request contract: `imageUrl`, multipart upload, asset id, or mixed mode.
2. Add idempotency storage if duplicate worker/quota/webhook risk becomes concrete.
3. Add PostgreSQL rate limit bucket for `POST /v1/inspections`.
4. Add quota counter and reservation tables.
5. Add worker dispatch state transition from `RECEIVED` to `QUEUED`.
6. Add worker callback handling and result metadata.
7. Add webhook endpoint and delivery tables.

## Decisions

- Public endpoint remains `/v1/inspections`, not `/v1/detections`.
- This round does not implement idempotency storage.
- This round does not implement rate limit or quota enforcement.
- This round does not define a typed image request.
- This round creates only a thin receipt record.
- `RECEIVED` is the initial status because no worker queue exists yet.
