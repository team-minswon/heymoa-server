# Developer Console Query API Design

Issue: #33

## Goal

RealIllust Phase 1 developer console에서 사람이 API 사용 상태를 확인하고 설정을 관리할 수 있도록 조회 API 형식과 cursor pagination 규격을 통일한다.

이번 설계는 `docs/architecture/개발자-API-전체-분기-흐름도.md`의 end-to-end 흐름을 기준으로, 프론트엔드가 다음 질문에 답할 수 있게 하는 것을 목표로 한다.

- 어떤 analysis 요청이 접수되었고 현재 어떤 상태인가?
- 이번 달 사용량과 quota는 어느 정도인가?
- webhook endpoint는 어떻게 설정되어 있는가?
- webhook delivery가 성공했는지, 실패했다면 어떤 attempt에서 어떤 응답을 받았는가?

## Non-Goals

다음 기능은 이번 범위에서 제외한다.

- analysis 재처리, 취소, 강제 완료
- webhook delivery 재전송 또는 수동 replay
- worker job 수동 재시도
- billing/paid plan 관리
- offset 기반 페이지 번호 이동
- 프론트엔드 무한스크롤 UI 강제

재처리성 API는 idempotency, quota, usage reservation, webhook 중복 전달, worker 상태 전이와 강하게 얽히므로 별도 설계가 필요하다.

## Current State

현재 서버에는 다음 조회 API가 있다.

- `GET /v1/organizations`
- `GET /v1/organizations/{publicId}`
- `GET /v1/organizations/{publicId}/members`
- `GET /v1/organizations/{organizationPublicId}/api-keys`
- `GET /v1/organizations/{organizationId}/webhooks`
- `GET /v1/analyses/{analysisId}`

현재 서버에는 다음 상태 변경 API도 있다. 이 API들은 이번 설계에서 새로 추가하는 조회 API 범위가 아니라 현재 존재하는 기능을 기록한 것이다.

- `PATCH /v1/organizations/{publicId}`
- `POST /v1/organizations/{organizationPublicId}/api-keys`
- `PATCH /v1/organizations/{organizationPublicId}/api-keys/{keyId}`
- `POST /v1/organizations/{organizationPublicId}/api-keys/{keyId}/revoke`
- `POST /v1/organizations/{organizationId}/webhooks`
- `PATCH /v1/organizations/{organizationId}/webhooks/{webhookId}`
- `DELETE /v1/organizations/{organizationId}/webhooks/{webhookId}`
- `POST /v1/analyses`

부족한 부분은 누적 데이터 조회 API다. 특히 analysis 목록, usage/quota summary, webhook delivery/attempt 조회가 빠져 있어서 프론트엔드가 운영 상태를 설명하기 어렵다.

## Query Categories

### Settings Lists

설정성 목록은 개수가 작고 사람이 직접 관리하는 데이터다.

- API keys
- webhook endpoints
- organization members

이 목록에는 단순 조회를 기본으로 사용한다.

- `limit`은 허용할 수 있다.
- `status` 또는 `enabled` 필터는 허용한다.
- cursor pagination은 기본 요구사항이 아니다.

### Log-Like Lists

누적 로그성 목록은 시간이 지날수록 계속 커진다.

- analyses
- webhook deliveries
- webhook attempts

이 목록에는 cursor pagination을 사용한다.

- 번호 기반 `page`/`offset`은 사용하지 않는다.
- UI는 무한스크롤이 아니라 `다음` 버튼 중심으로 구현할 수 있다.
- `이전` 버튼은 프론트엔드가 지나온 cursor stack을 보관해서 처리한다.

### Summary Views

월 단위 요약은 목록보다 상태 카드에 가깝다.

- current usage period
- monthly quota summary
- rate limit policy summary

이 조회에는 pagination을 사용하지 않는다.

Summary 조회도 side effect를 만들지 않는다. 예를 들어 current usage period row가 아직 없다면 조회 중에 row를 생성하지 않고, `limitCount`는 plan 기준 기본값을 사용하며 `usedCount=0`, `reservedCount=0`으로 계산해 응답한다.

## Implementation Principles

- 조회성 코드는 application 계층에 `Dao` 또는 `QueryDao` 인터페이스를 두고, infra persistence 계층에서 Querydsl `JPAQueryFactory`로 구현한다.
- 목록 및 summary 응답 DTO는 `@QueryProjection`을 사용한다.
- Querydsl DTO projection에는 `Projections.constructor(...)`를 사용하지 않는다.
- 조회 DAO는 DB 상태를 변경하지 않는다.
- 조회 API는 외부 HTTP 요청을 보내지 않는다.
- 조회 API는 scheduler의 보정 로직을 대신 실행하지 않는다.

## Cursor Pagination Contract

Toss Payments의 `limit + startingAfter` 목록 조회 스타일을 참고하되, RealIllust의 `AppResponse` 포맷 안에 넣는다.

### Request

```http
GET /v1/organizations/{organizationId}/analyses?limit=50&startingAfter=...
```

공통 query parameter는 다음과 같다.

| Name | Type | Required | Description |
| --- | --- | --- | --- |
| `limit` | integer | no | 한 번에 조회할 항목 수. 기본값은 50, 최대값은 100으로 시작한다. |
| `startingAfter` | string | no | 이전 응답의 `nextCursor` 값. 이 cursor 다음 항목부터 조회한다. |

정렬은 최신순이다.

```text
createdAt desc, id desc
```

### Response

```json
{
  "success": true,
  "data": {
    "items": [],
    "hasMore": true,
    "size": 50,
    "nextCursor": "opaque-cursor"
  }
}
```

필드 의미는 다음과 같다.

| Name | Type | Description |
| --- | --- | --- |
| `items` | array | 조회된 항목 목록 |
| `hasMore` | boolean | 다음 조회 가능한 데이터가 있는지 |
| `size` | integer | 이번 응답의 `items` 개수 |
| `nextCursor` | string nullable | 다음 요청의 `startingAfter`로 사용할 값. `hasMore=false`이면 `null` |

### Cursor Format

cursor는 opaque string이다. 클라이언트는 cursor 내부 구조를 해석하지 않는다.

서버 내부 payload는 다음 값을 포함한다.

```json
{
  "createdAt": "2026-07-02T12:30:45.123456Z",
  "id": 12345
}
```

인코딩은 URL-safe Base64 JSON으로 시작한다.

운영 환경이 아니므로 cursor 서명은 이번 구현 범위에서 필수로 두지 않는다. 다만 cursor 파싱 실패는 `400 BAD_REQUEST`로 처리한다. 추후 외부 공개 API로 확장할 때 HMAC 서명을 추가할 수 있다.

### Query Rule

`startingAfter`가 없으면 최신 항목부터 조회한다.

`startingAfter`가 있으면 다음 조건을 적용한다.

```sql
where created_at < :cursorCreatedAt
   or (created_at = :cursorCreatedAt and id < :cursorId)
order by created_at desc, id desc
limit :limit + 1
```

`limit + 1`개를 조회해서 `hasMore`를 계산한다.

## API Surface

### Analysis List

```http
GET /v1/organizations/{organizationId}/analyses
```

이 API는 개발자 콘솔의 중심 목록이다. API key로 생성된 analysis 요청을 조직 기준으로 조회한다.

Query parameters:

| Name | Description |
| --- | --- |
| `limit` | cursor page size |
| `startingAfter` | cursor |
| `status` | analysis 상태 필터 |
| `apiKeyId` | 특정 API key로 생성된 요청 필터 |
| `createdFrom` | 생성 시각 시작 |
| `createdTo` | 생성 시각 종료 |

Response item:

```json
{
  "analysisId": "uuid",
  "status": "RECEIVED",
  "source": "API",
  "apiKeyId": 10,
  "createdAt": "2026-07-02T12:30:45Z",
  "updatedAt": "2026-07-02T12:30:45Z"
}
```

`requestPayload`는 아직 grey zone이므로 목록 응답에 포함하지 않는다.

### Usage Summary

```http
GET /v1/organizations/{organizationId}/usage/current
GET /v1/organizations/{organizationId}/usage?period=2026-07
```

월간 quota와 사용량을 사람이 확인할 수 있게 한다.

Response:

```json
{
  "periodStart": "2026-07-01T00:00:00Z",
  "periodEnd": "2026-08-01T00:00:00Z",
  "limitCount": 100,
  "usedCount": 10,
  "reservedCount": 2,
  "remainingCount": 88
}
```

`remainingCount`는 `limitCount - usedCount - reservedCount`로 계산한다.

### Webhook Endpoint List

기존 API를 유지하되 response와 filter를 정리한다.

```http
GET /v1/organizations/{organizationId}/webhooks?enabled=true
```

설정성 목록이므로 cursor pagination은 적용하지 않는다.

### Webhook Delivery List

```http
GET /v1/organizations/{organizationId}/webhook-deliveries
```

Query parameters:

| Name | Description |
| --- | --- |
| `limit` | cursor page size |
| `startingAfter` | cursor |
| `status` | delivery 상태 필터 |
| `endpointId` | webhook endpoint 필터 |
| `analysisId` | analysis 필터 |
| `eventType` | event type 필터 |
| `createdFrom` | 생성 시각 시작 |
| `createdTo` | 생성 시각 종료 |

Response item:

```json
{
  "deliveryId": "uuid",
  "endpointId": "uuid",
  "analysisId": "uuid",
  "eventType": "analysis.succeeded",
  "status": "PENDING",
  "attempts": 1,
  "nextAttemptAt": "2026-07-02T12:31:00Z",
  "lastStatusCode": 500,
  "lastErrorMessage": "서버 오류",
  "createdAt": "2026-07-02T12:30:45Z"
}
```

### Webhook Attempt List

```http
GET /v1/organizations/{organizationId}/webhook-deliveries/{deliveryId}/attempts
```

Delivery 상세에서 attempt 기록을 보여주기 위한 API다.

Query parameters:

| Name | Description |
| --- | --- |
| `limit` | cursor page size |
| `startingAfter` | cursor |

Response item:

```json
{
  "attemptNumber": 1,
  "responseStatus": 500,
  "errorType": "HTTP_CLIENT_ERROR",
  "responseBodyExcerpt": "...",
  "latencyMs": 350,
  "createdAt": "2026-07-02T12:30:46Z"
}
```

## Validation And Errors

- `limit`이 없으면 50을 사용한다.
- `limit`이 1보다 작거나 100보다 크면 `400 BAD_REQUEST`를 반환한다.
- `startingAfter`가 파싱되지 않으면 `400 BAD_REQUEST`를 반환한다.
- 존재하지 않는 organization 또는 접근 권한이 없는 organization은 기존 정책처럼 `404` 또는 `403`을 따른다.
- 조회 API는 side effect를 만들지 않는다.

## Concurrency Notes

Cursor pagination은 offset pagination보다 동시 삽입에 안정적이다.

- 새 analysis가 목록 첫 페이지 앞에 추가되어도, 이미 받은 `nextCursor` 이후 조회 결과는 흔들리지 않는다.
- 같은 `createdAt` 값을 가진 row가 있어도 `id desc` tie-breaker로 순서가 안정적이다.
- 삭제나 hard delete가 있으면 항목 수가 줄 수 있지만, 다음 cursor 조회 자체는 유지된다.

Webhook endpoint 삭제는 이미 delivery와 연결되어 있으므로 별도 설계가 필요하다. 이번 범위에서는 기존 schema의 `endpoint_id` 연결을 기준으로 조회하고, 삭제된 endpoint의 delivery 보존 정책 변경은 다루지 않는다.

## Implementation Order

1. 공통 cursor request/response DTO와 cursor codec을 만든다.
2. `analyses` 목록 조회 API를 먼저 구현한다.
3. usage summary 조회 API를 구현한다.
4. webhook delivery 목록 조회 API를 구현한다.
5. webhook attempt 목록 조회 API를 구현한다.
6. 기존 webhook endpoint 목록에 `enabled` 필터를 추가한다.

가장 먼저 `analyses` 목록 조회를 구현하는 이유는 developer console의 중심 화면이고, cursor pagination 공통 규격을 검증하기 가장 적합하기 때문이다.

## Testing Strategy

- `limit` 기본값과 최대값 검증
- 잘못된 cursor의 `400 BAD_REQUEST`
- `createdAt desc, id desc` 정렬 검증
- 같은 timestamp를 가진 row에서 중복/누락 없이 다음 페이지 조회
- status/date/apiKey 필터 조합 검증
- 조직 멤버가 아닌 사용자의 조회 차단
- usage summary의 `remainingCount` 계산 검증
- webhook delivery/attempt가 organization boundary를 넘지 않는지 검증
