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
- `DeveloperApiQuotaRateLimitAcceptanceTest`
- `UsageReservationCleanupAcceptanceTest`

이번 라운드는 첫 구조를 고정하기 위해 `UserDashboardAcceptanceTest`, `DeveloperApiAnalysisAcceptanceTest`, `AnalysisJobLifecycleAcceptanceTest`를 우선 구현한다.

## Scheduler 처리 방식

실제 `@Scheduled` 실행을 기다리지 않는다. 테스트는 scheduler가 호출하는 application handler를 직접 호출한다.

- analysis job: `AnalysisJobHandler.processDueJobs(limit)`
- webhook delivery: `WebhookDeliveryHandler.deliverDue(limit)`
- usage cleanup: `AnalysisUsageHandler.expireStaleReservations(limit)`

이 방식은 “DB에 저장된 작업을 다음 tick에서 처리하면 전체 상태가 맞게 변한다”를 빠르고 안정적으로 검증한다.

## 테스트 코드 스타일

테스트 메서드명과 API 호출 helper 메서드명은 한글로 작성한다. 테스트 본문은 호출 순서만 읽어도 흐름을 이해할 수 있어야 한다.

예시:

```kotlin
val 사용자 = 온보딩이_필요한_사용자를_생성한다("dashboard@example.com")
val 액세스_토큰 = 액세스_토큰을_발급한다(사용자)

온보딩_프로필을_제출한다(액세스_토큰)
내_정보에서_온보딩_완료를_확인한다(액세스_토큰)
val 조직_ID = 내_조직_목록을_조회한다(액세스_토큰)
API_키를_생성한다(액세스_토큰, 조직_ID)
웹훅_엔드포인트를_등록한다(액세스_토큰, 조직_ID)
현재_사용량을_조회한다(액세스_토큰, 조직_ID)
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

## 제외 범위

- 실제 scheduler thread 대기.
- 실제 외부 worker 서버 호출.
- 실제 고객사 webhook endpoint 호출.
- 모든 후보 acceptance flow의 일괄 구현.
- 문서화 테스트 생성.
