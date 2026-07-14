# 문서화 테스트 에이전트 가이드 설계

## 목적

`src/test/kotlin/com/heymoa/support/docs`의 지원 코드가 많아져도 에이전트가 전체 구현을 역추적하지 않고 일관된 REST Docs 테스트를 작성할 수 있도록, 해당 경로에 범위가 한정되는 `AGENTS.md`를 제공한다.

## 배치와 적용 범위

- 가이드는 `src/test/kotlin/com/heymoa/support/docs/AGENTS.md`에 둔다.
- 루트 `AGENTS.md`의 REST Docs 원칙을 반복하기보다, 지원 코드의 사용법과 실제 작업 절차를 구체화한다.
- 가이드는 지원 코드 자체를 수정하는 작업과 다른 패키지에 `XxxControllerDocsTest`를 추가하는 작업 모두에서 참고할 수 있도록 작성한다.

## 포함할 내용

### 지원 코드 지도

다음 구성요소의 책임과 사용 시점을 설명한다.

- `AbstractWebTest`: Security, 전역 예외 처리기와 Web MVC 공통 구성을 로드한다.
- `AbstractDocsTest`: REST Docs가 적용된 `MockMvc`를 구성한다.
- `AppResponseDocumentation`: 공통 성공·오류 응답 필드를 기술한다.
- `docsField`, `docsParameter`: OpenAPI로 전달할 nullable, example, enum, format, pattern, 길이와 범위 정보를 기록한다.
- `tsidField`, `tsidParameter`, `instantField`: 반복되는 TSID 및 시각 필드 계약을 표현한다.
- `DocsFixtures`: 문서 예시에 사용할 고정되고 재현 가능한 값을 제공한다.
- `WithMockMember`: 보호 API의 인증 사용자를 구성한다.
- `OpenApi3Normalizer`: 생성된 중간 명세를 최종 `openapi3.yml` 계약으로 정규화한다.

### 문서화 테스트 작업 흐름

에이전트가 다음 순서로 작업하도록 안내한다.

1. 실제 Controller, 요청·응답 DTO, 전역 예외 매핑, Security 설정을 먼저 확인한다.
2. `XxxControllerDocsTest`를 만들고 대상 Controller 하나만 `@WebMvcTest`에 지정한다.
3. Controller 의존 서비스만 `@MockkBean`으로 선언한다.
4. 성공, 요청 검증 400, 인증 401, 실제 인가 403, 명시적인 핵심 업무 예외만 선택한다.
5. HTTP status와 핵심 response body를 검증한 뒤 REST Docs snippet을 생성한다.
6. 요청·응답 field, path/query parameter, header와 cookie의 계약 메타데이터를 빠짐없이 기술한다.
7. 테스트와 OpenAPI 생성을 실행하고 최종 YAML을 확인한다.

### 계약 규칙

- 문서 식별자는 `{operationId}_Success`, `{operationId}_{ExceptionName}`, `{operationId}_Unauthorized`, `{operationId}_Forbidden`, `{operationId}_BadRequest` 형식을 따른다.
- 동일한 path/method/status의 여러 업무 예외는 별도 테스트와 식별자로 문서화하고, 최종 OpenAPI에서는 외부 오류 코드를 key로 한 여러 example로 병합한다.
- `optional`은 필드나 parameter의 존재 여부이고 `nullable`은 존재하는 값이 `null`일 수 있는지 여부다.
- 런타임 snippet 검증을 위해 `optional = true`가 필요하지만 API 계약상 필수인 조건부 필드는 `contractRequired = true`를 함께 사용한다.
- enum, 실제 example, date-time 및 정수 format, TSID pattern과 길이, 숫자 min/max를 가능한 한 구체적으로 기록한다.
- 보호 API 성공·업무 예외 테스트에는 `@WithMockMember`를 사용한다. 공통 401은 생성 과정에서 보호 operation에 추가되므로 모든 API마다 중복 테스트하지 않는다.
- refresh/logout처럼 공개 처리되는 인증 API의 cookie/header는 실제 HTTP 요청과 문서 snippet 모두에 반영한다.

### 예제와 체크리스트

- `AbstractDocsTest`를 상속하는 최소 `XxxControllerDocsTest` 예제를 제공한다.
- 예제에는 성공 응답, path parameter, 공통 응답 필드와 `resourceDetails` 구성을 포함한다.
- 기존 구현을 그대로 복사하도록 유도하지 않고 endpoint 특성에 따라 request fields, query parameters, headers와 오류 테스트를 추가하도록 주석으로 안내한다.
- 완료 체크리스트에는 naming, status/body assertion, schema 이름, field metadata, 예외 범위, 인증 여부, 최종 YAML 확인을 포함한다.

## 금지 사항

- Controller 여러 개를 하나의 `@WebMvcTest`에 로드하지 않는다.
- 발생하지 않는 가상 오류나 일반 500을 문서화하지 않는다.
- application/domain 모델을 외부 schema로 직접 노출하지 않는다.
- 임의의 동적 값이나 숫자 TSID를 example로 사용하지 않는다.
- 일반 문서화 테스트 작성만을 위해 `OpenApi3Normalizer`를 직접 호출하거나 수정하지 않는다.
- `build/api-spec/openapi3.yml`과 REST Docs build 산출물을 커밋하지 않는다.

## 검증

가이드가 지시할 기본 검증 명령은 다음과 같다.

```shell
./gradlew test spotlessCheck openapi3
```

생성 후 `build/api-spec/openapi3.yml`에서 대상 operation의 operationId, security, status별 examples, required/nullable, enum/example/format/제약 조건을 직접 확인한다.

