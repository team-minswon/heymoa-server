# Spring REST Docs OpenAPI Design

## Goal

RealIllust 서버에 테스트 기반 API 문서화 체계를 도입한다.

목표는 production controller, DTO, application 코드에 Swagger/OpenAPI annotation을 흩뿌리지 않고, WebMvc 문서 테스트가 실제 요청/응답 contract를 검증하면서 OpenAPI 3 spec을 생성하게 하는 것이다.

이번 설계는 전체 API 문서화가 아니라 문서화 인프라의 첫 도입을 다룬다. 첫 대상은 public developer API의 핵심 진입점인 `POST /v1/analyses`다.

## Non-Goals

이번 범위에서 제외한다.

- 모든 API 문서화
- 전체 공통 예외 catalog 완성
- error code markdown 자동 생성
- OpenAPI 후처리 병합
- Swagger UI 배포 자동화
- RestAssured E2E를 Spring REST Docs로 전환
- production 코드에 Swagger/OpenAPI annotation 추가

## Current State

현재 서버는 단일 모듈 Kotlin Spring Boot 프로젝트다.

- Spring Boot `3.5.16`
- Kotlin `2.3.21`
- Java `21`
- 테스트는 `@SpringBootTest + RestAssured + Testcontainers` E2E 중심
- WebMvc slice 문서 테스트는 아직 없음
- 공통 응답은 `AppResponse<T>`를 사용
- 공통 에러는 `AppErrorType`과 `GlobalExceptionHandler`를 사용

현재 응답 형식은 다음과 같다.

성공:

```json
{
  "success": true,
  "data": {},
  "error": null
}
```

실패:

```json
{
  "success": false,
  "data": null,
  "error": {
    "code": "QUOTA_EXCEEDED",
    "message": "월간 사용량 한도를 초과했습니다.",
    "details": null
  }
}
```

## Design Summary

문서 테스트와 동작 검증의 역할을 분리한다.

```mermaid
flowchart TD
    A["Docs test<br/>@WebMvcTest + MockMvc"] --> B["Spring REST Docs snippets"]
    B --> C["epages openapi3 task"]
    C --> D["build/api-spec/openapi3.yaml"]
    D --> E["copyOpenApiSpec task"]
    E --> F["src/main/resources/static/api-docs/openapi3.yaml"]
    G["src/main/resources/static/api-docs/index.html"] --> F

    H["RestAssured E2E"] --> I["real filters, DB, transaction, security flow"]
```

`@WebMvcTest + MockMvc`는 API 문서 생성과 controller contract 검증을 담당한다.

기존 `RestAssured` E2E는 실제 API key 인증, rate limit, idempotency, quota, DB 저장 흐름을 검증한다.

## Dependency Strategy

Spring Boot 3.5 기준으로 다음 라인을 우선 사용한다.

- `org.springframework.restdocs:spring-restdocs-mockmvc`
- `com.epages:restdocs-api-spec-mockmvc:0.19.4`
- Gradle plugin `com.epages.restdocs-api-spec:0.19.4`

`0.19.x`는 Spring Boot 3.x 대응 라인이다. 다만 실제 도입 시 Gradle task와 MockMvc 문서 테스트를 최소 API 하나로 먼저 검증한다. 호환성 문제가 있으면 plugin version을 고정 변경하거나 REST Docs snippets까지만 먼저 도입한다.

### Version Migration Note

초기 구현은 Spring Boot 4.1.0, Java 25, Jackson 3, `restdocs-api-spec` 0.20.1 기준으로 시작했지만, 문서화 테스트와 Spring Security 주변 생태계의 안정성을 우선해 Spring Boot 3.5.x와 Java 21로 조정했다.

현재 확정한 버전은 다음과 같다.

- Spring Boot: `3.5.16`
- Java toolchain: `21`
- RestAssured: `5.5.7`
- `restdocs-api-spec`: `0.19.4`
- `springmockk`: `4.0.2`
- Jackson Kotlin module: `com.fasterxml.jackson.module:jackson-module-kotlin`

이 변경으로 Boot 4 전용 starter와 테스트 패키지를 사용하지 않는다. Web starter는 `spring-boot-starter-web`, 테스트 starter는 `spring-boot-starter-test`, Flyway는 `org.flywaydb:flyway-core`와 `flyway-database-postgresql` 조합을 사용한다.

## Gradle Tasks

OpenAPI 생성과 정적 리소스 복사를 분리한다.

```text
test
  -> openapi3
  -> copyOpenApiSpec
```

생성 파일:

```text
build/api-spec/openapi3.yaml
```

복사 대상:

```text
src/main/resources/static/api-docs/openapi3.yaml
```

Swagger UI 파일:

```text
src/main/resources/static/api-docs/index.html
```

Swagger UI는 CDN의 `swagger-ui-dist@5.32.8`을 사용하고, 같은 디렉터리의 `./openapi3.yaml`을 읽는다.

## Test Structure

문서 테스트는 다음 구조를 사용한다.

```text
src/test/kotlin/com/realillust/docs
├── support
│   ├── AbstractDocsTest.kt
│   └── dsl
│       ├── DocsField.kt
│       └── RestDocsDsl.kt
└── analysis
    └── AnalysisV1DocsTest.kt
```

초기부터 `AbstractWebTest`와 `AbstractDocsTest`를 분리한다. 이전 프로젝트의 구조처럼 WebMvc slice 공통 설정과 REST Docs 전용 MockMvc 재구성을 분리해야, 일반 web slice 테스트와 문서화 테스트가 같은 기반을 공유할 수 있다.

- `AbstractWebTest`: `@WebMvcTest`, `MockMvc`, `ObjectMapper`, controller dependency mock, active profile을 담당한다.
- `AbstractDocsTest`: `RestDocumentationExtension`, REST Docs MockMvc configuration, endpoint documentation helper를 담당한다.

이번 phase에서는 `AnalysisV1Controller` 중심으로 최소 mock만 둔다. 모든 controller를 하나의 `AbstractWebTest`에 계속 추가하는 방식은 피한다. controller가 늘어나면 공용 base가 불필요한 controller와 mock을 모두 끌어안게 되고, unrelated controller 변경으로 문서 테스트가 깨질 수 있다.

권장 분리 기준은 다음과 같다.

- `AbstractDocsTest`: REST Docs 설정, JSON request helper, principal helper처럼 controller와 무관한 기능만 둔다.
- controller별 base: `AnalysisDocsTestSupport`, `WebhookDocsTestSupport`처럼 `@WebMvcTest(controllers = [...])`와 해당 controller mock만 둔다.
- concrete docs test: 실제 operation별 문서화와 request/response field 정의만 둔다.

현재는 문서화 대상이 `AnalysisV1Controller` 하나뿐이므로 기존 `AbstractWebTest`를 analysis-only base로 유지한다. 두 번째 controller 문서 테스트를 추가하는 시점에 controller별 base로 분리한다.

## WebMvc Slice Policy

문서 테스트는 `@WebMvcTest`를 사용한다.

- Controller는 실제 bean을 사용한다.
- Service, handler, repository는 mock 처리한다.
- DB, Testcontainers, 외부 HTTP client에 의존하지 않는다.
- 보안 전체 chain을 재현하려고 하지 않는다.
- controller method가 요구하는 principal은 Spring Security test support 또는 테스트 전용 helper로 주입한다.

문서 테스트에서 보안 필터의 모든 동작을 검증하지 않는다. API key 인증 실패, revoked key, quota 저장, idempotency 저장 같은 동작은 기존 E2E와 application 테스트가 담당한다.

## Request Body Fixture Policy

문서 테스트의 request body는 다음 우선순위로 만든다.

1. production request DTO가 이미 있으면 해당 DTO를 그대로 사용한다.
2. production controller가 아직 `ObjectNode` 또는 `JsonNode`처럼 raw payload를 받는 경우에는 docs test 내부에 `private data class` fixture를 둔다.
3. production contract와 문서 예시의 형식이 다를 때만 docs 전용 DTO를 둔다.

`mapOf`는 중첩 구조와 필드명이 문자열로 흩어져 계약 표현력이 약하므로 사용하지 않는다. `AnalysisV1Controller`의 `POST /v1/analyses`는 현재 production request DTO가 없고 `ObjectNode`를 받으므로, 이번 phase에서는 `objectMapper.createObjectNode()`로 production controller의 raw JSON 계약을 그대로 표현한다.

## Common Response Reuse

공통 응답 문서화 DSL은 production의 중앙 정의를 재사용한다.

- 성공 응답의 바깥 필드는 `AppResponse` 구조를 기준으로 문서화한다.
- 실패 응답의 `error.code`, `error.message`, HTTP status는 `AppErrorType`을 사용한다.
- 테스트마다 `"QUOTA_EXCEEDED"` 같은 문자열을 직접 반복하지 않는다.

예상 DSL:

```kotlin
responseBody {
    appSuccessFields()
    field("data.analysisId", "analysis ID", "00000000-0000-0000-0000-000000000000")
    field("data.status", "analysis 상태", "RECEIVED")
}
```

```kotlin
responseBody {
    appErrorFields(AppErrorType.QUOTA_EXCEEDED)
}
```

`appErrorFields(errorType)`는 다음 값을 `AppErrorType`에서 가져온다.

- `error.code`: `errorType.name`
- `error.message`: `errorType.message`
- response status: `errorType.status`

이 방식은 에러 코드 문자열과 메시지가 문서 테스트 안에서 drift 되는 문제를 줄인다. 단, 문서 테스트가 production enum에 의존하므로 `AppErrorType` 변경은 문서 contract 변경으로 취급한다.

## Field DSL Scope

초기 DSL은 작게 시작한다. DSL 자체를 별도 unit test로 검증하지 않는다. `FieldDescriptor` helper의 내부 속성을 확인하는 테스트는 실제 문서 품질을 보장하지 못하므로, support 코드는 실제 `AnalysisV1DocsTest`와 `openapi3` 생성으로 검증한다.

필수 helper:

- `field(path, description, example)`
- `optionalField(path, description, example)`
- `nullField(path, description)`
- `ignoredField(path)`
- `appSuccessFields()`
- `appErrorFields(errorType: AppErrorType)`

Validation error DSL, page response DSL, error code catalog DSL은 다음 phase에서 추가한다. 현재 `POST /v1/analyses`에는 page 응답이 필요하지 않다.

## Initial API Documentation Scope

첫 문서화 대상은 `AnalysisV1Controller`의 analysis 생성 API다.

### Success Case

```http
POST /v1/analyses
Authorization: Bearer <api-key>
Content-Type: application/json
Idempotency-Key: <optional-key>

{
  "input": {
    "kind": "untyped",
    "value": "sample"
  }
}
```

Response:

```http
202 Accepted
```

문서화 필드:

- request header `Authorization`
- optional request header `Idempotency-Key`
- request body는 아직 grey zone이므로 relaxed 방식으로 최소 필드만 문서화한다.
- response `success`
- response `data.analysisId`
- response `data.status`
- response `error`

### Domain Failure Case

초기 실패 케이스는 quota 초과로 둔다.

```http
402 Payment Required
```

`AppErrorType.QUOTA_EXCEEDED`를 재사용해 문서화한다.

API key 인증 실패, rate limit, idempotency conflict는 초기 phase에서 개별 문서 테스트에 넣지 않는다. 이들은 공통 예외 또는 후속 developer API 문서화 단계에서 정리한다.

## Swagger UI Static Page

정적 페이지를 추가한다.

```text
src/main/resources/static/api-docs/index.html
```

페이지는 다음 spec 파일을 읽는다.

```javascript
url: './openapi3.yaml'
```

로컬 실행 후 접근 경로:

```text
http://localhost:8080/api-docs/index.html
```

정적 파일은 인증 없이 접근 가능한지 보안 설정을 확인한다. 현재 main security chain은 명시적 allowlist 없이 대부분 authenticated이므로, static resource 접근이 막히면 `/api-docs/**` permitAll을 별도 반영한다.

## CI Strategy

초기에는 기존 `test`에 문서 테스트를 포함한다.

추가 task:

```text
./gradlew test openapi3 copyOpenApiSpec
```

PR 검증에서 `test`가 실패하면 REST Docs snippets가 생성되지 않으므로 OpenAPI 생성도 실패하게 된다.

`copyOpenApiSpec`는 `openapi3`에 의존한다. 따라서 복사 task 실행 시 spec이 최신 상태로 생성된다.

## Risks

### epages and Spring Boot 3.5 Compatibility

`restdocs-api-spec` `0.19.x`는 Spring Boot 3.x 대응 라인이고, 실제 Gradle plugin과 MockMvc 조합은 프로젝트에서 검증해야 한다. 첫 API 하나만 도입해 검증하는 이유가 여기에 있다.

### Security Slice Complexity

`@WebMvcTest`에서 실제 security chain 전체를 재현하면 문서 테스트가 무거워진다. 초기에는 principal 주입 helper를 사용하고, 인증 실패 자체는 E2E에서 검증한다.

### Grey Zone Request Payload

analysis request payload는 아직 최종 contract가 아니다. 따라서 문서에는 임시 contract임을 명확히 하고, relaxed request field 문서화를 사용한다. 향후 request schema가 확정되면 문서 테스트를 엄격하게 바꾼다.

### Generated Spec in Source Tree

`src/main/resources/static/api-docs/openapi3.yaml`은 생성물이다. 운영 전에는 source tree에 복사해 Swagger UI에서 바로 확인하는 편의성을 우선한다. 나중에 CI artifact 또는 docs 배포 파이프라인이 생기면 build output만 배포하는 방식으로 변경할 수 있다.

## Acceptance Criteria

- `./gradlew test`가 성공한다.
- `./gradlew openapi3`가 성공한다.
- `./gradlew copyOpenApiSpec`가 성공한다.
- `build/api-spec/openapi3.yaml`이 생성된다.
- `src/main/resources/static/api-docs/openapi3.yaml`이 자동 복사된다.
- `src/main/resources/static/api-docs/index.html`이 추가된다.
- `AnalysisV1DocsTest`가 `POST /v1/analyses` 성공 케이스를 문서화한다.
- `AnalysisV1DocsTest`가 `QUOTA_EXCEEDED` 실패 케이스를 `AppErrorType` 기반으로 문서화한다.
- production controller/DTO에는 Swagger/OpenAPI annotation이 추가되지 않는다.

## Future Work

다음 phase에서 확장한다.

- `GET /v1/analyses/{analysisId}` 문서화
- organization console 조회 API 문서화
- API key 관리 API 문서화
- webhook endpoint/delivery API 문서화
- `GlobalExceptionHandlerDocsTest`
- validation error DSL
- page response DSL
- `AppErrorType` 기반 error code markdown 생성
- OpenAPI 후처리로 공통 security scheme, common response, tag description 보강
