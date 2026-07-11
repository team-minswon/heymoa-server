# Annotation-based OpenAPI UI Design

## 목표

Heymoa 서버에 `springdoc-openapi` 기반 OpenAPI 문서와 Swagger UI를 도입한다.

문서화는 어노테이션 기반으로 구현하되 OpenAPI 기술 의존성을 presentation 계층에만 둔다. Swagger UI와 OpenAPI endpoint는 local 환경에서만 제공하며 production에서는 endpoint 자체를 비활성화한다.

현재 존재하는 다음 API 세 개를 첫 도입 범위에서 모두 문서화한다.

- `POST /v1/auth/refresh`
- `POST /v1/auth/logout`
- `GET /v1/users/me`

## 범위 밖

- production Swagger UI 제공 또는 문서 전용 인증 도입
- Swagger UI 내부의 Google OAuth2 로그인 흐름
- Spring Security가 제공하는 OAuth2 authorize/callback filter endpoint 문서화
- API 문서 정적 파일 생성 및 배포
- API interface 또는 커스텀 조합 문서 어노테이션 도입
- application/domain 계층에 OpenAPI 어노테이션 추가

## 현재 상태

서버는 Spring Boot 3.5.16, Kotlin 2.3.21, Java 21 기반의 단일 Gradle 모듈이다.

- API Controller는 `AuthV1Controller`, `UserV1Controller` 두 개다.
- 모든 일반 응답은 `AppResponse<T>` envelope을 사용한다.
- access token과 refresh token은 HttpOnly cookie로 관리한다.
- `/v1/auth/refresh`, `/v1/auth/logout`, `/v1/auth/oauth2/**`는 인증 없이 접근할 수 있고 나머지 요청은 인증이 필요하다.
- Controller가 application의 `RefreshTokensResult`, `CurrentUserInfoProjection`을 API 응답으로 직접 노출한다.
- springdoc/OpenAPI 의존성과 설정은 아직 없다.

## 핵심 결정

### 라이브러리

Spring Boot 3.x 호환 계열인 `org.springdoc:springdoc-openapi-starter-webmvc-ui` 2.x를 사용한다. 구현 시점 기준으로 Spring Boot 3.5 계열과 맞는 2.8.17을 고정한다. springdoc 3.x는 Spring Boot 4 계열이므로 사용하지 않는다.

### 어노테이션 배치

OpenAPI 어노테이션은 presentation 계층에만 둔다.

- Controller: `@Tag`, `@Operation`, `@ApiResponses`, `@SecurityRequirement`
- presentation request/response DTO: `@Schema`
- presentation OpenAPI configuration: API metadata와 cookie security scheme

application의 `Result`/`Projection`과 domain 모델에는 springdoc 또는 Swagger 어노테이션을 추가하지 않는다.

### 직접 어노테이션 방식

현재 API 규모에서는 Controller와 presentation DTO에 문서 어노테이션을 직접 선언한다. 문서 전용 API interface와 커스텀 조합 어노테이션은 만들지 않는다. 실제 반복과 유지보수 문제가 확인되는 시점에만 추출을 검토한다.

## 계층 및 컴포넌트 설계

```mermaid
flowchart LR
    A["Application Result / Projection"] -->|"Controller mapping"| B["Presentation *Response"]
    B --> C["AppResponse envelope"]
    D["Controller OpenAPI annotations"] --> E["Generated OpenAPI document"]
    B --> E
    F["Local OpenApiConfig"] --> E
```

### Application 결과 모델

다음 모델은 application 내부 결과로 유지한다.

- `RefreshTokensResult`
- `CurrentUserInfoProjection`

`CurrentUserInfoProjection`의 `@QueryProjection`은 Querydsl 조회를 위한 application 관심사이므로 유지한다.

### Presentation 응답 모델

presentation 계층에 다음 외부 계약을 추가한다.

- `RefreshTokensResponse`
- `LogoutResponse`
- `CurrentUserInfoResponse`

각 DTO는 자신의 필드에 `@Schema` 설명과 예시를 선언한다. Controller는 application 결과를 해당 응답 DTO로 명시적으로 변환한다.

### OpenAPI 설정

presentation 하위의 OpenAPI configuration은 다음만 담당한다.

- API 제목, 설명, 버전
- Swagger UI 상단에 표시할 사전 로그인 안내
- `accessCookie` security scheme

`accessCookie`는 다음 OpenAPI 속성을 갖는다.

- type: `apiKey`
- in: `cookie`
- name: `access_token`

이 scheme은 인증 cookie를 Swagger UI가 생성한다는 의미가 아니라 해당 API가 cookie 인증을 요구한다는 계약을 표현한다.

## API 계약

### POST /v1/auth/refresh

인증 없이 호출하며 `refresh_token` HttpOnly cookie를 사용한다. 성공하면 access token과 refresh token을 `Set-Cookie` header로 갱신한다. 토큰 값은 JSON 본문에 포함하지 않는다.

성공 응답은 `200 OK`와 `AppResponse<RefreshTokensResponse>`다.

```json
{
  "success": true,
  "data": {
    "message": "토큰이 갱신되었습니다."
  },
  "error": null
}
```

문서화할 응답 상태는 다음과 같다.

- `200`: cookie 갱신 성공
- `400`: refresh token 누락, 만료 또는 위조
- `500`: 처리되지 않은 서버 오류

현재 `@CookieValue`의 property placeholder는 Spring 문법인 `\${auth.refresh-token.cookie.name}`을 사용하도록 바로잡는다.

### POST /v1/auth/logout

인증 없이 호출하며 `refresh_token` cookie는 선택 사항이다. 서버 session을 정리하고 access token 및 refresh token cookie를 만료한다.

성공 응답은 `200 OK`와 `AppResponse<LogoutResponse>`다.

```json
{
  "success": true,
  "data": {
    "message": "성공적으로 로그아웃했습니다."
  },
  "error": null
}
```

문서화할 응답 상태는 다음과 같다.

- `200`: 로그아웃 완료. 유효한 refresh token이 없어도 성공한다.
- `500`: 처리되지 않은 서버 오류

### GET /v1/users/me

`access_token` cookie 인증이 필요하며 operation에 `accessCookie` security requirement를 적용한다. `CurrentUserInfoProjection`은 Controller에서 `CurrentUserInfoResponse`로 변환한다.

성공 응답은 `200 OK`와 `AppResponse<CurrentUserInfoResponse>`다.

```json
{
  "success": true,
  "data": {
    "userId": 1,
    "name": "홍길동",
    "email": "user@example.com"
  },
  "error": null
}
```

문서화할 응답 상태는 다음과 같다.

- `200`: 현재 사용자 조회 성공
- `401`: access token이 없거나 유효하지 않음
- `404`: 인증 주체에 해당하는 사용자가 없음
- `500`: 처리되지 않은 서버 오류

## 공통 오류 문서화

공통 오류 schema는 기존 presentation 모델인 `AppResponse`, `AppErrorBody`, `AppErrorDetail`을 사용한다. 필요한 범위에서 이 모델들에 `@Schema`를 추가할 수 있다.

각 operation은 실제 발생 가능한 응답 상태를 `@ApiResponses`에 직접 선언한다. 모든 API에 같은 오류 목록을 기계적으로 복사하지 않는다. 오류 example의 code와 message는 실제 `AppErrorType` 계약과 일치시킨다.

이번 범위에서는 error response를 위한 별도 application/domain 모델이나 커스텀 조합 어노테이션을 만들지 않는다.

## 환경 및 보안 설계

### Local

`application-local.yml`에서 API docs와 Swagger UI를 활성화한다.

```yaml
springdoc:
  api-docs:
    enabled: true
  swagger-ui:
    enabled: true
    path: /swagger-ui.html
```

local 환경의 Security 설정은 다음 문서 경로를 인증 없이 허용한다.

- `/swagger-ui.html`
- `/swagger-ui/**`
- `/v3/api-docs/**`

문서 경로 외의 기존 API 인가 정책은 변경하지 않는다.

### Production

`application-prod.yml`에서 두 기능을 모두 비활성화한다.

```yaml
springdoc:
  api-docs:
    enabled: false
  swagger-ui:
    enabled: false
```

production에서는 접근 제어에만 의존하지 않고 OpenAPI와 Swagger UI endpoint가 등록되지 않도록 한다.

### Swagger UI 인증 실행 흐름

사용자는 먼저 local 애플리케이션의 Google 로그인을 완료한다. 브라우저에 HttpOnly cookie가 설정된 뒤 같은 local API origin의 Swagger UI에 접속한다. `Try it out` 요청에는 브라우저가 기존 cookie를 자동으로 첨부하며 실제 `SecurityFilterChain`이 요청을 인증한다.

Swagger UI의 Authorize 입력창으로 HttpOnly cookie를 생성하거나 수정하는 흐름은 지원하지 않는다. OAuth2 authorize/callback filter endpoint도 이번 OpenAPI 문서에 포함하지 않는다.

## 테스트 전략

DTO getter나 `@Schema` 어노테이션 자체를 검사하는 테스트는 작성하지 않는다. 실제 생성 문서와 HTTP 계약을 검증한다.

### OpenAPI 계약 검증

- local에서 `/v3/api-docs`가 정상 생성된다.
- 세 API operation이 모두 문서에 존재한다.
- `/v1/users/me`에 `accessCookie` security requirement가 있다.
- refresh와 logout에는 security requirement가 없다.
- `accessCookie` scheme이 `apiKey`, `cookie`, `access_token`으로 생성된다.
- production 설정에서는 API docs와 Swagger UI가 비활성화된다.

### HTTP 계약 검증

- refresh 성공 JSON에는 `accessToken`, `refreshToken`이 없다.
- refresh 성공 시 access token과 refresh token의 `Set-Cookie` header는 모두 생성된다.
- refresh 성공 상태는 `200`이고 `RefreshTokensResponse` message를 반환한다.
- logout과 current-user 응답이 presentation `*Response` 계약을 사용한다.

통합/E2E 테스트는 JUnit 5와 저장소의 `AbstractIntegrationTest` 또는 `AbstractE2eTest`를 사용한다. 모든 테스트 명칭은 한글로 작성한다. 작은 DTO 매핑을 별도 단위 테스트로 만들지 않고 API 계약 테스트에서 함께 검증한다.

## AGENTS.md 규칙 변경

아키텍처 규칙에 다음 정책을 추가한다.

1. API 요청·응답 DTO는 presentation 계층에 둔다.
2. 외부 응답 DTO는 `*Response`로 명명한다.
3. application의 `Result`, `Projection` 및 domain 모델을 API 응답으로 직접 노출하지 않는다.
4. Controller에서 application 결과를 presentation 응답 DTO로 변환한다.
5. OpenAPI 어노테이션은 presentation 계층의 Controller와 API DTO에만 사용한다.
6. application/domain 계층은 springdoc 및 Swagger 어노테이션에 의존하지 않는다.
7. 단순히 문서 어노테이션을 분리하기 위한 API interface나 커스텀 조합 어노테이션은 반복 필요성이 확인되기 전까지 만들지 않는다.
8. Swagger UI와 OpenAPI endpoint는 local 환경에서만 활성화한다.

## 완료 조건

- 현재 REST API 세 개가 Swagger UI에 표시된다.
- local에서 Swagger UI와 OpenAPI JSON에 접근할 수 있다.
- production 설정에서는 두 endpoint가 모두 비활성화된다.
- `/v1/users/me`의 cookie 인증 요구사항이 문서에 표시되고 실제 Spring Security가 요청을 검증한다.
- application/domain 계층에는 OpenAPI 어노테이션 의존성이 없다.
- 모든 외부 성공 응답은 presentation `*Response`를 사용한다.
- refresh token과 access token이 refresh 성공 본문에 노출되지 않는다.
- `AGENTS.md`에 API 계약과 OpenAPI 계층 규칙이 기록된다.
