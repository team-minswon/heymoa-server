# Acceptance Test Flows Design

## 목표

사용자 대시보드와 고객 개발자 API의 큰 흐름을 `acceptance` 패키지에서 검증한다. 기존 `DocsTest`는 API 문서 계약, 기존 `E2eTest`는 단일 API 또는 좁은 동작 검증에 집중하고, `AcceptanceTest`는 여러 API와 DB에 저장된 비동기 작업 처리 흐름을 함께 검증한다.

## 테스트 분류

- `*DocsTest`: Spring REST Docs/OpenAPI 생성을 위한 단일 endpoint 계약 테스트.
- `*E2eTest`: 실제 Spring context, Security, Filter, DB를 사용하는 좁은 endpoint 동작 테스트.
- `*AcceptanceTest`: 사용자가 달성하려는 목표를 기준으로 여러 API, DB side effect, application handler tick을 연결하는 흐름 테스트.

## 패키지와 이름

Acceptance test는 `src/test/kotlin/com/realillust/acceptance`에 둔다.

- `UserDashboardAcceptanceTest`
- `DeveloperApiAnalysisAcceptanceTest`
- `DeveloperApiIdempotencyAcceptanceTest`
- `AnalysisJobLifecycleAcceptanceTest`
- `WebhookDeliveryAcceptanceTest`
- `DeveloperApiQuotaAcceptanceTest`
- `DeveloperApiRateLimitAcceptanceTest`
- `UsageReservationCleanupAcceptanceTest`

이번 라운드는 첫 구조를 고정하기 위해 `UserDashboardAcceptanceTest`, `DeveloperApiAnalysisAcceptanceTest`, `AnalysisJobLifecycleAcceptanceTest`를 우선 구현한다. 이후 멱등성, quota, rate limit, webhook delivery, usage cleanup 흐름을 같은 패키지에 추가한다.

## Scheduler 처리 방식

실제 `@Scheduled` 실행을 기다리지 않는다. 테스트는 scheduler가 호출하는 application handler를 직접 호출한다.

- analysis job: `AnalysisJobHandler.processDueJobs(limit)`
- webhook delivery: `WebhookDeliveryHandler.deliverDue(limit)`
- usage cleanup: `AnalysisUsageHandler.expireStaleReservations(limit)`

이 방식은 “DB에 저장된 작업을 다음 tick에서 처리하면 전체 상태가 맞게 변한다”를 빠르고 안정적으로 검증한다.

## 테스트 코드 스타일

테스트 메서드명과 실제 API를 호출하는 helper 메서드명은 한글로 작성한다. fixture 생성, DB 보조 조회, 내부 상태 assertion 같은 비 API helper와 지역 변수는 영어로 작성한다. 테스트 본문은 호출 순서만 읽어도 흐름을 이해할 수 있어야 한다.

예시:

```kotlin
val dashboardUser = prepareOnboardingRequiredDashboardUser("dashboard@example.com", "org_dashboard")

온보딩_프로필을_제출한다(dashboardUser.accessToken)
내_정보에서_온보딩_완료를_확인한다(dashboardUser.accessToken)
내_조직_목록을_조회해서_확인한다(dashboardUser.accessToken, dashboardUser.organization.publicId)
val apiKey = api_키를_생성한다(dashboardUser.accessToken, dashboardUser.organization.publicId, "Dashboard key")
웹훅_엔드포인트를_등록한다(dashboardUser.accessToken, dashboardUser.organization.publicId)
현재_사용량을_조회해서_확인한다(dashboardUser.accessToken, dashboardUser.organization.publicId, 0, 0)
```

## 외부 의존성

Acceptance test는 실제 HTTP 서버와 PostgreSQL을 사용한다. 단, 외부 worker와 고객사 webhook endpoint는 테스트 fake/mock으로 대체한다. 비동기 흐름의 최종 상태는 가능하면 조회 API로 검증하고, 아직 조회 API가 없는 내부 상태는 repository로 보조 검증한다.

## 우선 흐름

### UserDashboardAcceptanceTest

대시보드 사용자가 초기 설정을 완료하는 흐름을 검증한다.

```mermaid
flowchart TD
    A["사용자 생성"] --> B["온보딩 제출"]
    B --> C["내 정보 조회"]
    C --> D["조직 목록 조회"]
    D --> E["API key 생성"]
    E --> F["API key 목록 조회"]
    F --> G["Webhook endpoint 등록"]
    G --> H["Webhook endpoint 목록 조회"]
    H --> I["현재 사용량 조회"]
```

### DeveloperApiAnalysisAcceptanceTest

대시보드에서 발급한 API key로 고객 개발자가 analysis를 접수하고, 대시보드 조회 API에서 상태와 사용량을 확인하는 흐름을 검증한다.

```mermaid
flowchart TD
    A["API key 생성"] --> B["POST /v1/analyses"]
    B --> C["API key 인증"]
    C --> D["Rate limit"]
    D --> E["Idempotency"]
    E --> F["Quota reserve"]
    F --> G["Analysis + Job 생성"]
    G --> H["GET /v1/analyses/{id}"]
    H --> I["조직 analysis 목록 조회"]
    I --> J["현재 사용량 조회"]
```

### AnalysisJobLifecycleAcceptanceTest

DB에 저장된 analysis job을 handler tick으로 처리하고, 성공 시 analysis 상태, usage counter, webhook delivery가 함께 바뀌는 흐름을 검증한다.

```mermaid
flowchart TD
    A["POST /v1/analyses"] --> B["Analysis + Job + Usage reservation"]
    B --> C["AnalysisJobHandler.processDueJobs"]
    C --> D["Fake worker success"]
    D --> E["Analysis SUCCEEDED"]
    E --> F["Usage reserved 감소 / used 증가"]
    F --> G["Webhook delivery 생성"]
```

### DeveloperApiIdempotencyAcceptanceTest

같은 멱등성 키와 같은 본문은 저장된 응답을 재생하고, 같은 키와 다른 본문은 충돌로 처리되는 흐름을 검증한다.

```mermaid
flowchart TD
    A["POST /v1/analyses + Idempotency-Key"] --> B["Analysis + Job + Reservation 생성"]
    B --> C["같은 키 + 같은 본문 재시도"]
    C --> D["같은 analysisId 응답 재생"]
    B --> E["같은 키 + 다른 본문 요청"]
    E --> F["409 IDEMPOTENCY_CONFLICT"]
```

### DeveloperApiQuotaAcceptanceTest

월간 사용량 한도에 도달한 조직의 analysis 접수가 quota 단계에서 차단되는 흐름을 검증한다.

```mermaid
flowchart TD
    A["현재 월 usage_periods used_count = 100"] --> B["POST /v1/analyses"]
    B --> C["API key 인증"]
    C --> D["Rate limit 통과"]
    D --> E["Quota reserve 실패"]
    E --> F["402 QUOTA_EXCEEDED"]
```

### DeveloperApiRateLimitAcceptanceTest

짧은 테스트용 한도를 적용해 analysis API가 rate limit filter에서 차단되는 흐름을 검증한다.

```mermaid
flowchart TD
    A["같은 조직에서 연속 요청"] --> B["1번째 요청 ACCEPTED"]
    B --> C["2번째 요청 ACCEPTED"]
    C --> D["3번째 요청"]
    D --> E["429 RATE_LIMIT_EXCEEDED"]
```

### WebhookDeliveryAcceptanceTest

analysis job 성공으로 생성된 webhook delivery를 handler tick으로 고객 endpoint에 전송하고 attempt 기록을 조회하는 흐름을 검증한다.

```mermaid
flowchart TD
    A["AnalysisJobHandler 성공"] --> B["Webhook delivery PENDING"]
    B --> C["WebhookDeliveryHandler.deliverDue"]
    C --> D["Fake customer endpoint 200"]
    D --> E["Delivery SUCCEEDED"]
    E --> F["Webhook attempt 조회"]
```

### UsageReservationCleanupAcceptanceTest

오래된 RESERVED reservation을 cleanup handler가 EXPIRED로 바꾸고 usage counter를 보정하는 흐름을 검증한다.

```mermaid
flowchart TD
    A["POST /v1/analyses"] --> B["Reservation RESERVED"]
    B --> C["expires_at 과거 fixture"]
    C --> D["AnalysisUsageHandler.expireStaleReservations"]
    D --> E["Reservation EXPIRED"]
    E --> F["reserved_count 감소"]
```

## 제외 범위

- 실제 scheduler thread 대기.
- 실제 외부 worker 서버 호출.
- 실제 고객사 webhook endpoint 호출.
- 모든 후보 acceptance flow의 일괄 구현.
- 문서화 테스트 생성.
