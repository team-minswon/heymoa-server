# API Key Management Design

작성일: 2026-06-26

## 목적

Realillust API 서비스 MVP에서 organization 단위 API key 생성, 조회, 수정, 폐기, public API 인증의 기준을 정한다.

기존 API 서비스 MVP 설계는 API key가 `organization_id`에 귀속되고 `Authorization: Bearer ...` 직접 인증을 사용한다고 정했다. 이번 설계는 그 방향을 유지하면서 key 식별자, secret 저장 방식, 콘솔 API, 조회 DAO, JPA 연관관계 사용 원칙을 구체화한다.

## 참고 맥락

- `docs/superpowers/specs/2026-06-24-api-service-mvp-design.md`
- `docs/superpowers/specs/2026-06-25-default-organization-on-signup-design.md`
- OpenAI API platform의 API key UI
  - Project 단위 API key 관리
  - key별 tracking id, masked secret, created by, last used, usage 표시
  - user-owned key와 service account key 구분
  - All, Restricted, Read Only 권한

Realillust MVP는 OpenAI의 추적성과 masked key UX는 참고하되, project, service account, key permission matrix는 구현하지 않는다.

## 결정 사항

- API key는 organization-owned 리소스다.
- `created_by_user_id`는 표시와 감사 목적의 컬럼이며 key 소유권을 user로 옮기지 않는다.
- active API key 개수 제한은 두지 않는다.
- API key scope, permission, read-only key는 MVP에서 제외한다.
- service account는 MVP에서 제외한다.
- key 삭제는 hard delete가 아니라 revoke-only로 처리한다.
- revoked key는 인증할 수 없지만 row는 usage/log 연결을 위해 유지한다.
- secret key 원문은 생성 응답에서 한 번만 반환한다.
- DB에는 secret 원문을 저장하지 않고 단방향 hash만 저장한다.
- 목록에는 원문 대신 `sk_live_...xxxx` 형식의 masked key를 표시한다.
- masked key 생성을 위해 secret 마지막 4자를 `secret_suffix`로 저장한다.
- API key 공개 식별자는 `key_id`로 부른다.
- 조회 화면은 DAO/read model로 구성한다.
- JPA entity는 진짜 필요한 경우가 아니면 `@ManyToOne` 같은 연관관계를 두지 않고 `organization_id`, `created_by_user_id` 단순 컬럼을 사용한다.
- API key 이름은 optional 입력이다. 비어 있으면 서버가 `Untitled key`로 저장한다.

## 제외 범위

- active key 개수 제한
- `sk_test_` 또는 sandbox mode
- `mode = LIVE | TEST` 컬럼
- project/environment 분리
- service account
- user-owned key 비활성화 정책
- API key scope 또는 permission matrix
- IP allowlist
- expiration 강제
- key별 quota 증가
- admin API key
- audit log 전용 API

Sandbox mode는 나중에 필요하면 별도 설계로 추가한다. 그때 `api_keys.mode`, `inspections.mode`, usage counter의 mode별 분리 여부를 함께 결정한다.

## 데이터 모델

```text
api_keys
- id bigint primary key
- key_id varchar(64) not null unique
- organization_id bigint not null references organizations(id)
- name varchar(255) not null
- secret_key_hash varchar(255) not null unique
- secret_suffix varchar(4) not null
- revoked_at timestamp with time zone null
- last_used_at timestamp with time zone null
- created_by_user_id bigint not null references users(id)
- created_at timestamp with time zone not null
- updated_at timestamp with time zone not null
```

권장 인덱스:

```text
unique (key_id)
unique (secret_key_hash)
index (organization_id, revoked_at, created_at)
index (created_by_user_id)
```

`organization_id`와 `created_by_user_id`는 FK 컬럼이지만 entity 연관관계로 매핑하지 않는다. `ApiKey` entity는 단순 id 컬럼만 가진다.

## 식별자와 Secret

### key_id

`key_id`는 사용자에게 노출되는 API key row 식별자다.

예시:

```text
key_K8Yepsv1EuYk9Hq2
```

역할:

- 콘솔 목록에서 key를 식별한다.
- usage/log/support 문의에서 secret 없이 특정 key를 지칭한다.
- revoke, rename endpoint의 path variable로 사용한다.
- 인증에는 사용하지 않는다.

### secretKey

`secretKey`는 API 요청 인증에 쓰는 비밀값이다.

예시:

```text
sk_live_<secret_key>
```

MVP에서는 모든 secret이 `sk_live_` prefix를 사용한다. prefix는 실제 secret 원문에 포함된다.

### secret_key_hash

`secret_key_hash`는 secret 원문을 단방향 hash한 값이다. 원문 복구가 아니라 같은 값인지 확인하는 용도로만 사용한다.

인증 흐름:

```text
Authorization: Bearer sk_live_xxx
-> hash(sk_live_xxx)
-> api_keys.secret_key_hash와 일치하는 row 조회
-> revoked_at is null이면 인증 성공
```

hash는 서버 설정 secret을 pepper로 사용하는 HMAC-SHA-256으로 만든다. 저장 값은 base64url 문자열로 통일한다. 이 값은 원문 복구가 아니라 동일 secret 여부 확인에만 사용한다. 애플리케이션 메모리에서 hash 값을 직접 비교하는 경로가 생기면 constant-time 비교를 사용한다.

### secret_suffix

`secret_suffix`는 secret 원문의 마지막 4자다.

목록 표시:

```text
maskedKey = "sk_live_..." + secret_suffix
```

예시:

```text
sk_live_...r4A9
```

`secret_suffix`는 인증에 사용하지 않는다. 사용자가 로컬 `.env`에 저장한 key와 콘솔 row를 대조하기 위한 표시 힌트다.

## Lifecycle

### 상태 전이

```mermaid
stateDiagram-v2
    [*] --> ACTIVE: create
    ACTIVE --> ACTIVE: rename
    ACTIVE --> ACTIVE: authenticate and update last_used_at
    ACTIVE --> REVOKED: revoke
    REVOKED --> REVOKED: rename
    REVOKED --> REVOKED: revoke again
    REVOKED --> [*]
```

`ACTIVE`와 `REVOKED`만 사용한다. 별도 `DELETED` 상태는 없다. `REVOKED` row는 인증에는 실패하지만 콘솔 조회, usage/log 연결, 감사 목적을 위해 유지한다.

### 전체 흐름

```mermaid
flowchart TD
    Start["Owner opens organization API keys"] --> Create["Create API key"]
    Create --> Normalize["Normalize blank name to Untitled key"]
    Normalize --> Generate["Generate key_id and sk_live secret"]
    Generate --> Store["Store key_id, secret_key_hash, secret_suffix"]
    Store --> ShowOnce["Return secretKey once"]
    ShowOnce --> Active["ACTIVE key"]

    Active --> List["List keys"]
    List --> Masked["Show key_id and maskedKey only"]
    Masked --> Active

    Active --> PublicCall["Public API request with Bearer secret"]
    PublicCall --> Hash["Hash incoming secret"]
    Hash --> Match{"Active hash match?"}
    Match -->|yes| Authenticated["Authenticated API principal"]
    Match -->|no| AuthError["authentication_error"]
    Authenticated --> LastUsed["Update last_used_at"]
    LastUsed --> Active

    Active --> Revoke["Revoke key"]
    Revoke --> Revoked["REVOKED key"]
    Revoked --> PublicCallAfterRevoke["Public API request with old secret"]
    PublicCallAfterRevoke --> RevokedError["authentication_error"]
    Revoked --> ListRevoked["List with status=revoked or all"]
```


생성:

1. organization membership과 owner 권한을 확인한다.
2. name이 blank면 `Untitled key`로 정규화한다.
3. `key_id`를 생성한다.
4. `secretKey = "sk_live_" + random`을 생성한다.
5. `secret_key_hash`와 `secret_suffix`를 계산한다.
6. `api_keys` row를 저장한다.
7. 생성 응답에만 원문 `secretKey`를 포함한다.

폐기:

- revoke 시 `revoked_at`을 기록한다.
- 이미 revoked인 key를 다시 revoke하면 idempotent하게 성공 처리한다.
- revoked key는 public API 인증에서 실패한다.
- row는 삭제하지 않는다.

이름 수정:

- `PATCH`는 name 변경만 지원한다.
- blank name은 `Untitled key`로 정규화한다.
- revoked key도 이름 수정은 허용할 수 있다. 목록 정리와 운영 메모 목적이며 인증 상태를 바꾸지 않는다.

### 생성 Sequence

```mermaid
sequenceDiagram
    actor Owner as Organization Owner
    participant API as ApiKeyV1Controller
    participant Service as ApiKeyService
    participant Org as OrganizationService
    participant KeyGen as ApiSecretGenerator
    participant Hash as ApiSecretHasher
    participant DB as PostgreSQL

    Owner->>API: POST /v1/organizations/{orgPublicId}/api-keys
    API->>Service: create(userId, orgPublicId, name)
    Service->>Org: requireOwner(userId, orgPublicId)
    Org-->>Service: organizationId
    Service->>Service: normalize name
    Service->>KeyGen: generate key_id and sk_live secret
    KeyGen-->>Service: key_id, secretKey
    Service->>Hash: HMAC-SHA-256(secretKey)
    Hash-->>Service: secret_key_hash
    Service->>Service: secret_suffix = last 4 chars
    Service->>DB: insert api_keys
    DB-->>Service: saved ApiKey
    Service-->>API: result with secretKey
    API-->>Owner: 201 Created with secretKey shown once
```

### 목록 조회 Sequence

```mermaid
sequenceDiagram
    actor Owner as Organization Owner
    participant API as ApiKeyV1Controller
    participant Service as ApiKeyService
    participant Org as OrganizationService
    participant Dao as ApiKeyQueryDao
    participant DB as PostgreSQL

    Owner->>API: GET /v1/organizations/{orgPublicId}/api-keys?status=active
    API->>Service: list(userId, orgPublicId, status, limit)
    Service->>Org: requireOwner(userId, orgPublicId)
    Org-->>Service: organizationId
    Service->>Dao: findItemsByOrganizationId(organizationId, status, limit)
    Dao->>DB: select api_keys join users
    DB-->>Dao: rows without secretKey
    Dao-->>Service: ApiKeyListItem rows
    Service->>Service: maskedKey = sk_live_... + secret_suffix
    Service-->>API: list response
    API-->>Owner: items with key_id and maskedKey
```

### Public API 인증 Sequence

```mermaid
sequenceDiagram
    actor Client as API Client
    participant Filter as PublicApiKeyAuthenticationFilter
    participant Hasher as ApiSecretHasher
    participant Repo as ApiKeyRepository
    participant DB as PostgreSQL
    participant Endpoint as Public Inspection API

    Client->>Filter: Authorization: Bearer sk_live_xxx
    Filter->>Filter: validate sk_live_ prefix
    Filter->>Hasher: HMAC-SHA-256(secret)
    Hasher-->>Filter: secret_key_hash
    Filter->>Repo: findActiveBySecretKeyHash(secret_key_hash)
    Repo->>DB: select where hash matches and revoked_at is null
    DB-->>Repo: ApiKey or none
    alt active key found
        Repo-->>Filter: ApiKey
        Filter->>DB: update last_used_at
        Filter->>Endpoint: principal organizationId, apiKeyId, keyId
        Endpoint-->>Client: API response
    else missing or revoked
        Repo-->>Filter: none
        Filter-->>Client: authentication_error
    end
```

### Revoke Sequence

```mermaid
sequenceDiagram
    actor Owner as Organization Owner
    participant API as ApiKeyV1Controller
    participant Service as ApiKeyService
    participant Org as OrganizationService
    participant Repo as ApiKeyRepository
    participant DB as PostgreSQL

    Owner->>API: POST /v1/organizations/{orgPublicId}/api-keys/{keyId}/revoke
    API->>Service: revoke(userId, orgPublicId, keyId)
    Service->>Org: requireOwner(userId, orgPublicId)
    Org-->>Service: organizationId
    Service->>Repo: findByKeyId(keyId)
    Repo->>DB: select api_keys by key_id
    DB-->>Repo: ApiKey or none
    alt key belongs to organization
        Repo-->>Service: ApiKey
        Service->>Service: set revoked_at if absent
        Service->>Repo: save(ApiKey)
        Repo->>DB: update api_keys
        Service-->>API: revoked item
        API-->>Owner: 200 OK
    else missing or other organization
        Repo-->>Service: none
        Service-->>API: not found
    end
```
## API Endpoints

API key 콘솔 endpoint는 organization 하위에 둔다.

```http
GET /v1/organizations/{organizationPublicId}/api-keys
POST /v1/organizations/{organizationPublicId}/api-keys
PATCH /v1/organizations/{organizationPublicId}/api-keys/{keyId}
POST /v1/organizations/{organizationPublicId}/api-keys/{keyId}/revoke
```

organization path를 사용하는 이유:

- 현재 소유권 모델이 organization 중심이다.
- 나중에 다중 organization 전환이 생겨도 URL 계약을 크게 바꾸지 않는다.
- API key가 user-owned가 아니라 organization-owned라는 점이 명확하다.

### Create

요청:

```json
{
  "name": "Production"
}
```

`name`은 optional이다.

응답:

```json
{
  "id": "key_K8Yepsv1EuYk9Hq2",
  "name": "Production",
  "secretKey": "sk_live_<secret_key>",
  "maskedKey": "sk_live_...9Hq2",
  "status": "ACTIVE",
  "createdAt": "2026-06-26T00:00:00Z"
}
```

`secretKey`는 create 응답에만 포함한다.

### List

기본 목록은 active key를 반환한다. revoked key 포함 여부는 `status` query parameter로 제어한다.

```http
GET /v1/organizations/{organizationPublicId}/api-keys?status=active&limit=50
GET /v1/organizations/{organizationPublicId}/api-keys?status=revoked&limit=50
GET /v1/organizations/{organizationPublicId}/api-keys?status=all&limit=50
```

`status` 기본값은 `active`다. 허용 값은 `active`, `revoked`, `all`이다. `limit` 기본값은 50, 최대값은 100이다. 첫 구현에서는 cursor 없이 최신 생성 순으로 반환한다. cursor pagination은 목록이 실제로 커졌을 때 추가한다.

응답:

```json
{
  "items": [
    {
      "id": "key_K8Yepsv1EuYk9Hq2",
      "name": "Production",
      "maskedKey": "sk_live_...9Hq2",
      "status": "ACTIVE",
      "createdAt": "2026-06-26T00:00:00Z",
      "lastUsedAt": null,
      "createdBy": {
        "id": "usr_...",
        "name": "minsoo kim"
      }
    }
  ]
}
```

active key 개수 제한을 두지 않으므로 목록은 `limit`을 받는다. DAO query는 나중에 cursor 조건을 추가하기 쉽게 최신 생성 순 정렬을 고정한다.

### Update Name

요청:

```json
{
  "name": "CI"
}
```

응답은 list item과 같은 형태를 사용한다.

### Revoke

요청 body는 없다.

응답은 revoked 상태의 list item과 같은 형태를 사용한다.

## 권한

MVP organization role은 `OWNER`만 사용한다. API key 생성, 수정, revoke, 조회는 owner 권한 확인으로 처리한다.

나중에 organization member role이 늘어나면 다음처럼 확장할 수 있다.

```text
OWNER, ADMIN: create/update/revoke/list
VIEWER: list only or no access
```

이번 설계에서는 role 확장을 구현하지 않는다.

## Public API 인증

public API 요청은 다음 header를 사용한다.

```http
Authorization: Bearer sk_live_xxx
```

인증 성공 시 principal/context에 다음 값을 담는다.

```text
organizationId
apiKeyId
keyId
```

이 값은 inspection, usage, log, webhook delivery 생성에 연결한다.

`last_used_at`은 인증 성공 후 갱신한다. MVP에서는 동기 업데이트로 시작할 수 있다. 요청량이 커지면 event 또는 batch 업데이트로 바꿀 수 있다.

## 패키지 구조

```text
com.realillust.apikey
  domain
    ApiKey.kt
    ApiKeyIdGenerator.kt
    ApiSecretGenerator.kt
    ApiSecretHasher.kt
  application
    ApiKeyService.kt
    ApiKeyRepository.kt
    ApiKeyQueryDao.kt
    dto/
      ApiKeyCreateResult.kt
      ApiKeyListItem.kt
  infra.persistence
    ApiKeyJpaRepository.kt
    ApiKeyRepositoryImpl.kt
    ApiKeyQueryDaoImpl.kt
  presentation
    ApiKeyV1Controller.kt
    dto/
      CreateApiKeyRequest.kt
      UpdateApiKeyRequest.kt
      ApiKeyResponse.kt
      CreateApiKeyResponse.kt
```

`ApiKeyRepository`는 command와 인증에 필요한 aggregate 조회를 담당한다.

예시:

```kotlin
interface ApiKeyRepository {
    fun save(apiKey: ApiKey): ApiKey
    fun findByKeyId(keyId: String): ApiKey?
    fun findActiveBySecretKeyHash(secretKeyHash: String): ApiKey?
}
```

`ApiKeyQueryDao`는 콘솔 목록 read model을 담당한다.

예시:

```kotlin
interface ApiKeyQueryDao {
    fun findItemsByOrganizationId(
        organizationId: Long,
        status: ApiKeyStatusFilter,
    ): List<ApiKeyListItem>
}
```

DAO는 `api_keys`, `users`를 join해서 `createdBy` 표시 정보를 DTO로 바로 반환한다.

## 오류 처리

콘솔 API:

- organization이 없으면 not found를 반환한다.
- 현재 사용자가 organization member가 아니면 not found를 반환한다.
- 현재 사용자가 organization member지만 owner가 아니면 forbidden을 반환한다.
- key가 없거나 다른 organization 소유면 not found를 반환한다.
- revoked key를 다시 revoke하면 성공 처리한다.
- name이 null, blank면 `Untitled key`로 저장한다.
- name이 255자를 넘으면 validation error를 반환한다.

Public API:

- bearer token이 없으면 `authentication_error`.
- prefix가 `sk_live_`가 아니면 `authentication_error`.
- hash가 일치하는 active key가 없으면 `authentication_error`.
- revoked key는 `authentication_error`.

public API error format은 API 서비스 MVP 문서의 구조를 따른다.

## 테스트 범위

- API key 생성 시 `key_id`, `secretKey`, `secret_key_hash`, `secret_suffix`가 생성된다.
- 생성 응답에만 원문 `secretKey`가 포함된다.
- DB에는 원문 secret이 저장되지 않는다.
- 목록 응답에는 원문 secret이 없고 `maskedKey = sk_live_...xxxx`만 있다.
- blank name은 `Untitled key`로 저장된다.
- name이 255자를 넘으면 validation error가 발생한다.
- revoke 후 같은 secret으로 인증할 수 없다.
- revoked row는 삭제되지 않는다.
- 같은 key를 두 번 revoke해도 성공한다.
- organization owner만 key 생성, 조회, 수정, revoke를 할 수 있다.
- DAO 목록 조회가 creator 표시 정보를 포함한다.
- `ApiKey` entity는 `@ManyToOne` 없이 id 컬럼만 가진다.
- public API 인증 성공 시 `last_used_at`이 갱신된다.

## 이전 API Service MVP 설계와의 차이

`2026-06-24-api-service-mvp-design.md`는 `api_key_limit = 5`를 추천 기본값으로 언급했다. 이번 세부 설계에서는 active key 개수 제한을 MVP에서 제외한다.

제외 이유:

- OpenAI식 API key UX에서도 개수 제한은 핵심 메시지가 아니다.
- Realillust의 남용 방어는 key 개수 제한보다 organization quota와 rate limit이 맡는 편이 낫다.
- key가 많아져도 `key_id`, `created_by_user_id`, `last_used_at`, usage/log 연결로 추적 가능하다.
- 제한 정책이 필요해지면 나중에 plan policy 또는 organization entitlement 확장으로 추가할 수 있다.
