# Profile Onboarding 설계

작성일: 2026-06-25

## 목적

가입 또는 최초 OAuth 로그인 이후 사용자가 앱 기능을 사용하기 전에 짧은 프로필 온보딩을 완료하게 한다.

이번 온보딩은 기능 튜토리얼이 아니다. Realillust가 사용자의 유입 경로, 사용자 유형, 사용 목적을 이해하기 위한 profile onboarding이다. 추천, 보상, A/B 테스트, 복잡한 개인화는 MVP 범위에서 제외한다.

## 결정 사항

- 온보딩은 가입/로그인 트랜잭션과 분리한다.
- 사용자는 온보딩을 skip할 수 없다.
- 온보딩 미완료 사용자는 로그인 상태이지만 앱 기능 API를 사용할 수 없다.
- 온보딩 완료 후 프론트는 `/`로 이동한다.
- `/api/v1` prefix는 프론트와 백엔드 모두 `/v1`로 정리한다.
- Spring Security의 커스텀 OAuth2, refresh, logout 경로도 `/v1` 기준으로 변경한다.
- `GET /v1/users/me`는 기존 사용자 정보에 `onboardingCompleted: boolean`만 추가한다.
- 온보딩 답변 상세 조회 API는 MVP에서 만들지 않는다.
- 제출은 `POST /v1/onboarding/profile` 한 번으로 처리한다.
- 프론트는 `/onboarding` 단일 페이지 내부 state로 3단계를 진행한다.
- UI 문구와 기본 선택지는 대한민국 사용자를 기준으로 한국어를 사용한다.

## API 경로 정리

기존 API 경로는 `/api/v1/...` 형태였지만, MVP API 서비스에서는 version prefix를 루트에 둔다.

변경 대상은 다음과 같다.

- `/api/v1/auth` -> `/v1/auth`
- `/api/v1/users` -> `/v1/users`
- `/api/v1/inspections` -> `/v1/inspections`
- 신규 온보딩 API: `/v1/onboarding/profile`

Spring Security의 커스텀 경로도 함께 변경한다.

- OAuth2 authorization base: `/v1/auth/oauth2/authorize`
- OAuth2 callback base: `/v1/auth/oauth2/callback/*`
- permit matcher:
  - `POST /v1/auth/refresh`
  - `POST /v1/auth/logout`
  - `/v1/auth/oauth2/**`
- Google OAuth redirect URI:
  - `${app.api.base-url}/v1/auth/oauth2/callback/{registrationId}`

프론트의 SSR 사용자 조회, refresh proxy, logout, login authorize URL, cookie-aware fetcher의 refresh 예외 경로도 모두 `/v1` 기준으로 맞춘다.

## 데이터 모델

테이블명은 `onboarding_profiles`로 둔다.

```mermaid
erDiagram
    USERS ||--o| ONBOARDING_PROFILES : completes

    ONBOARDING_PROFILES {
        bigint id PK
        bigint user_id FK
        varchar acquisition_source
        varchar user_type
        varchar primary_use_case
        instant completed_at
        instant created_at
        instant updated_at
    }
```

제약 조건은 다음과 같다.

- `user_id`는 unique다.
- `acquisition_source`, `user_type`, `primary_use_case`는 필수다.
- 각 답변은 trim 후 blank일 수 없다.
- 각 답변은 최대 80자다.
- `completed_at`은 제출 성공 시점에 채운다.

온보딩은 사용자 개인 프로필 성격이므로 `organization_id`를 두지 않는다.

## JPA와 조회 원칙

이 프로젝트에서는 JPA 객체 연관관계를 사용하지 않는다.

- `@ManyToOne`, `@OneToOne`, `@OneToMany`를 사용하지 않는다.
- DB FK는 둘 수 있지만 entity 필드는 scalar id만 가진다.
- `OnboardingProfile` entity는 `userId: Long`을 가진다.
- 사용자 조회에서 온보딩 완료 여부가 필요하면 Querydsl에서 join해서 projection으로 만든다.

`GET /v1/users/me`는 `users` 기준으로 `onboarding_profiles`를 left join한다.

- join row가 없으면 `onboardingCompleted = false`
- `completed_at`이 null이면 `onboardingCompleted = false`
- `completed_at`이 null이 아니면 `onboardingCompleted = true`

저장/중복 확인은 repository 계층에서 principal의 `userId`를 기준으로 처리한다. `/users/me` 같은 조회 projection은 기존 코드 형식에 맞춰 dao/querydsl 쪽에 둔다.

## 백엔드 API 계약

### GET /v1/users/me

인증된 현재 사용자 정보를 반환한다.

응답의 `data`에는 기존 필드와 `onboardingCompleted`를 포함한다.

```json
{
  "success": true,
  "data": {
    "id": 1,
    "email": "user@example.com",
    "name": "홍길동",
    "image": "https://example.com/avatar.png",
    "onboardingCompleted": false
  },
  "error": null
}
```

`onboardingCompletedAt`은 노출하지 않는다.

### POST /v1/onboarding/profile

3단계 답변을 한 번에 제출한다.

요청:

```json
{
  "acquisitionSource": "검색",
  "userType": "개발자",
  "primaryUseCase": "API 연동"
}
```

검증:

- 세 필드는 모두 required다.
- 서버는 trim 후 저장한다.
- trim 후 빈 문자열이면 validation error를 반환한다.
- 각 필드는 최대 80자다.

성공 응답은 완료 상태를 반환한다.

```json
{
  "success": true,
  "data": {
    "onboardingCompleted": true
  },
  "error": null
}
```

이미 완료한 사용자가 다시 제출하면 `409 Conflict`를 반환한다.

## 앱 기능 접근 제어

온보딩 미완료 사용자는 로그인 상태로 인정하지만 앱 기능 권한은 잠근다.

온보딩 미완료 상태에서 허용되는 API는 다음뿐이다.

- `GET /v1/users/me`
- `POST /v1/onboarding/profile`
- `/v1/auth/**`

그 외 쿠키 인증 기반 앱 기능 API는 `403 Forbidden`을 반환한다.

에러 코드는 `ONBOARDING_REQUIRED`로 둔다.

```json
{
  "success": false,
  "data": null,
  "error": {
    "code": "ONBOARDING_REQUIRED",
    "message": "온보딩을 완료한 뒤 사용할 수 있습니다."
  }
}
```

프론트 라우팅은 UX를 위한 1차 방어선이고, 서버 접근 제어가 최종 방어선이다. API key 발급, inspection, webhook, dashboard summary 같은 기능은 온보딩 완료 전 사용할 수 없다.

## 프론트 라우팅

`/onboarding`은 일반 navbar와 footer를 제거한 전용 전체 페이지로 만든다.

protected app route layout은 `GET /v1/users/me`를 SSR에서 호출한다.

- 미인증이면 기존 로그인 정책을 따른다.
- 인증됨 + `onboardingCompleted === false`이면 `/onboarding`으로 redirect한다.
- 인증됨 + `onboardingCompleted === true`이면 요청한 페이지를 렌더링한다.

`/onboarding` 페이지도 서버에서 `GET /v1/users/me`를 호출한다.

- 미인증이면 로그인 흐름으로 보낸다.
- 이미 완료한 사용자는 `/`로 redirect한다.
- 미완료 사용자는 온보딩 wizard를 렌더링한다.

제출 성공 후에는 `/`로 이동한다.

프론트 API client가 `ONBOARDING_REQUIRED`를 받으면 보조적으로 `/onboarding`으로 이동한다.

## 프론트 화면 설계

온보딩은 단일 페이지 3-step wizard다.

- Step 1: 어디서 알게 되었나요?
- Step 2: 어떤 사용자에 가까우신가요?
- Step 3: 어떤 목적으로 사용하려고 하나요?

각 단계는 버튼형 단일 선택을 기본으로 한다. 한 질문에서 하나의 값만 선택할 수 있다.

각 단계 마지막에는 `기타` 입력을 제공한다.

- 선택 버튼을 누르면 해당 라벨 문자열이 현재 답변이 된다.
- 기타 입력에 유효한 값을 입력하면 그 문자열이 현재 답변이 된다.
- 버튼 선택과 기타 입력은 동시에 활성화하지 않는다. 기타 입력을 시작하면 기존 버튼 선택은 해제한다.
- 유효한 선택 또는 입력이 있어야 다음 버튼이 활성화된다.
- 기타 입력이 80자를 초과하면 입력창 테두리, 설명 문구, 글자 수 카운터로 즉시 시각 에러를 보여준다.

oh-my-design builder의 느낌은 참고하되, Realillust 온보딩에 필요한 정도로 줄인다.

- 상단 얇은 progress bar
- 질문 제목 entrance animation
- 선택 버튼 hover/tap/selected animation
- 단계 전환 slide animation
- 하단 sticky navigation

온보딩 화면 문구는 한국어를 기본으로 한다.

## 기본 선택지

### 어디서 알게 되었나요?

- 검색
- SNS
- 커뮤니티
- 지인 추천
- 뉴스/블로그
- 기타

### 어떤 사용자에 가까우신가요?

- 개발자
- 디자이너
- 콘텐츠 제작자
- 기업/기관 담당자
- 학생/연구자
- 기타

### 어떤 목적으로 사용하려고 하나요?

- API 연동
- 이미지 검수 자동화
- 콘텐츠 진위 확인
- 서비스 도입 검토
- 연구/학습
- 기타

서버는 이 선택지를 enum으로 알지 않는다. 서버에는 최종 문자열만 저장한다.

## 제외 범위

- 온보딩 skip
- 중간 단계 서버 저장
- 단계별 URL route
- 답변 상세 조회 API
- 서버 제공 선택지 API
- 다중 선택
- 추천/보상/리워드
- A/B 테스트
- organization 단위 온보딩

## 테스트 방향

백엔드:

- `GET /v1/users/me`가 온보딩 미완료 사용자의 `onboardingCompleted`를 false로 반환한다.
- `POST /v1/onboarding/profile`이 유효한 답변을 저장하고 완료 상태를 반환한다.
- 완료 후 `GET /v1/users/me`가 `onboardingCompleted`를 true로 반환한다.
- blank 또는 80자 초과 입력은 validation error를 반환한다.
- 재제출은 `409 Conflict`를 반환한다.
- 온보딩 미완료 사용자가 앱 기능 API를 호출하면 `ONBOARDING_REQUIRED`로 차단된다.
- `/v1/auth/**`, `GET /v1/users/me`, `POST /v1/onboarding/profile`은 온보딩 미완료 상태에서도 허용된다.
- OAuth2 authorization/callback, refresh/logout 경로가 `/v1` 기준으로 동작한다.

프론트:

- 미완료 사용자가 protected route에 접근하면 `/onboarding`으로 이동한다.
- 완료 사용자가 `/onboarding`에 접근하면 `/`로 이동한다.
- 각 단계에서 선택 전에는 다음 버튼이 비활성화된다.
- 버튼 선택 또는 유효한 기타 입력 후 다음 버튼이 활성화된다.
- 기타 입력 80자 초과 시 시각 에러가 표시된다.
- 마지막 제출 성공 후 `/`로 이동한다.
- `ONBOARDING_REQUIRED` 응답을 받으면 `/onboarding`으로 이동한다.
