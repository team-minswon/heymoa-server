# Organization Dashboard Design

작성일: 2026-06-25

## 목적

가입 시 생성되는 organization을 실제 제품 콘솔에 연결한다. 사용자는 `/dashboard`에 들어가면 공개 사이트와 다른 앱형 레이아웃을 보고, 현재 organization의 plan, member, API 사용 준비 상태를 확인한다.

이번 라운드는 이미 만든 organization foundation을 화면에 붙이는 단계다. API key, webhook, usage의 실제 CRUD와 집계는 구현하지 않고, dashboard 안에 자리와 coming soon 상태만 만든다.

## 결정 사항

- 공개 사이트와 dashboard 앱은 같은 도메인을 사용한다.
- dashboard 앱의 root URL은 `/dashboard`다.
- `/dashboard`는 로그인 사용자의 첫 organization으로 redirect한다.
- 실제 organization context URL에는 내부 DB id가 아니라 짧은 public id를 사용한다.
- URL 형식은 `/dashboard/{organizationPublicId}`다.
- public id는 `org_` prefix를 가진 랜덤 문자열로 만든다. 예: `org_8k3Hq2mN`.
- organization 이름 변경은 URL을 바꾸지 않는다.
- dashboard topbar에는 현재 organization 이름을 표시한다.
- 1차 프론트는 API key, webhook, usage 페이지를 만들되 coming soon 또는 empty 상태로 둔다.
- 서버는 현재 라운드의 dashboard 표시와 조직 설정에 필요한 API만 만든다.
- 권한 없는 사용자는 organization 존재 여부를 알 수 없도록 404 계열 응답을 받는다.
- 조직 수정은 `OWNER`만 허용한다.

## 제외 범위

- organization 생성 API
- organization switcher
- 마지막 선택 organization 저장
- 멤버 초대
- 멤버 role 변경
- owner 이전
- organization 삭제
- API key 생성/조회/폐기
- webhook 생성/조회/폐기
- usage counter
- billing 또는 paid plan
- 서브도메인 분리

## URL 구조

프론트 dashboard route는 다음을 사용한다.

```text
/dashboard
/dashboard/{organizationPublicId}
/dashboard/{organizationPublicId}/api-keys
/dashboard/{organizationPublicId}/webhooks
/dashboard/{organizationPublicId}/usage
/dashboard/{organizationPublicId}/members
/dashboard/{organizationPublicId}/settings
```

`/dashboard`는 서버 사이드에서 로그인 사용자의 organization 목록을 조회한다. 첫 organization이 있으면 `/dashboard/{organizationPublicId}`로 redirect한다. organization이 없으면 dashboard에서 복구 생성을 하지 않고 빈 상태 또는 오류 상태를 보여준다. 신규 가입자는 가입 트랜잭션에서 기본 organization이 생성되므로 정상 흐름에서는 organization이 존재해야 한다.

## 데이터 모델 변경

`organizations`에 public id를 추가한다.

```text
public_id varchar(32) not null unique
```

권장 형식은 `org_` + URL-safe 랜덤 문자열이다. 내부 `id`는 database 관계와 서버 내부 조회에만 사용한다. 프론트 URL, API path, 응답의 주 식별자는 `publicId`를 사용한다.

기본 organization 생성 시 `public_id`를 함께 생성한다. public id 충돌 가능성은 낮지만 unique constraint 위반 시 재시도하거나 예외를 그대로 실패시켜 가입 트랜잭션을 롤백한다. MVP에서는 짧고 충분한 entropy를 가진 값을 사용해 충돌 가능성을 실질적으로 무시할 수 있게 만든다.

## 서버 API

API path는 기존 버전 규칙에 맞춰 `/v1` 아래에 둔다.

모든 성공/실패 응답은 기존 서버 규칙대로 `AppResponse<T>` envelope을 사용한다. 아래 예시는 `data` 필드 안에 들어가는 payload를 보여준다.

### GET /v1/organizations

현재 로그인 사용자가 member인 organization 목록을 반환한다.

응답 데이터:

```json
[
  {
    "publicId": "org_8k3Hq2mN",
    "name": "김민수's personal organization",
    "role": "OWNER",
    "planCode": "FREE"
  }
]
```

정렬은 우선 생성일 오름차순을 사용한다. `/dashboard` redirect 대상은 이 목록의 첫 번째 organization이다.

### GET /v1/organizations/{publicId}

현재 로그인 사용자가 member인 organization 상세를 반환한다.

응답 데이터:

```json
{
  "publicId": "org_8k3Hq2mN",
  "name": "김민수's personal organization",
  "role": "OWNER",
  "planCode": "FREE",
  "memberCount": 1
}
```

권한 없는 사용자가 요청하면 organization 존재 여부를 숨기기 위해 not found 응답을 반환한다.

### GET /v1/organizations/{publicId}/members

현재 로그인 사용자가 member인 organization의 멤버 목록을 반환한다.

응답 데이터:

```json
[
  {
    "userId": 1,
    "name": "김민수",
    "email": "alstn113@gmail.com",
    "image": "https://...",
    "role": "OWNER",
    "joinedAt": "2026-06-24T00:00:00Z"
  }
]
```

1차 구현에서는 owner 한 명만 표시되어도 된다. 멤버 초대와 role 변경은 제외한다.

### PATCH /v1/organizations/{publicId}

organization 이름을 변경한다.

요청:

```json
{
  "name": "Realillust API Lab"
}
```

응답:

```json
{
  "publicId": "org_8k3Hq2mN",
  "name": "Realillust API Lab",
  "role": "OWNER",
  "planCode": "FREE",
  "memberCount": 1
}
```

현재 사용자가 해당 organization의 `OWNER`가 아니면 forbidden 응답을 반환한다. member가 아니면 not found 응답을 반환한다.

## 권한 규칙

권한 확인은 server application layer에서 명시적으로 수행한다.

- 인증되지 않은 요청: 기존 security 흐름에 따라 401.
- organization member가 아닌 사용자: 404 계열 organization not found.
- member이지만 owner가 아닌 사용자의 수정 요청: 403.
- owner: 조회와 이름 수정 가능.

현재 role은 `OWNER`만 존재한다. 그래도 application service 계약은 조회 권한과 owner 권한을 분리해 둔다. 나중에 `ADMIN`, `MEMBER`, `VIEWER`가 생겼을 때 API 계약을 크게 바꾸지 않기 위해서다.

## 프론트 레이아웃

공개 사이트의 기존 navbar는 유지한다. `/dashboard` 아래에는 별도 dashboard layout을 적용한다.

dashboard route가 별도 app route group으로 분리되더라도 기존 onboarding gate는 유지한다. dashboard layout은 서버 사이드에서 현재 사용자를 확인하고, 로그인 사용자가 onboarding을 완료하지 않았으면 `/onboarding`으로 redirect한다. 로그인하지 않은 사용자는 redirect하지 않고 Google 로그인 버튼이 있는 인증 필요 상태를 보여준다.

Dashboard layout 구성:

- topbar: Realillust Dashboard label, 현재 organization 이름, user menu
- sidebar:
  - Overview
  - API Keys
  - Webhooks
  - Usage
  - Members
  - Settings

화면 톤은 현재 `realillust-web`의 cream canvas와 shadcn 기반 컴포넌트를 따른다. 공개 랜딩처럼 큰 hero를 만들지 않고, 반복 사용을 위한 콘솔형 밀도와 읽기 쉬운 카드/테이블 구성을 사용한다.

Dashboard layout은 `{organizationPublicId}`가 있는 하위 route에서 organization 상세를 서버 사이드로 조회해 topbar organization name을 렌더링한다. 404가 오면 dashboard용 not found 상태를 보여준다. 하위 페이지에서도 같은 organization 상세가 필요하면 React `cache()` 기반 server helper로 fetch를 공유해 중복 호출을 줄인다.

## 프론트 API 경계

`realillust-web`은 이미 서버 컴포넌트에서 cookie header를 직렬화해 `/v1/users/me`를 호출한다. organization dashboard도 같은 패턴을 사용한다.

- 서버 컴포넌트/레이아웃용 helper:
  - `GET /v1/organizations`
  - `GET /v1/organizations/{publicId}`
  - `GET /v1/organizations/{publicId}/members`
  - `cookies()`에서 받은 cookie를 `Cookie` header로 전달한다.
  - `cache: "no-store"`를 사용해 조직명 수정 후 stale 화면을 피한다.
- 클라이언트 mutation용 helper:
  - `PATCH /v1/organizations/{publicId}`
  - 기존 `apiFetch`를 사용해 `credentials: "include"`와 401 refresh 흐름을 유지한다.
  - 성공 후 `router.refresh()`를 호출해 서버 렌더링된 topbar와 settings 본문을 같은 이름으로 갱신한다.

프론트 타입은 `AppResponse<T>` envelope과 실제 `data` 타입을 분리한다. 화면 컴포넌트는 envelope이 아니라 파싱된 data 타입만 받도록 한다.

## 프론트 페이지

### /dashboard

서버 사이드에서 `GET /v1/organizations`를 호출한다.

- organization이 있으면 첫 organization의 `/dashboard/{publicId}`로 redirect한다.
- 로그인되지 않았으면 별도 `/login` 경로로 보내지 않고 Google 로그인 버튼이 있는 인증 필요 상태를 보여준다.
- organization이 없으면 "조직을 찾을 수 없음" 상태를 보여준다. 이번 라운드에서 복구 생성 버튼은 만들지 않는다.

### /dashboard/{publicId}

Overview 페이지다. `GET /v1/organizations/{publicId}`를 호출한다.

표시 항목:

- organization name
- plan code
- current user role
- member count
- API Keys: coming soon 또는 0 상태
- Webhooks: coming soon 또는 0 상태
- Usage: coming soon 상태

### /dashboard/{publicId}/api-keys

페이지와 sidebar entry만 만든다. 본문은 coming soon 상태다.

### /dashboard/{publicId}/webhooks

페이지와 sidebar entry만 만든다. 본문은 coming soon 상태다.

### /dashboard/{publicId}/usage

페이지와 sidebar entry만 만든다. 본문은 coming soon 상태다.

### /dashboard/{publicId}/members

`GET /v1/organizations/{publicId}/members`를 호출해 멤버 목록을 표시한다.

표시 항목:

- avatar 또는 fallback initial
- name
- email
- role
- joined at

초대 버튼은 만들지 않거나 disabled/coming soon으로 표시한다.

### /dashboard/{publicId}/settings

`GET /v1/organizations/{publicId}`로 organization 상세를 표시한다. owner는 organization 이름을 수정할 수 있다.

표시 항목:

- organization name
- public id
- plan code
- current user role

수정 동작:

- 이름 입력 후 `PATCH /v1/organizations/{publicId}` 호출
- 성공하면 `router.refresh()`로 topbar와 settings 본문을 새 이름으로 갱신
- 실패하면 기존 app error 표시 패턴을 사용

## API 오류 처리

프론트는 다음 상태를 구분한다.

- 401: 로그인 필요 상태
- 404: organization을 찾을 수 없거나 접근 권한이 없음
- 403: owner 권한이 필요한 작업
- 400: organization name validation 실패

서버는 기존 `AppResponse`와 `GlobalExceptionHandler` 패턴을 따른다.

이번 구현에서 organization 전용 예외와 `AppErrorType` mapping을 추가한다.

- `OrganizationNotFoundException` 또는 접근 불가를 숨기는 예외: `NOT_FOUND`
- `OrganizationForbiddenException`: `FORBIDDEN`
- organization name validation 실패: `BAD_REQUEST`

프론트는 404를 "존재하지 않거나 접근 권한이 없는 organization"으로 문구화한다. 멤버가 아닌 사용자에게 조직 존재 여부를 드러내는 메시지는 사용하지 않는다.

## 테스트 범위

서버 테스트:

- 기본 organization 생성 시 public id가 함께 생성된다.
- 내 organization 목록을 조회할 수 있다.
- member는 organization 상세를 조회할 수 있다.
- member가 아닌 사용자는 organization 상세 조회에서 not found를 받는다.
- organization members 목록을 조회할 수 있다.
- owner는 organization 이름을 수정할 수 있다.
- member가 아닌 사용자의 수정 요청은 not found를 받는다.
- owner가 아닌 member의 수정 요청은 forbidden을 받는다. 현재 role은 owner만 있어 테스트 fixture로 role을 직접 구성한다.

프론트 테스트 또는 수동 검증:

- `/dashboard`가 첫 organization URL로 redirect한다.
- dashboard layout이 공개 사이트 navbar와 분리된다.
- topbar에 organization name이 표시된다.
- overview가 plan/member count/role을 표시한다.
- members 페이지가 실제 member 목록을 표시한다.
- settings에서 organization 이름 수정 후 화면이 갱신된다.
- api-keys/webhooks/usage 페이지가 coming soon 상태로 렌더링된다.

## 구현 순서

1. server organization branch의 foundation을 기준으로 public id를 추가한다.
2. server 조회/수정 API와 권한 체크를 구현한다.
3. web API client helper를 추가한다.
4. web dashboard route group과 layout을 만든다.
5. overview, members, settings, coming soon 페이지를 연결한다.
6. 서버 테스트와 프론트 smoke 검증을 수행한다.

## 이전 설계와의 관계

`2026-06-25-default-organization-on-signup-design.md`는 가입 시 organization/member/FREE entitlement를 생성하는 foundation만 다뤘다.

이번 설계는 그 foundation을 dashboard UI와 조회 API에 연결한다. `organizations.type`, `created_by_user_id`, entitlement limit 컬럼은 여전히 추가하지 않는다. `public_id`만 URL 안정성과 접근 제어를 위해 새로 추가한다.
