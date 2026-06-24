# Realillust API 서비스 MVP 설계

작성일: 2026-06-24

## 목적

Realillust는 먼저 개인 사용자/API 개발자용 MVP로 시작한다. 하지만 이후 제품 방향에는 공모전 관리자, 기관, 심사팀, 운영 리포트, 조직 단위 워크스페이스가 포함될 가능성이 높다. 따라서 첫 버전은 단순한 개인 콘솔처럼 보이더라도, 내부 데이터 소유권은 처음부터 `organization_id` 중심으로 잡는다.

이 문서의 목표는 다음을 정리하는 것이다.

- API 서비스에 필요한 주요 구성 요소
- 현재 MVP에서 구현할 범위
- 나중에 공모전 관리자/팀 기능으로 확장할 수 있는 구조
- 도메인 의존 관계와 구현 우선순위
- Kotlin Spring 코드베이스에서 도메인 영역을 나누는 방식

## 참고 자료

- Copyleaks API Overview: https://docs.copyleaks.com/using-the-apis/overview
- Copyleaks Authentication: https://docs.copyleaks.com/using-the-apis/authentication
- Copyleaks Rate Limits: https://docs.copyleaks.com/using-the-apis/rate-limits
- Copyleaks Webhooks: https://docs.copyleaks.com/using-the-apis/webhooks
- Copyleaks API Errors: https://docs.copyleaks.com/using-the-apis/api-errors
- Appcues Product-led Onboarding: https://www.appcues.com/blog/product-led-onboarding
- Userflow Product-led Onboarding Best Practices: https://www.userflow.com/best-practices/product-led-onboarding
- Stonly SaaS Onboarding Best Practices: https://stonly.com/blog/saas-onboarding-best-practices/
- 현재 Realillust 인증 설계: `docs/superpowers/specs/2026-06-22-auth-cookie-oauth-design.md`
- 현재 inspection 기획 기록: `docs/superpowers/specs/2026-06-23-inspection-module-planning-notes.md`
- 현재 guest rate limit 기획: `docs/superpowers/specs/2026-06-23-guest-ai-rate-limit-planning.md`

대화 중 참고한 외부 제품은 Copyleaks, Hive, Reality Defender다. 공통적으로 API key, webhook, plan/limit, usage, settings는 개인 계정 자체보다 account/workspace/organization 같은 상위 컨텍스트에 묶인다. Hive는 `personal organization`을 명시적으로 보여주고, Reality Defender도 `Organization details`, API keys/webhooks, plan, seat 개념을 제공한다.

## 제품 단계

```mermaid
flowchart TD
    S0["현재 기반\nAuth / User / OAuth session"] --> S1["1단계\n개인 API 콘솔 MVP"]
    S1 --> S2["2단계\n공모전 관리자 워크스페이스"]
    S2 --> S3["3단계\n팀 / 엔터프라이즈"]

    S1 --> A["Personal organization\nProfile onboarding\nAPI key\nWebhook\n월간 무료 검사량\nDashboard"]
    S2 --> B["공모전 프로젝트\n관리자/심사자 역할\n응모작 검사 이력\n운영 리포트"]
    S3 --> C["멤버 초대\n권한 세분화\n결제 또는 계약 플랜\nSSO\n감사 로그"]
```

이 문서의 구현 대상은 1단계다. 2단계와 3단계는 지금 구현하지 않지만, 1단계의 소유권 모델이 나중에 크게 깨지지 않도록 고려한다.

## 확정된 방향

- 가입 또는 최초 OAuth 로그인 시 개인 organization을 자동 생성한다.
- 최초 사용자는 해당 organization의 `OWNER`가 된다.
- API key, webhook endpoint, usage, quota, inspection은 `organization_id`에 귀속한다.
- 첫 UI는 개인 계정 콘솔처럼 보여도 된다. organization 관리 UI를 크게 노출할 필요는 없다.
- 결제는 MVP 범위에서 제외한다.
- 결제는 없지만 `FREE` entitlement는 둔다.
- 월간 무료 검사량은 정책값이다. 초기값은 50회로 둘 수 있지만, 애플리케이션 코드에 하드코딩하지 않는다.
- API 인증은 우선 `Authorization: Bearer ri_live_xxx` 형태의 직접 API key 인증으로 시작한다.
- Copyleaks처럼 API key를 short-lived access token으로 교환하는 방식은 후순위다.
- Webhook은 MVP에 포함한다. 단, 이벤트 종류와 delivery 기능은 작게 시작한다.
- 가입 직후 profile onboarding을 진행한다. 사용자가 어디서 알게 됐는지, 어떤 사용자 유형인지, 어떤 목적으로 쓰려는지를 수집한다.
- profile onboarding은 가입 트랜잭션에 묶지 않는다. 미완료 사용자는 로그인 후 dashboard가 아니라 onboarding 페이지로 이동시킨다.
- 팀 초대, 여러 organization 전환, 공모전 생성, 역할 세분화는 후순위다.

## MVP 범위

### 포함

- `organizations`
- `organization_members`
- `organization_entitlements`
- `api_keys`
- `webhook_endpoints`
- `webhook_deliveries`
- `monthly_usage_counters`
- `inspections`
- `onboarding_profiles`
- public API key 인증
- 월간 quota 확인
- 기본 rate limit
- public API error format
- profile onboarding 상태 확인/제출 API
- dashboard summary API

논리 모델에는 `entitlement`, `usage`, `webhook`을 별도 개념으로 둔다. 다만 코드 패키지까지 처음부터 모두 최상위 모듈로 분리할 필요는 없다. MVP에서는 경계가 선명한 것부터 분리하고, 단순 정책값이나 얇은 CRUD는 가까운 모듈 안에 둘 수 있다.

### 제외

- 결제와 구독
- 이메일 멤버 초대
- 여러 organization switcher
- owner 외 세부 권한 관리
- 공모전 생성/응모작 관리
- API key scope
- IP allowlist
- service account
- SSO
- enterprise 계약 관리
- project/environment 분리
- Redis 기반 rate limit
- 고급 webhook delivery UI
- 추천인 코드/리워드
- 복잡한 온보딩 A/B 테스트

## 전체 도메인 모델

```mermaid
erDiagram
    USERS ||--o{ ORGANIZATION_MEMBERS : joins
    ORGANIZATIONS ||--o{ ORGANIZATION_MEMBERS : has
    ORGANIZATIONS ||--|| ORGANIZATION_ENTITLEMENTS : has
    ORGANIZATIONS ||--o{ API_KEYS : owns
    ORGANIZATIONS ||--o{ WEBHOOK_ENDPOINTS : owns
    ORGANIZATIONS ||--o{ INSPECTIONS : owns
    ORGANIZATIONS ||--o{ MONTHLY_USAGE_COUNTERS : tracks
    ORGANIZATIONS ||--o| ONBOARDING_PROFILES : profiles
    USERS ||--o| ONBOARDING_PROFILES : answers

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
        varchar source "WEB, API, CONTEST"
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

    ONBOARDING_PROFILES {
        bigint id PK
        bigint user_id FK
        bigint organization_id FK
        varchar acquisition_source
        varchar acquisition_source_other
        varchar user_type
        varchar user_type_other
        varchar primary_use_case
        varchar primary_use_case_other
        instant completed_at
        instant skipped_at
        instant created_at
        instant updated_at
    }
```

`CONTESTS`와 `CONTEST_SUBMISSIONS`는 MVP 스키마가 아니다. 나중에 공모전 관리자 기능을 붙일 위치를 보여주기 위한 미래 모델이다. 핵심은 공모전 기능이 추가되어도 API key, webhook, usage, inspection의 소유권을 `user_id`에서 `organization_id`로 옮기는 대형 마이그레이션을 피하는 것이다.

## 소유권 모델

API 서비스의 리소스 소유 경계는 `organization_id`다.

개인 사용자 MVP라고 해서 API key나 inspection을 곧바로 `user_id`에 붙이면 나중에 공모전 관리자, 팀, 기관 계정으로 확장할 때 소유권 이전이 필요해진다. 따라서 첫 단계부터 personal organization을 내부적으로 만들고, 모든 API 리소스는 organization에 귀속한다.

여기서 중요한 구분은 "소유권"과 "도메인 책임"이 다르다는 점이다.

- `Organization`은 소유권과 멤버십의 기준이다.
- `ApiKey`는 organization에 속하지만, organization의 단순 필드가 아니다.
- `WebhookEndpoint`, `MonthlyUsageCounter`, `Inspection`도 organization에 속하지만 각자 생명주기와 규칙이 다르다.

따라서 API key는 `Organization` aggregate 내부 컬렉션으로 넣기보다, `organizationId`를 owner로 참조하는 별도 credential aggregate로 다루는 편이 낫다. API key에는 생성, 원문 1회 노출, hash 저장, prefix 표시, 폐기, 마지막 사용 시각 갱신, 인증 principal 생성 같은 보안 규칙이 붙기 때문이다.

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

## 로그인 시 personal organization 생성

현재 OAuth 로그인 플로우는 `User`, `Account`, `Session`을 만들거나 갱신한다. 여기에 personal organization 보장 단계를 추가한다.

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

`ensurePersonalOrganization(userId)`는 멱등적이어야 한다. 사용자가 여러 번 로그인해도 personal organization이 중복 생성되면 안 된다.

## Profile Onboarding

Profile onboarding은 가입 후 사용자를 이해하기 위한 짧은 설문 단계다. API key 생성이나 첫 검사 완료 같은 product onboarding checklist와 구분한다.

실무적으로는 가입 단계의 마찰을 줄이고, 가입 직후 2-3개 질문으로 role/use case를 수집한 뒤, 그 답변을 첫 화면이나 가이드에 반영하는 방식이 흔하다. Appcues는 onboarding 질문을 2-3개로 제한하고, 인구통계보다 목표나 use case를 물으며, 답변이 실제 제품 경험에 반영되어야 한다고 설명한다. Userflow도 onboarding을 단순 제품 투어가 아니라 activation과 retention을 위한 시스템으로 본다. Stonly 역시 새 사용자가 제품에서 무엇을 얻으려는지 직접 선택하게 해 onboarding path를 나누는 접근을 권장한다.

Realillust MVP에서는 추천인 코드를 제외하고 다음 세 가지만 수집한다.

```text
acquisitionSource: 어디서 알게 됐는가
userType: 어떤 사용자 유형인가
primaryUseCase: 어떤 목적으로 쓰려는가
```

추천 enum:

```text
acquisitionSource:
- SEARCH
- SOCIAL
- COMMUNITY
- FRIEND_OR_COLLEAGUE
- SCHOOL
- EVENT
- AD
- OTHER

userType:
- STUDENT
- CREATOR
- DEVELOPER
- EDUCATOR
- CONTEST_ADMIN
- COMPANY
- OTHER

primaryUseCase:
- AI_IMAGE_DETECTION
- CONTEST_SCREENING
- PORTFOLIO_VERIFICATION
- API_INTEGRATION
- RESEARCH
- OTHER
```

각 질문에는 `OTHER` 선택 시 자유 입력 필드를 둔다. 자유 입력은 분석용 보조 데이터이므로 핵심 분기 로직은 enum 기반으로 유지한다.

### Onboarding 라우팅

가입 또는 로그인 후 프론트는 `/api/v1/onboarding/profile/status`를 호출한다. `completed=false`이면 dashboard가 아니라 onboarding 페이지로 이동시킨다.

```mermaid
flowchart TD
    Login["OAuth login success"] --> Status["GET /api/v1/onboarding/profile/status"]
    Status -->|completed=false| OnboardingPage["Profile onboarding page"]
    Status -->|completed=true| Dashboard["Dashboard"]
    OnboardingPage --> Submit["POST /api/v1/onboarding/profile"]
    Submit --> Dashboard
```

온보딩 미완료 상태에서도 서버 인증은 유효하다. 다만 프론트 라우팅에서 주요 콘솔 화면 진입 전에 onboarding 완료를 요구한다. public API key가 아직 없으므로 API 사용 자체에는 영향이 없다.

프론트 라우팅만으로도 UX는 만들 수 있지만, 우회 호출을 막으려면 서버에서도 콘솔 mutation에 가드를 두는 편이 낫다. MVP에서는 최소한 API key 생성, webhook 설정, public inspection 실행 같은 핵심 시작 액션 전에 `onboarding_required` 오류를 반환할 수 있게 한다. 단, status 조회와 onboarding 제출 API는 항상 허용한다.

### 트랜잭션 경계

가입 트랜잭션에는 `User`, `Account`, personal `Organization`, `OrganizationMember`, `OrganizationEntitlement`, `Session` 생성만 포함한다. `OnboardingProfile` 답변 저장은 별도 제출 트랜잭션에서 처리한다.

```mermaid
sequenceDiagram
    actor Browser as Browser
    participant Auth as AuthService
    participant Onboarding as OnboardingProfileService
    participant DB as PostgreSQL

    Browser->>Auth: OAuth login
    Auth->>DB: create or update user/account/org/entitlement/session
    Auth-->>Browser: login success
    Browser->>Onboarding: GET profile status
    Onboarding->>DB: find profile by userId + organizationId
    Onboarding-->>Browser: completed=false
    Browser->>Onboarding: POST profile answers
    Onboarding->>DB: save onboarding profile
    Onboarding-->>Browser: completed=true
```

이렇게 나누는 이유:

- 사용자가 로그인 후 온보딩 화면에서 이탈해도 계정과 organization은 정상 상태여야 한다.
- 온보딩 질문은 제품/마케팅 판단에 따라 바뀔 수 있으므로 가입 핵심 불변식과 분리한다.
- 답변 저장 실패가 로그인 실패로 이어지면 가입 전환율과 장애 범위가 나빠진다.
- 나중에 질문 버전, A/B 테스트, 세그먼트별 가이드로 확장하기 쉽다.

### API 예시

```http
GET /api/v1/onboarding/profile/status
```

```json
{
  "completed": false,
  "skipped": false
}
```

```http
POST /api/v1/onboarding/profile
```

```json
{
  "acquisitionSource": "COMMUNITY",
  "acquisitionSourceOther": null,
  "userType": "STUDENT",
  "userTypeOther": null,
  "primaryUseCase": "CONTEST_SCREENING",
  "primaryUseCaseOther": null
}
```

MVP에서는 skip을 허용하지 않는 것을 기본으로 한다. 다만 DB에는 `skipped_at`을 둬서 운영 중 마찰이 크다고 판단되면 쉽게 skip 정책을 열 수 있게 한다.

## API 인증

MVP에서는 직접 API key bearer 인증을 사용한다.

```text
Authorization: Bearer ri_live_xxx
```

저장 규칙:

- 원문 API key는 생성 시 한 번만 보여준다.
- DB에는 원문이 아니라 hash만 저장한다.
- 화면 표시와 조회 힌트를 위해 secret이 아닌 `key_prefix`를 저장한다.
- 마지막 사용 시각 `last_used_at`을 저장한다.
- 삭제 대신 `revoked_at`으로 폐기 상태를 표현한다.

Copyleaks는 장기 API key를 임시 access token으로 교환한 뒤 bearer token으로 요청하는 구조를 사용한다. 그 방식은 보안상 장점이 있지만, MVP에서는 SDK와 서버 구현이 더 단순한 직접 bearer API key 방식으로 시작한다.

API key의 도메인 위치:

```mermaid
flowchart LR
    Org["Organization\n소유권/멤버십"] --> Key["ApiKey\nCredential aggregate"]
    Key --> Authn["Public API Authentication"]
    Key --> Audit["last_used_at / revoked_at"]
    Key --> Future["future: scope / expiry / rotation / IP allowlist"]
```

`ApiKey`를 `Organization` 패키지 안에 넣으면 처음에는 단순해 보이지만, 인증 필터, key hash, rate-limit subject, key rotation 같은 보안 책임이 커질수록 organization 모듈이 비대해진다. 반대로 `credential` 또는 `apikey` 모듈로 두면 organization은 "누가 무엇을 소유하는가"에 집중하고, API 인증은 독립적으로 테스트할 수 있다.

## API key 제한

API key 개수 제한은 MVP의 핵심 과금 기능이 아니다. 보안과 운영 편의성을 위한 가드레일이다.

추천 기본값:

```text
api_key_limit = 5
```

이 값은 코드가 아니라 `organization_entitlements`에 둔다. 개인 개발자가 local, development, production, test, rotation 용도로 나누어 쓰기에는 5개 정도가 충분하고, 무제한 생성으로 인한 추적 어려움도 줄일 수 있다.

## Quota와 Rate Limit

Quota와 rate limit은 역할이 다르다.

```text
Monthly quota: 이번 달에 총 몇 번 검사할 수 있는가.
Rate limit: 짧은 시간에 얼마나 빠르게 요청할 수 있는가.
```

MVP quota:

```text
plan_code = FREE
monthly_scan_limit = 50
```

50이라는 숫자는 초기 정책값이다. 나중에 바뀔 수 있으므로 코드에 박지 않고 entitlement 또는 seed/config 기반으로 읽는다.

MVP rate limit:

- public API 요청에 기본 보호용 limit을 둔다.
- organization 또는 API key 기준으로 추적한다.
- 초과 시 `429 Too Many Requests`를 반환한다.
- 현재 Redis를 운영하지 않으므로 초기에는 PostgreSQL 기반으로 시작할 수 있다.
- rate-limit 저장소는 port로 추상화해서 나중에 Redis로 교체할 수 있게 한다.

Copyleaks는 account 기준 기본 rate limit, endpoint별 더 엄격한 제한, login endpoint의 별도 제한, `429` 발생 시 exponential backoff를 문서화한다. Realillust도 public API 문서에서 비슷하게 예측 가능한 정책을 제공해야 한다.

## Public Inspection API

public inspection API는 API key로 organization을 식별한다. 이후 quota 확인, 파일 검증, worker 호출, metadata 저장, usage 증가, webhook delivery 생성을 수행한다.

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

기존 inspection 기획처럼 원본 이미지는 장기 저장하지 않는다. `inspections`에는 소유권, status, 파일 metadata, 처리 시간, 오류 코드, 완료 시각 같은 운영 metadata만 저장한다.

## Webhook

MVP webhook 이벤트:

```text
inspection.completed
inspection.failed
```

Webhook endpoint 규칙:

- endpoint는 organization에 귀속한다.
- 운영 환경에서는 HTTPS URL만 허용한다.
- endpoint별 secret을 생성한다.
- delivery payload에는 event id와 inspection id를 포함한다.
- 수신자는 중복 delivery를 받을 수 있으므로 idempotent하게 처리해야 한다.
- timeout 또는 5xx 실패는 제한된 횟수로 재시도한다.

Copyleaks 문서는 public HTTPS endpoint, shared secret 또는 certificate 검증, at-least-once delivery, retry, idempotency를 강조한다. Realillust도 같은 신뢰 모델을 따른다. 단, 첫 구현은 작게 시작한다.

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

브라우저 앱 내부 응답과 별개로, public API 클라이언트에는 안정적인 오류 형식이 필요하다.

권장 형식:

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

초기 error type:

- `invalid_request_error`
- `authentication_error`
- `onboarding_required`
- `quota_error`
- `rate_limit_error`
- `api_error`

Copyleaks도 type, code/id, message, optional details를 포함하는 구조화된 error response를 사용한다. Realillust도 이 패턴을 따른다.

## Dashboard MVP

대시보드는 전체 관리자 도구가 아니라, 개인 API 사용자가 현재 통합 상태와 사용량을 빠르게 보는 화면이다.

```mermaid
flowchart LR
    Dashboard["Dashboard"] --> A["Monthly scans left"]
    Dashboard --> B["Scans used this month"]
    Dashboard --> C["Recent inspections"]
    Dashboard --> D["API keys"]
    Dashboard --> E["Webhook status"]
    Dashboard --> F["Recent errors"]
```

추천 카드:

- 이번 달 남은 검사 수
- 이번 달 사용 검사 수
- 최근 inspection 이력
- API key 개수와 최근 사용 시각
- Webhook 활성 상태와 최근 실패
- 최근 API 오류

공모전별 리포트는 후순위다.

## 의존 관계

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
    Onboarding["Profile Onboarding"] --> Dashboard

    Org --> FutureContest["Future Contest Workspace"]
    FutureContest --> FutureRoles["Admin / Reviewer Roles"]
    FutureContest --> FutureReports["Contest Reports"]
```

## 구현 우선순위

```mermaid
flowchart TD
    P0["0. Existing Auth/User stable"] --> P1["1. Organization / Member"]
    P1 --> P2["2. Free Entitlement"]
    P2 --> P3["3. Profile Onboarding"]
    P3 --> P4["4. API Key"]
    P2 --> P5["5. Monthly Usage / Quota"]
    P4 --> P6["6. Public Inspection API"]
    P5 --> P6
    P6 --> P7["7. Inspection Metadata"]
    P7 --> P8["8. Dashboard Summary"]
    P1 --> P9["9. Webhook Endpoint"]
    P7 --> P10["10. Webhook Delivery"]
    P9 --> P10
    P6 --> P11["11. Rate Limit"]
    P6 --> P12["12. Public API Error Format"]
    P8 --> P13["13. Future Contest Model"]
```

추천 구현 순서:

1. organization과 organization member 도메인을 추가한다.
2. OAuth 로그인 시 personal organization을 보장한다.
3. free entitlement 모델과 기본 정책 생성을 추가한다.
4. profile onboarding 상태 확인/제출 API를 추가한다.
5. 프론트가 onboarding 미완료 사용자를 onboarding 페이지로 보내도록 한다.
6. API key 생성, 목록, 폐기를 추가한다.
7. monthly usage counter와 quota check를 추가한다.
8. public API key 인증을 inspection 요청에 연결한다.
9. inspection metadata를 저장한다.
10. dashboard summary endpoint를 추가한다.
11. webhook endpoint 관리 기능을 추가한다.
12. webhook delivery와 retry를 추가한다.
13. public API 기본 rate limit을 추가한다.
14. public API error response를 정리한다.

## Kotlin Spring 도메인 분리

현재 코드베이스는 `auth`, `user`, `inspection`, `common` 패키지로 나뉘어 있고, 각 기능은 대체로 `domain`, `application`, `infra`, `presentation` 계층을 가진다. 새 기능도 이 패턴을 유지한다.

다만 문서의 논리 도메인과 실제 패키지 수를 1:1로 맞출 필요는 없다. MVP에서는 패키지 수를 줄이고, 분리 기준이 생겼을 때 자연스럽게 빼내는 방식이 더 현실적이다.

### 분리 판단 기준

도메인 또는 패키지를 분리할 만한 신호:

- 고유한 생명주기가 있다.
- 고유한 불변식이 있다.
- 별도 인증/권한/보안 규칙이 있다.
- 다른 모듈에서 재사용되는 application service가 된다.
- 저장소, 외부 client, background job 같은 infra가 독립적으로 붙는다.
- 변경 이유가 organization/member 관리와 다르다.

반대로 다음에 해당하면 처음에는 합쳐도 된다.

- 단순 정책값 조회에 가깝다.
- CRUD가 얇고 독립 규칙이 거의 없다.
- 하나의 use case 안에서만 쓰인다.
- 분리했을 때 interface와 repository만 늘고 테스트 이득이 작다.

### 추천 MVP 상위 패키지

```text
com.realillust.organization
com.realillust.credential
com.realillust.inspection
com.realillust.onboarding
com.realillust.dashboard
com.realillust.common
```

각 패키지의 책임:

- `organization`: organization, member, role, personal organization 생성
- `credential`: API key 생성/검증/폐기, API key 인증 principal
- `inspection`: 이미지 검사 요청, worker 호출, inspection metadata, usage counter, quota check
- `inspection.webhook`: endpoint 관리, delivery 생성/재시도
- `onboarding`: 가입 이후 유입 경로, 사용자 유형, 사용 목적 수집
- `dashboard`: 여러 도메인의 read model을 조합하는 조회 전용 API
- `common`: 공통 예외, 응답, 보안, JPA audit, clock/hash 등 공통 유틸리티

`entitlement`, `usage`, `webhook`은 논리적으로는 분리된 개념이지만, 첫 구현에서는 독립 최상위 패키지로 만들지 않는 것을 추천한다. 아래 기준에 도달하면 분리한다.

| 개념 | MVP 위치 | 나중에 분리하는 시점 |
| --- | --- | --- |
| `entitlement` | `organization.domain` 또는 `organization.application` | 결제, 계약 플랜, 기능별 권한, seat 제한이 들어올 때 |
| `usage` | `inspection.application` | 웹/API/공모전 사용량을 공통 차감하거나 집계 쿼리가 커질 때 |
| `webhook` | `inspection.webhook` | 이벤트 종류가 늘고 retry worker, 서명 검증, delivery 조회 UI가 커질 때 |
| `rateLimit` | `credential.application` 또는 `common.security` port | Redis/분산 rate limit, endpoint별 정책, customer tier별 정책이 필요할 때 |

### Aggregate 기준

```mermaid
flowchart TD
    Organization["Organization aggregate\nname/type/owner/member"] --> OrgEnt["OrganizationEntitlement\nMVP에서는 organization 근처"]
    Organization --> Credential["ApiKey aggregate\ncredential package"]
    Organization --> Inspection["Inspection aggregate\ninspection package"]
    Organization --> Webhook["WebhookEndpoint aggregate\nMVP에서는 inspection 하위 가능"]
    Organization --> Onboarding["OnboardingProfile\nprofile onboarding package"]
    Inspection --> Usage["MonthlyUsageCounter\nMVP에서는 inspection 근처"]
    Inspection --> Delivery["WebhookDelivery\nwebhook 하위"]
```

권장 aggregate 경계:

- `Organization`: organization 이름, type, member, role, personal organization 생성 규칙을 가진다.
- `OrganizationEntitlement`: 지금은 `FREE` 정책 row에 가깝다. 결제가 없으므로 독립 도메인으로 과하게 키우지 않는다.
- `ApiKey`: organization을 owner로 참조하는 credential aggregate다. security/authentication 책임 때문에 분리 가치가 높다.
- `Inspection`: 실제 검사 요청과 결과 metadata의 중심 aggregate다.
- `MonthlyUsageCounter`: usage 자체가 제품의 핵심이라기보다 inspection을 수행하기 위한 quota 보조 모델이다.
- `WebhookEndpoint`/`WebhookDelivery`: inspection 결과 이벤트 발행을 위한 integration 모델이다.
- `OnboardingProfile`: 가입 핵심 불변식이 아니라 사용자 세그먼트와 사용 목적을 저장하는 profile aggregate다.

## 패키지 구조 예시

```text
com.realillust.organization
  domain
    Organization.kt
    OrganizationMember.kt
    OrganizationRole.kt
    OrganizationType.kt
  application
    OrganizationService.kt
    OrganizationRepository.kt
    OrganizationMemberRepository.kt
  infra.persistence
    OrganizationJpaRepository.kt
    OrganizationRepositoryImpl.kt
  presentation
    OrganizationV1Controller.kt

com.realillust.credential
  domain
    ApiKey.kt
  application
    ApiKeyService.kt
    ApiKeyRepository.kt
    ApiKeyGenerator.kt
    ApiKeyHasher.kt
    ApiKeyAuthenticator.kt
  infra.persistence
    ApiKeyJpaRepository.kt
    ApiKeyRepositoryImpl.kt
  presentation
    ApiKeyV1Controller.kt

com.realillust.inspection
  domain
    Inspection.kt
    InspectionSource.kt
    InspectionStatus.kt
    MonthlyUsageCounter.kt
    UsagePeriod.kt
  application
    InspectionService.kt
    QuotaService.kt
    UsageService.kt
    InspectionRepository.kt
    MonthlyUsageRepository.kt
  infra.client
    ImageAnalysisWorkerClient.kt
  infra.persistence
    InspectionJpaRepository.kt
    MonthlyUsageJpaRepository.kt
  presentation
    InspectionV1Controller.kt

com.realillust.onboarding
  domain
    OnboardingProfile.kt
    AcquisitionSource.kt
    OnboardingUserType.kt
    PrimaryUseCase.kt
  application
    OnboardingProfileService.kt
    OnboardingProfileRepository.kt
  infra.persistence
    OnboardingProfileJpaRepository.kt
    OnboardingProfileRepositoryImpl.kt
  presentation
    OnboardingV1Controller.kt

com.realillust.inspection.webhook
  domain
    WebhookEndpoint.kt
    WebhookDelivery.kt
    WebhookEventType.kt
    WebhookDeliveryStatus.kt
  application
    WebhookEndpointService.kt
    WebhookDeliveryService.kt
    WebhookEndpointRepository.kt
    WebhookDeliveryRepository.kt
  infra.client
    WebhookHttpClient.kt
  infra.persistence
    WebhookEndpointJpaRepository.kt
    WebhookDeliveryJpaRepository.kt
  presentation
    WebhookV1Controller.kt

com.realillust.dashboard
  application
    DashboardQueryService.kt
  presentation
    DashboardV1Controller.kt
```

## 모듈 간 의존 방향

도메인 간 직접 JPA 관계를 많이 만들기보다, 현재 코드처럼 id 기반 참조를 우선 사용한다. 예를 들어 `ApiKey`는 `organizationId: Long`을 가진다. `Inspection`도 `organizationId`, `apiKeyId`, `requestedByUserId`를 가진다.

```mermaid
flowchart TD
    Presentation["presentation"] --> Application["application"]
    Application --> Domain["domain"]
    Application --> Ports["repository/client ports"]
    Infra["infra.persistence / infra.client"] --> Ports
    Infra --> Domain

    Auth["auth"] --> Organization["organization"]
    Credential["credential"] --> Organization
    Credential --> Entitlement["organization entitlement"]
    Inspection["inspection"] --> Credential
    Inspection --> Organization
    Inspection --> Quota["quota/usage inside inspection"]
    Inspection --> Webhook["inspection.webhook"]
    Onboarding["onboarding"] --> Organization
    Onboarding --> AuthUser["user id from security principal"]
    Dashboard["dashboard"] --> Organization
    Dashboard --> Onboarding
    Dashboard --> Credential
    Dashboard --> Inspection
    Dashboard --> Webhook
```

방향성 원칙:

- `organization`은 core ownership 모듈이다.
- `credential`, `inspection`, `webhook`, `usage`는 organization id를 참조한다.
- `dashboard`는 조회 조합 모듈이므로 여러 모듈을 읽을 수 있지만, 비즈니스 상태 변경은 하지 않는다.
- `inspection`은 quota와 usage를 사용하지만, billing이나 contest를 알면 안 된다.
- future `contest`는 inspection에 강하게 침투하지 않고 `contest_submission_id` 또는 별도 join으로 연결한다.
- `auth`는 로그인 직후 personal organization 보장만 호출한다. API key 인증까지 `auth`에 넣지 않는다.
- public API key 인증은 `credential`의 책임이고, 브라우저 JWT/cookie 인증은 기존 `auth`의 책임이다.
- `onboarding`은 가입 핵심 트랜잭션에 끼지 않고, 로그인 이후 사용자 프로파일 수집을 담당한다.
- `dashboard`는 onboarding 완료 여부를 읽을 수 있지만, onboarding 답변을 수정하지 않는다.

## Application Service 경계

주요 application service는 다음 경계를 가진다.

```mermaid
flowchart TD
    OAuth["AuthService.handleOAuth2Login"] --> EnsureOrg["OrganizationService.ensurePersonalOrganization"]
    LoginRedirect["Frontend after login"] --> OnboardingStatus["OnboardingProfileService.getStatus"]
    OnboardingStatus --> RouteOnboarding["Route to onboarding if incomplete"]

    CreateKey["ApiKeyService.createKey"] --> EntitlementCheck["OrganizationEntitlement check"]
    CreateKey --> KeyHash["ApiKeyGenerator / Hasher"]

    Inspect["InspectionService.inspect"] --> AuthenticateKey["ApiKeyAuthenticator.authenticate"]
    Inspect --> QuotaCheck["QuotaService.reserveOrConsume"]
    Inspect --> Worker["ImageAnalysisWorkerClient"]
    Inspect --> SaveInspection["InspectionRepository.save"]
    Inspect --> Usage["UsageService.increment"]
    Inspect --> WebhookDelivery["WebhookDeliveryService.enqueue"]

    Dashboard["DashboardQueryService.getOverview"] --> UsageRead["Usage read"]
    Dashboard --> KeyRead["API key read"]
    Dashboard --> WebhookRead["Webhook read"]
    Dashboard --> InspectionRead["Inspection read"]
    Dashboard --> OnboardingRead["Onboarding status read"]
```

`InspectionService`가 너무 커지지 않도록 다음 책임을 분리한다.

- API key 인증: `ApiKeyAuthenticator`
- quota 판단: `QuotaService`
- usage 증가/복구: `UsageService`
- worker 호출: `ImageAnalysisWorkerClient`
- webhook delivery 생성: `WebhookDeliveryService`
- inspection metadata 저장: `InspectionRepository`

초기에는 `QuotaService`, `UsageService`, `WebhookDeliveryService`가 `inspection` 패키지 안에 있어도 된다. 중요한 것은 class 책임을 나누는 것이고, 최상위 패키지 분리는 두 번째 문제다.

## 합칠 것과 분리할 것

MVP에서 합치는 편이 나은 것:

- `entitlement`는 `organization` 근처에 둔다. 지금은 plan row와 limit 값 관리가 전부다.
- `usage`는 `inspection` 근처에 둔다. 사용량 증가는 inspection 성공/예약과 강하게 묶인다.
- `webhook`은 `inspection.webhook` 하위로 시작한다. 첫 이벤트가 inspection 결과뿐이기 때문이다.
- `rateLimit`은 public API 보호 장치로 시작한다. 별도 도메인보다는 port/interface와 구현체로 둔다.

MVP부터 분리하는 편이 나은 것:

- `organization`은 분리한다. 모든 리소스의 소유권 기준이며 future contest/team 확장의 중심이다.
- `credential`은 분리한다. API key는 보안 규칙과 인증 흐름이 별도로 커질 가능성이 높다.
- `inspection`은 분리한다. 제품의 핵심 행위이며 worker 연동, 결과 metadata, quota/usage와 연결된다.
- `onboarding`은 분리한다. 가입 핵심 데이터가 아니라 사용자 세그먼트/사용 목적 수집이며 질문 변경 가능성이 높다.
- `dashboard`는 조회 조합 전용으로 분리한다. 여러 도메인을 읽지만 상태 변경은 하지 않는다는 경계를 명확히 한다.

나중에 독립 최상위 도메인으로 승격할 후보:

- `billing`: 결제, subscription, invoice, plan 변경이 실제로 들어올 때
- `webhook`: inspection 외 이벤트가 생기고 delivery/retry 운영 화면이 커질 때
- `usage`: 공모전, 웹 업로드, API 사용량을 공통 meter로 집계할 때
- `contest`: 공모전 관리자, 응모작, 심사자, 리포트가 MVP 이후 핵심 기능이 될 때

## Future Contest 확장

나중에 공모전 관리자 기능이 추가되면 organization 아래에 contest/project를 붙인다.

```mermaid
flowchart TD
    Org["Organization"] --> Contest["Contest / Project"]
    Contest --> Submission["Contest Submission"]
    Submission --> Inspection["Inspection"]
    Contest --> Roles["Contest Admin / Reviewer Roles"]
    Contest --> Reports["Contest Reports"]
    Inspection --> Evidence["Detection Evidence / Metadata"]
```

MVP에서는 contest를 만들지 않는다. 다만 `inspections.source`를 `WEB`, `API`, `CONTEST`처럼 열어두면 나중에 contest submission과 연결하기 쉽다. 초기 구현에서 공모전 기능이 없더라도 enum 값 자체는 미리 둘 수 있고, 실제 사용은 후순위로 남긴다.

## 나중에 결정할 질문

- 웹 업로드와 API 업로드가 같은 월간 quota를 공유할 것인가?
- quota는 worker 성공 시 차감할 것인가, worker 호출 전에 예약하고 시스템 실패 시 복구할 것인가?
- webhook retry는 API 프로세스 내부 스케줄러로 시작할 것인가, 별도 worker로 분리할 것인가?
- rate limit은 quota 확인 전과 후 중 어디에서 적용할 것인가?
- `WEB` inspection도 항상 organization context를 요구할 것인가?
- 공모전 기능이 추가되면 contest별 quota를 둘 것인가, organization quota를 공유할 것인가?
- profile onboarding을 장기적으로 필수로 유지할 것인가, skip 가능한 단계로 바꿀 것인가?
- onboarding 답변을 dashboard 카드/추천 가이드에 어느 정도 반영할 것인가?

## 설계 요약

Realillust는 MVP부터 organization 중심 API 서비스 모델을 사용한다. 첫 organization은 개인용이고 UI에서 크게 드러나지 않아도 된다. 하지만 API key, webhook, 월간 quota, usage, dashboard, future contest workspace의 안정적인 소유 단위가 된다.

가입 이후에는 별도 profile onboarding으로 유입 경로, 사용자 유형, 사용 목적을 수집한다. 이 정보는 가입 불변식이 아니므로 가입 트랜잭션과 분리하고, 미완료 사용자는 프론트 라우팅에서 onboarding 페이지로 보낸다.

이 구조는 초기 개인 API 콘솔을 빠르게 만들면서도, 나중에 공모전 관리자와 팀 단위 운영으로 확장할 때 `user_id` 소유권을 `organization_id`로 옮기는 큰 마이그레이션을 피하게 해준다.
