# REST Docs 기반 OpenAPI 명세 설계

## 1. 목적

Spring REST Docs와 `restdocs-api-spec`을 사용해 테스트로 검증된 OpenAPI 3 명세를 생성한다. 운영 코드에는 문서화 어노테이션과 런타임 문서 의존성을 추가하지 않는다.

이번 구현 범위는 다음으로 제한한다.

- REST Docs 및 `restdocs-api-spec` 빌드 구성
- `src/test/kotlin/com/heymoa/support/docs`의 공통 문서화 지원 코드
- 운영 `SecurityConfig`를 사용하는 Web MVC 슬라이스 테스트 기반
- `UserControllerDocsTest`의 성공, 401, 404 문서화
- `build/api-spec/openapi3.yml` 생성 및 정규화
- 나머지 HTTP Controller의 후속 문서화 범위 정의

Asciidoctor HTML, Swagger UI, springdoc, WebSocket 프로토콜 문서는 이번 범위에서 제외한다.

## 2. 기술 선택

현재 프로젝트는 Spring Boot 3.5와 Jackson 2를 사용한다. `restdocs-api-spec` 0.20.1의 OpenAPI generator는 Spring Boot 4 및 Jackson 3 런타임을 선언하므로 이번에는 다음 버전을 사용한다.

- `com.epages.restdocs-api-spec` Gradle plugin: `0.19.4`
- `com.epages:restdocs-api-spec-mockmvc`: `0.19.4`
- `org.springframework.restdocs:spring-restdocs-mockmvc`: Spring Boot 의존성 관리 버전

문서화 테스트는 `@SpringBootTest`나 독립 `standaloneSetup`이 아니라 `@WebMvcTest`를 사용한다. Controller 계약과 실제 Security 필터를 검증하면서 application 서비스와 데이터베이스는 MockK 테스트 대역으로 격리한다.

## 3. 테스트 아키텍처

공통 지원 코드는 모두 다음 패키지에 둔다.

```text
src/test/kotlin/com/heymoa/support/docs
├── AbstractWebTest.kt
├── AbstractDocsTest.kt
├── AppResponseDocumentation.kt
├── DocsDescriptorAttributes.kt
├── DocsFixtures.kt
├── OpenApi3Normalizer.kt
├── WithMockMember.kt
└── WithMockMemberSecurityContextFactory.kt
```

### 3.1 `AbstractWebTest`

- `MockMvc`와 `ObjectMapper`를 공통 제공한다.
- 운영 `SecurityConfig`를 가져온다.
- `GlobalExceptionHandler`, `RestAuthenticationEntryPoint`, `RestAccessDeniedHandler`, `AppResponseWriter`를 실제 빈으로 사용한다.
- Security 설정에 필요한 OAuth2/JWT 부속 의존성만 테스트 대역으로 제공한다.
- `application-test.yml`에 결합된 실제 `AuthProperties`를 사용한다.

### 3.2 `AbstractDocsTest`

`AbstractWebTest`를 상속하고 다음 문서화 기능을 제공한다.

- REST Docs 출력 디렉터리: `build/generated-snippets`
- 요청 및 응답 JSON pretty print
- `restdocs-api-spec` resource snippet 생성
- 공통 문서 descriptor와 정규화 메타데이터 지원

구체적인 Docs 테스트는 대상 Controller 패키지에 둔다. 각 테스트는 자신의 Controller만 웹 슬라이스에 포함한다.

```kotlin
@WebMvcTest(UserController::class)
class UserControllerDocsTest : AbstractDocsTest()
```

전체 Controller를 한 테스트 Context에 넣지 않는다. 각 `XxxControllerDocsTest`는 필요한 application 서비스만 `@MockkBean`으로 선언한다.

### 3.3 테스트 인증

`WithMockMember`는 기본 13자리 TSID 사용자 ID 또는 명시적으로 받은 사용자 ID로 실제 애플리케이션 인증 객체를 생성한다.

```kotlin
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
@WithSecurityContext(factory = WithMockMemberSecurityContextFactory::class)
annotation class WithMockMember(
    val userId: String = DocsFixtures.MEMBER_ID,
)
```

Factory는 `UserAuthenticationToken.authenticated(userId)`를 `SecurityContext`에 넣는다. 따라서 Controller의 `@AuthenticationPrincipal UserPrincipal`은 운영과 동일하게 동작한다.

성공 및 인증 후 발생하는 업무 예외 테스트에는 `@WithMockMember`를 사용한다. 401 테스트에는 인증 어노테이션을 사용하지 않고 운영 필터 체인, `RestAuthenticationEntryPoint`, `AppResponseWriter`를 실제로 통과시킨다.

## 4. 문서 식별자와 operation 병합

문서 식별자는 다음 규칙을 사용한다.

```text
{operationId}_Success
{operationId}_{ExceptionName}
{operationId}_Unauthorized
{operationId}_Forbidden
{operationId}_BadRequest
```

예:

```text
getCurrentUser_Success
getCurrentUser_UserNotFoundException
getCurrentUser_Unauthorized
```

`restdocs-api-spec`은 동일한 path와 HTTP method의 resource를 묶고 status별 응답으로 병합한다. 서로 다른 문서 식별자를 사용하므로 스니펫은 덮어쓰이지 않는다. 생성기가 공통 접두사에서 만든 `getCurrentUser_`의 마지막 밑줄은 정규화 단계에서 제거해 최종 operation ID를 `getCurrentUser`로 만든다.

동일한 status에서 여러 업무 예외가 발생하면 하나의 response와 여러 example로 표현한다. example key는 내부 예외 클래스가 아니라 외부 계약인 `error.code`로 정규화한다.

```yaml
"404":
  description: 요청한 리소스를 찾을 수 없음
  content:
    application/json:
      schema:
        $ref: "#/components/schemas/AppErrorResponse"
      examples:
        NOTE_NOT_FOUND:
          summary: 노트를 찾을 수 없음
          value:
            success: false
            data: null
            error:
              code: NOTE_NOT_FOUND
              message: 노트를 찾을 수 없습니다.
              details: null
        PROJECT_NOT_FOUND:
          summary: 프로젝트를 찾을 수 없음
          value:
            success: false
            data: null
            error:
              code: PROJECT_NOT_FOUND
              message: 프로젝트를 찾을 수 없습니다.
              details: null
```

동일 status의 응답 구조가 같으면 하나의 schema를 공유한다. 검증 오류처럼 구조가 별도 계약이면 전용 schema를 사용하고, 실제로 서로 다른 여러 구조가 필요한 경우에만 `oneOf`를 사용한다.

## 5. 문서 계약 규칙

각 operation에는 다음 정보를 반드시 지정한다.

- 고유하고 정규화된 operation ID
- 도메인별 tag
- 한글 summary와 description
- HTTP method와 URL template
- 성공 및 핵심 예외 status
- path/query parameter
- request/response field
- 계약상 의미가 있는 header
- 인증 필요 여부

### 5.1 상태와 예외

문서화 대상은 다음으로 제한한다.

- 성공 응답
- API별 명시적 업무 예외
- 요청 DTO 또는 method parameter 검증 실패 400
- 보호 API의 401
- 실제 권한 분기가 있는 API의 403

일반 500, 현재 코드에서 발생하지 않는 가상 예외, 내부 스택 트레이스는 명세에 추가하지 않는다.

상태 설명은 정규화 단계에서 의미 있는 문장으로 바꾼다. 같은 status에 여러 예외가 있으면 status 설명은 공통 의미를 사용하고 각 example의 `error.code`, summary, value로 실패를 구분한다.

### 5.2 header

- `Content-Type`과 `Accept`는 OpenAPI `content`에 표현되므로 header parameter로 중복 문서화하지 않는다.
- `Set-Cookie`, `Location`, 멱등성 키처럼 계약상 의미가 있는 header만 문서화한다.
- access token은 일반 Cookie parameter가 아니라 OpenAPI Security Scheme으로 표현한다.
- refresh/logout의 refresh token 쿠키는 해당 API가 구현될 때 쿠키 입력 계약으로 별도 기술한다.

### 5.3 parameter와 field

- URL template 보존을 위해 `RestDocumentationRequestBuilders`를 사용한다.
- 모든 path parameter와 실제 query parameter를 기술한다.
- 각 항목에 JSON/OpenAPI 타입, 설명, required, nullable, example을 지정한다.
- Bean Validation의 길이, 범위, pattern을 명세에 반영한다.
- enum은 가능한 값을 모두 명세에 반영한다.
- 실제 기본값이 있는 경우에만 default를 지정한다.
- 외부 TSID는 string, 길이 13, Crockford Base32 pattern과 실제 형태의 예시를 사용한다.

`optional`과 `nullable`은 다음처럼 구분한다.

- required: 항목이 반드시 존재한다.
- optional: 항목이 생략될 수 있다.
- nullable: 항목은 존재하지만 값이 null일 수 있다.
- optional + nullable: 항목이 생략되거나 null일 수 있다.

`restdocs-api-spec`이 optional과 nullable을 완전히 분리하지 못하므로 descriptor에 문서 전용 속성을 기록하고 `OpenApi3Normalizer`가 최종 schema를 보정한다. 동일한 방식으로 parameter example, enum, format, pattern, 길이 및 범위를 보정한다.

예:

```yaml
- name: status
  in: query
  required: false
  description: 조회할 전사 세션 상태
  schema:
    type: string
    enum: [READY, ACTIVE, COMPLETED, INTERRUPTED]
  example: ACTIVE
```

```yaml
- name: workspaceId
  in: path
  required: true
  description: 워크스페이스의 13자리 TSID
  schema:
    type: string
    minLength: 13
    maxLength: 13
    pattern: "^[0-9A-HJKMNP-TV-Z]{13}$"
  example: 0HZX2K7M9Q4AC
```

### 5.4 공통 `AppResponse`

`AppResponseDocumentation`은 다음 descriptor를 제공한다.

```text
successResponseFields(vararg dataFields)
errorResponseFields()
validationErrorResponseFields()
```

`dataFields`는 API별 `data` 하위 descriptor를 가변 인자로 받는다.

성공 응답의 공통 필드:

- `success`: required, non-null boolean
- `data`: required, 성공 데이터는 non-null
- `error`: required, nullable, 성공 시 null

실패 응답의 공통 필드:

- `success`: required, non-null boolean
- `data`: required, nullable, 실패 시 null
- `error`: required, non-null object
- `error.code`: required, non-null string
- `error.message`: required, non-null string
- `error.details`: required, nullable array
- `error.details[].field`: details 항목이 있으면 required string
- `error.details[].message`: details 항목이 있으면 required string

실패 응답은 공통 `AppErrorResponse` schema를 사용한다. 검증 오류는 같은 외피를 사용하면서 `details` example과 필드 정보를 제공한다.

## 6. Security 명세

`restdocs-api-spec` 0.19.4는 access-token 쿠키를 Security Scheme으로 자동 인식하지 않으므로 정규화 단계에서 다음 scheme을 추가한다.

```yaml
components:
  securitySchemes:
    accessCookie:
      type: apiKey
      in: cookie
      name: access_token
      description: 로그인 후 발급되는 HttpOnly access token 쿠키
```

보호 operation에는 다음을 추가한다.

```yaml
security:
  - accessCookie: []
```

공개 operation은 `security: []`로 명시한다. 현재 공개 HTTP API는 다음과 같다.

- `POST /v1/auth/refresh`
- `POST /v1/auth/logout`
- OAuth2 framework endpoints `/v1/auth/oauth2/**`는 이번 명세 생성 대상에서 제외

공통 401 응답은 실제 필터 체인을 통과하는 대표 테스트로 검증하고 `components.responses.Unauthorized`로 만든다. 정규화 단계에서 모든 보호 operation이 이를 참조하게 한다. Controller마다 동일한 401 테스트를 반복하지 않는다.

403은 다음처럼 실제 실패 경로가 있는 operation에만 추가한다.

- Spring Security에 URL 또는 method 권한 규칙이 존재하는 경우
- application의 실제 업무 권한 예외가 외부 403으로 매핑되는 경우

현재 `SecurityConfig`는 일반 HTTP API에 인증 여부만 요구하므로 가상의 Spring Security 403은 만들지 않는다. 워크스페이스 수정과 프로젝트 삭제 등의 `WorkspaceAccessDeniedException`은 해당 Controller Docs 테스트에서 직접 문서화한다.

## 7. OpenAPI 생성 파이프라인

Gradle `openapi3` 명령 하나로 다음 흐름을 수행한다.

```text
Docs 테스트 실행
→ build/generated-snippets/**/resource.json
→ restdocs-api-spec 원본 openapi3.yaml 생성
→ OpenApi3Normalizer 실행
→ build/api-spec/openapi3.yml 생성
```

정규화 단계는 원본 YAML과 resource snippet의 문서 전용 속성을 읽어 다음을 처리한다.

- operation ID 마지막 밑줄 제거
- `accessCookie` Security Scheme 추가
- 보호 operation에 security 및 공통 401 추가
- 공개 operation에 `security: []` 지정
- optional과 nullable 구분 보정
- field/parameter example, enum, format, pattern, 길이 및 범위 보정
- 동일 status 예외 example key를 `error.code`로 변경
- status description 보정
- 공통 오류 component schema/response 생성
- 파일 확장자를 `.yml`로 확정하고 중간 `.yaml` 제거

최종 산출물은 Git에 커밋하지 않는다.

```text
build/api-spec/openapi3.yml
```

메타데이터는 환경 중립적으로 다음과 같이 설정한다.

```yaml
info:
  title: Heymoa API
  description: Heymoa 서버 REST API
  version: 1.0.0
servers:
  - url: /
```

## 8. `UserControllerDocsTest`

이번 구현에서 다음 세 문서 테스트를 작성한다.

| 문서 식별자 | 조건 | status | 오류 코드 |
|---|---|---:|---|
| `getCurrentUser_Success` | 인증 사용자 조회 성공 | 200 | 없음 |
| `getCurrentUser_UserNotFoundException` | 인증 사용자를 찾지 못함 | 404 | `USER_NOT_FOUND` |
| `getCurrentUser_Unauthorized` | 인증 정보 없음 | 401 | `UNAUTHORIZED` |

### 8.1 성공

- `@WithMockMember` 사용자 ID가 `GetCurrentUserInfoService`로 전달되는지 검증한다.
- 200, JSON content type, `AppResponse` 외피와 `data.userId`, `data.name`, `data.email`을 검증한다.
- `userId`는 required, non-null, 13자리 TSID로 기술한다.
- 실제 응답 JSON을 example로 사용한다.

### 8.2 사용자 없음

- 인증된 요청에서 서비스가 `UserNotFoundException`을 던지게 한다.
- `GlobalExceptionHandler`가 만든 실제 404 응답을 검증한다.
- `USER_NOT_FOUND` 코드와 사용자용 메시지를 example로 기록한다.

### 8.3 인증 없음

- 인증 어노테이션 없이 요청한다.
- Controller 및 application 서비스가 호출되지 않고 실제 Security 필터가 401을 만드는지 검증한다.
- `UNAUTHORIZED` 공통 응답을 example로 기록한다.

세 resource는 최종적으로 하나의 operation으로 병합된다.

```yaml
/v1/users/me:
  get:
    operationId: getCurrentUser
    tags: [Users]
    summary: 현재 사용자 조회
    description: 현재 인증된 사용자의 기본 정보를 조회한다.
    security:
      - accessCookie: []
    responses:
      "200":
        description: 현재 사용자 조회 성공
      "401":
        $ref: "#/components/responses/Unauthorized"
      "404":
        description: 사용자를 찾을 수 없음
```

## 9. 후속 Controller 문서화 범위

이번에는 다음 테스트를 구현하지 않지만 후속 `XxxControllerDocsTest`가 따라야 할 범위를 고정한다.

| Controller | 성공 | 핵심 예외 및 계약 |
|---|---|---|
| `AuthController` | refresh 200, logout 200 | refresh 400, refresh token 쿠키 입력, `Set-Cookie`, 공개 operation |
| `WorkspaceController` | 200/201 | 검증 400, 사용자·워크스페이스 404, 관리자 권한 403 |
| `ProjectController` | 200/201/204 | 검증 400, 워크스페이스·프로젝트 404, 삭제 권한 403, 노트 존재 409 |
| `NoteController` | 200/201 | 검증 400, 프로젝트·노트·워크스페이스 404 |
| `TranscriptionSessionController` | 200/201 | 검증 400, 세션·노트·프로젝트·워크스페이스 404, 진행 세션 존재 409 |
| `TranscriptController` | 200 | path 검증 400, 노트·프로젝트·워크스페이스 404 |

모든 보호 operation에는 공통 `accessCookie`와 401을 적용한다. 업무 403, 404, 409는 실제로 해당 operation에서 발생하는 경우에만 테스트와 example을 추가한다.

## 10. 프로젝트 규칙 반영

구현 시 `AGENTS.md` 테스트 가이드에 다음 규칙을 추가한다.

- REST Docs 기반 문서화 테스트는 `XxxControllerDocsTest`로 명명한다.
- 공통 문서화 지원 코드는 `src/test/kotlin/com/heymoa/support/docs`에 둔다.
- 성공, 요청 검증, 인증/인가, 핵심 업무 예외만 문서화한다.
- OpenAPI 산출물은 `build/api-spec/openapi3.yml`로 생성하고 Git에 커밋하지 않는다.

## 11. 완료 조건

다음 명령이 성공해야 한다.

```bash
./gradlew test
./gradlew openapi3
```

최종 결과는 다음을 만족해야 한다.

- `build/api-spec/openapi3.yml`이 생성된다.
- 중간 `openapi3.yaml`은 남지 않는다.
- `/v1/users/me` GET에 `200`, `401`, `404`가 존재한다.
- operation ID는 `getCurrentUser`이다.
- `accessCookie`는 `in: cookie`, `name: access_token`이다.
- 공통 응답의 required/nullable 구분이 실제 JSON과 일치한다.
- 각 status에 실제 응답 example이 존재한다.
- Swagger/springdoc 런타임 의존성이나 문서 어노테이션을 다시 도입하지 않는다.
- 기존 전체 테스트와 Spotless 검사가 통과한다.
