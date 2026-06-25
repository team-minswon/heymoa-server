# Default Organization on Signup Design

작성일: 2026-06-25

## 목적

신규 Google OAuth 가입자가 가입 직후 사용할 기본 organization을 갖도록 한다. 이 organization은 특별한 타입의 personal organization이 아니다. 이름이 `"{user.name}'s personal organization"`인 일반 organization이며, 이후 사용자가 직접 추가 organization을 만들 수 있는 모델과 같은 테이블과 규칙을 사용한다.

이번 작업은 organization 중심 소유권 모델의 첫 단계다. API key, quota, webhook, dashboard는 아직 구현하지 않는다.

## 결정 사항

- 신규 Google OAuth 가입자에게만 기본 organization을 자동 생성한다.
- 기존 사용자에 대한 backfill은 이번 범위에서 제외한다.
- organization 생성은 가입 트랜잭션에 포함한다.
- 이벤트 발행이나 after-commit provisioning은 사용하지 않는다.
- 기본 organization 이름은 `"{user.name}'s personal organization"`으로 만든다.
- `personal`은 타입이 아니라 이름일 뿐이다.
- `organizations`에는 `type`을 두지 않는다.
- `organizations`에는 `created_by_user_id`를 두지 않는다.
- 현재 owner는 `organization_members.role = OWNER`로만 표현한다.
- 기본 entitlement는 `organization_entitlements.plan_code = FREE`만 저장한다.
- quota, API key limit, webhook limit, webhook enabled 같은 정책값은 아직 저장하지 않는다.
- Kotlin enum 이름은 `PlanCode`로 둔다.

## 제외 범위

- 기존 사용자 organization backfill
- organization 생성 API
- organization 조회 API
- organization switcher
- 팀 초대
- owner 이전 또는 복수 owner 정책
- API key 생성/조회/폐기
- quota 또는 usage counter
- webhook
- dashboard summary
- billing 또는 paid plan

## 데이터 모델

### organizations

```text
id bigserial primary key
name varchar(255) not null
created_at timestamp with time zone not null
updated_at timestamp with time zone not null
```

`organizations`는 workspace 소유 단위 자체만 표현한다. 현재 설계에서는 personal/team 같은 organization type을 저장하지 않는다. 가입 시 자동 생성되는 organization과 나중에 사용자가 직접 만드는 organization은 같은 모델을 사용한다.

### organization_members

```text
id bigserial primary key
organization_id bigint not null references organizations(id) on delete cascade
user_id bigint not null references users(id) on delete cascade
role varchar(50) not null
joined_at timestamp with time zone not null
created_at timestamp with time zone not null
updated_at timestamp with time zone not null
unique (organization_id, user_id)
```

MVP role은 `OWNER`만 사용한다. 조직의 현재 owner 판단은 `organizations.created_by_user_id`가 아니라 membership role을 기준으로 한다.

### organization_entitlements

```text
id bigserial primary key
organization_id bigint not null references organizations(id) on delete cascade
plan_code varchar(50) not null
created_at timestamp with time zone not null
updated_at timestamp with time zone not null
unique (organization_id)
```

MVP plan code는 `FREE`만 사용한다. 이 테이블은 organization의 현재 plan marker만 저장한다. 사용 한도와 기능 제한은 아직 확정하지 않았으므로 컬럼으로 두지 않는다.

## 도메인 모델

```kotlin
enum class OrganizationRole {
    OWNER
}

enum class PlanCode {
    FREE
}
```

권장 패키지는 `com.realillust.organization`이다.

```text
com.realillust.organization
  domain
    Organization.kt
    OrganizationMember.kt
    OrganizationRole.kt
    OrganizationEntitlement.kt
    PlanCode.kt
  application
    OrganizationService.kt
    OrganizationRepository.kt
    OrganizationMemberRepository.kt
    OrganizationEntitlementRepository.kt
  infra.persistence
    OrganizationJpaRepository.kt
    OrganizationMemberJpaRepository.kt
    OrganizationEntitlementJpaRepository.kt
    OrganizationRepositoryImpl.kt
    OrganizationMemberRepositoryImpl.kt
    OrganizationEntitlementRepositoryImpl.kt
```

이번 범위에는 presentation controller를 만들지 않는다.

## 가입 흐름

신규 OAuth 가입 분기에서만 organization을 생성한다.

```mermaid
sequenceDiagram
    actor Browser as Browser
    participant Auth as AuthService
    participant Org as OrganizationService
    participant DB as PostgreSQL

    Browser->>Auth: Google OAuth callback
    Auth->>DB: find OAuth account by provider/account id
    alt account does not exist
        Auth->>DB: create User
        Auth->>DB: create Account
        Auth->>Org: createDefaultOrganizationForNewUser(user.id, user.name)
        Org->>DB: create Organization
        Org->>DB: create OrganizationMember role=OWNER
        Org->>DB: create OrganizationEntitlement planCode=FREE
    else account exists
        Auth->>DB: find and update User profile
    end
    Auth->>DB: create Session
    Auth-->>Browser: set auth cookies
```

`AuthService.handleOAuth2Login(...)`는 이미 `@Transactional`이다. organization 생성은 이 트랜잭션 안에서 직접 service 호출로 수행한다. organization/member/entitlement 생성 중 오류가 발생하면 신규 가입 전체가 롤백된다.

기존 사용자 로그인 분기에서는 organization 존재 여부를 확인하거나 보장하지 않는다.

## Application Service 계약

`OrganizationService`는 가입 흐름에서 사용할 명시적인 메서드를 제공한다.

```kotlin
fun createDefaultOrganizationForNewUser(userId: Long, userName: String): Organization
```

동작:

1. organization 이름을 `"$userName's personal organization"`으로 만든다.
2. `Organization`을 저장한다.
3. 저장된 organization id로 `OrganizationMember(userId, role = OWNER)`를 저장한다.
4. 저장된 organization id로 `OrganizationEntitlement(planCode = PlanCode.FREE)`를 저장한다.
5. 생성된 organization을 반환한다.

이 메서드는 신규 가입 분기에서만 호출된다. 기존 사용자 보정용 `ensure` 메서드는 이번 범위에서 만들지 않는다.

## 오류 처리

가입 트랜잭션에 포함되므로 organization 생성 실패는 OAuth 로그인 실패로 이어진다. 별도 복구 상태나 provisioning failure 테이블은 만들지 않는다.

실패 로그는 기존 OAuth 실패 처리 흐름과 Spring 예외 로깅에 맡긴다. 조직 생성 실패를 삼키거나 after-commit으로 재시도하지 않는다.

## 마이그레이션

현재 운영 데이터 보존이 필수인 상황이 아니므로, 스키마는 최종 모델 기준으로 단순하게 추가한다.

새 migration은 다음 테이블을 생성한다.

- `organizations`
- `organization_members`
- `organization_entitlements`

기존 `users` row에 대한 backfill insert는 포함하지 않는다.

## 테스트 범위

단위/통합 테스트는 다음을 확인한다.

- 신규 OAuth 가입 시 user, account, organization, owner member, free entitlement, session이 함께 생성된다.
- 생성된 organization 이름이 `"{user.name}'s personal organization"` 형식이다.
- `organization_members.role`은 `OWNER`다.
- `organization_entitlements.plan_code`는 `FREE`다.
- 기존 OAuth 계정 로그인 시 이번 기능이 추가 organization을 만들지 않는다.
- organization 생성 중 예외가 나면 신규 가입 트랜잭션이 롤백된다.

## 이전 API Service MVP 설계와의 차이

`2026-06-24-api-service-mvp-design.md`는 넓은 API 서비스 MVP 방향을 정리하면서 `organizations.type`, `organizations.created_by_user_id`, 여러 entitlement limit 컬럼을 예시로 포함했다.

이번 세부 설계에서는 실제 1차 구현 범위를 줄이기 위해 다음을 변경한다.

- `PERSONAL`/`TEAM` type을 두지 않는다.
- `created_by_user_id`를 두지 않는다.
- entitlement limit 컬럼을 두지 않는다.
- personal organization은 타입이 아니라 자동 생성되는 기본 organization의 이름으로만 사용한다.

이 결정은 나중에 team organization, paid plan, quota 정책이 확정될 때 migration으로 확장할 수 있다.
