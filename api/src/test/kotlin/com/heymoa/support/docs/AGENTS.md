# REST Docs Test Support Guide

이 디렉터리는 Spring REST Docs와 restdocs-api-spec을 이용해 `openapi3.yml`을 생성하는 테스트 지원 코드다. 루트 [`CLAUDE.md`](../../../../../../../../CLAUDE.md)와 `.claude/rules/`를 우선 적용하고, 아래 지침은 문서화 테스트 및 이 지원 코드를 다룰 때 추가로 적용한다.

## DocsTest는 문서를 만드는 자리다

같은 엔드포인트를 세 층이 본다. **목적이 달라서 나뉜 것이고, 같은 것을 세 번 검증하라는 뜻이 아니다.**

| 층 | 무엇을 | 어떻게 |
|---|---|---|
| **DocsTest** | **OpenAPI 스니펫을 만든다** | `AbstractWebTest`의 공유 `@WebMvcTest` 슬라이스, 서비스는 목 |
| API (`*ApiTest`) | API 하나를 진입부터 DB까지 | `AbstractApiTest` |
| 인수 (`*AcceptanceTest`) | 여러 API를 엮은 흐름 | `AbstractAcceptanceTest` |

검증 400·인가 403·핵심 업무 예외는 **DocsTest가 정본**이다. 계약 문서가 같이 나오기 때문이다.
`ApiTest`에서 같은 것을 다시 확인하면 훨씬 비싼 값(풀스택 + DB)을 치르고 같은 사실을 얻는다.

## 먼저 확인할 코드

문서화 테스트를 작성하기 전에 실제 Controller, presentation 요청·응답 DTO, Controller가 호출하는 application service, `GlobalExceptionHandler`와 매핑 표 `ErrorTypeMapping.kt`, `SecurityConfig`를 확인한다. 기존 DocsTest만 복사하여 실제 동작과 다른 예외나 계약을 만들지 않는다.

## 지원 코드 지도

- `AbstractWebTest`: Security, 전역 예외 처리, 쿠키 인증 resolver와 Web MVC 공통 bean을 로드한다. **모든 컨트롤러와 그 의존 목이 여기 한 곳에 있다** — Docs·Web 검사 전부가 이 컨텍스트 한 벌을 나눈다.
- `ApiSliceApplication`(`api/src/test/kotlin/com/heymoa/`): 슬라이스의 Boot 설정이다. 조립 모듈의 `Application` 은 api 에서 안 보이므로 `@WebMvcTest` 가 이것을 찾는다. 슬라이스 컨텍스트는 `AbstractWebTest` 한 벌이다 — 이 클래스나 검사 클래스에 애너테이션을 더하지 않는다.
- 이 모듈 테스트는 `realtime`·`infra`·`persistence` 클래스를 import 하지 않는다(컴파일이 막는다). 목·제외 항목은 api 가 보는 타입으로 적는다.
- 계약 생성: `./gradlew clean openapi3` 가 `:api:openapi3`(스니펫 `api/build/generated-snippets` → `api/build/api-spec/`, `OpenApi3Normalizer` 정규화)를 돌리고 루트가 `build/api-spec/openapi3.yml` 로 복사한다.
- `AbstractDocsTest`: `AbstractWebTest`를 확장하고 Spring Security 및 REST Docs가 적용된 `MockMvc`를 구성한다. 모든 `XxxControllerDocsTest`는 이 클래스를 상속한다.
- `AppResponseDocumentation`: 공통 `AppResponse` 성공·오류·validation 오류 필드를 제공한다. 공통 필드를 테스트마다 다시 선언하지 않는다.
- `DocsDescriptorAttributes`: `docsField`, `docsParameter`로 OpenAPI의 nullable, example, enum, format, pattern, 길이와 숫자 범위를 REST Docs descriptor에 기록한다.
- `ApiFieldDocumentation`: `tsidField`, `tsidParameter`, `instantField`처럼 반복되는 API 계약을 제공한다. 동일한 계약은 일반 descriptor보다 이 helper를 우선한다.
- `DocsFixtures`: 문서와 테스트에서 공유할 고정 example을 제공한다. 동적 시각, 무작위 값, 숫자로 직렬화한 TSID를 사용하지 않는다.
- `WithMockMember`, `WithMockMemberSecurityContextFactory`: 보호 API 테스트용 인증 사용자를 SecurityContext에 넣는다.
- `OpenApi3Normalizer`: 테스트가 생성한 resource metadata를 최종 OpenAPI 계약으로 정규화한다. operationId 정리, 동일 status example 병합, security, 공통 401, descriptor metadata 적용을 담당한다. 일반 DocsTest 추가만을 위해 직접 호출하거나 수정하지 않는다.
- WebSocket AsyncAPI 계약 검증 지원 코드는 이 디렉터리에 없다. realtime 모듈 테스트(`realtime/src/test/kotlin/com/heymoa/support/docs/asyncapi/`)에 있고, WebSocket 계약을 변경할 때는 그 디렉터리의 `AGENTS.md`를 읽는다.

## DocsTest 작성 순서

1. `XxxControllerDocsTest : AbstractDocsTest()`를 만든다. **`@WebMvcTest`·`@MockkBean`·`@Import`를 검사 클래스에 달지 않는다** — 하나라도 달면 캐시 키가 갈라져 슬라이스가 한 벌 더 뜬다.
2. Controller의 직접 의존 service는 `AbstractWebTest`의 `@MockkBean(types = [...])`에 더하고, 검사에서는 `@Autowired`로 받는다. 추가 presentation bean은 `AbstractWebTest`의 `@Import`에 더한다. 목은 검사마다 비워진다(`MockkClear.AFTER`).
3. 성공, 요청 validation 400, 실제 인가 403, 명시적인 핵심 업무 예외를 선정한다. 발생하지 않는 가상 예외와 일반 500은 만들지 않는다.
4. 보호 API의 성공·업무 예외 테스트에는 `@WithMockMember`를 붙인다. 공통 401은 normalizer가 보호 operation에 추가하므로 모든 endpoint에서 반복 테스트하지 않는다.
5. service stub을 실제 command 및 argument와 일치시키고 HTTP status, content type, 핵심 response body를 먼저 검증한다.
6. `MockMvcRestDocumentationWrapper.document`로 resource와 snippet을 작성한다.
7. service 호출 및 validation 실패 시 미호출 여부를 `verify`한다.
8. 전체 테스트와 OpenAPI 생성을 수행하고 최종 YAML 계약을 확인한다.

## Operation 및 오류 규칙

- identifier는 `{operationId}_Success`, `{operationId}_{ExceptionName}`, `{operationId}_Unauthorized`, `{operationId}_Forbidden`, `{operationId}_BadRequest` 중 하나를 사용한다.
- 같은 path/method/status에서 여러 업무 예외가 발생하면 예외별 테스트와 identifier를 각각 만든다. 최종 OpenAPI에서는 `error.code`를 key로 한 여러 response example로 병합되므로 테스트를 합치거나 하나를 생략하지 않는다.
- 문서화할 업무 예외는 `ErrorTypeMapping.kt`의 `errorTypeOf`에 명시적으로 매핑되고 요청자가 조치할 수 있는 핵심 예외로 제한한다.
- `resourceDetails()`에 tag, summary, description과 성공 또는 오류 response schema를 명시한다. 같은 operation의 모든 테스트에서 tag, summary, description을 동일하게 유지한다 — 갈리면 어느 문구가 살아남는지를 snippet 열거 순서가 정해 계약 diff가 비결정이 되므로, `OpenApi3Normalizer`가 생성 시점에 불일치를 실패로 끊는다. 문구는 공유 `private val`로 두고 성공·오류 테스트가 같이 쓴다.
- **요청 본문이 있으면 `requestSchema(Schema("..."))`를 준다. 그 operation의 오류 테스트에도 똑같이 준다.** 안 주면 생성기가 경로 해시로 이름을 짓고(`v1-agent-chats-chatId-messages-553441631`), 계약을 읽는 쪽이 그 이름으로 타입을 만든다. **성공 테스트만 주면 소용없다** — 같은 path/method의 resource들을 합칠 때 이름이 갈리면 자동 이름으로 떨어진다. 실제로 그렇게 해시가 남았다.

## Field와 Parameter 계약

- `optional = true`: JSON field 또는 query/header가 생략될 수 있다.
- `nullable = true`: field가 존재하면서 값이 `null`일 수 있다. optional과 별개다.
- snippet 검증상 optional이지만 API schema에서는 required여야 하는 조건부 field는 `optional = true, contractRequired = true`를 사용한다.
- 문자열 선택지는 `enumValues`(문자열 배열의 원소 선택지는 `itemType = "string"` 과 `itemEnumValues`), 실제 값은 `example`, 시각은 `format = "date-time"`, 정수는 `format = "int32"` 또는 `"int64"`로 기록한다.
- TSID는 `tsidField` 또는 `tsidParameter`를 사용하여 string type, 13자리 길이, Crockford Base32 pattern과 example을 함께 기록한다.
- 길이 제한은 `minLength`/`maxLength`, 숫자 제한은 `minimum`/`maximum`을 실제 validation 및 타입 범위와 일치시킨다.
- path parameter는 항상 required다. query parameter는 실제 생략 가능 여부에 따라 `docsParameter(optional = true)`를 사용한다.
- request/response field description은 API 사용자가 값의 의미를 이해할 수 있게 작성하고 DTO property 이름만 반복하지 않는다.

## 인증과 Header/Cookie

- 일반 보호 API는 `@WithMockMember`로 성공·업무 예외를 실행한다. 최종 operation에는 `accessCookie` security와 공통 401 response가 자동 적용된다.
- refresh/logout은 공개 operation이며 `refresh_token` cookie, `User-Agent`, `X-Forwarded-For`, `Set-Cookie`처럼 실제로 읽거나 쓰는 값만 문서화한다.
- cookie를 header snippet으로 기록해야 하는 테스트에서는 실제 `Cookie`와 `Cookie` header를 함께 설정하여 런타임 처리와 문서 metadata를 모두 만족시킨다.

## 최소 예제

```kotlin
class ExampleControllerDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var getExampleService: GetExampleService

    @Test
    @WithMockMember
    fun `예시를 조회한다`() {
        every {
            getExampleService(DocsFixtures.MEMBER_ID, DocsFixtures.PROJECT_ID)
        } returns exampleResult()

        mockMvc.perform(
            get("/v1/examples/{exampleId}", DocsFixtures.PROJECT_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.exampleId").value(DocsFixtures.PROJECT_ID))
            .andDo(
                document(
                    identifier = "getExample_Success",
                    resourceDetails = resourceDetails()
                        .tag("Example")
                        .summary("예시 조회")
                        .description("현재 사용자가 접근할 수 있는 예시를 조회한다.")
                        .responseSchema(Schema("ExampleResponse")),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter(
                                "exampleId",
                                "조회할 예시 식별자",
                                DocsFixtures.PROJECT_ID,
                            ),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                tsidField(
                                    "data.exampleId",
                                    "예시 식별자",
                                    DocsFixtures.PROJECT_ID,
                                ),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) {
            getExampleService(DocsFixtures.MEMBER_ID, DocsFixtures.PROJECT_ID)
        }
    }
}
```

예제의 가상 타입과 endpoint를 실제 코드에 만들지 않는다. 실제 Controller 계약에 맞춰 request fields, query parameters, headers, response fields와 핵심 오류 테스트를 추가한다.

## 금지 사항

- 검사 클래스에 `@WebMvcTest`·`@MockkBean`·`@Import`를 달지 않는다.
- 발생하지 않는 가상 오류나 일반 500을 문서화하지 않는다.
- application/domain 모델을 외부 schema로 직접 노출하지 않는다.
- 동적 값, 무작위 값 또는 숫자 TSID를 example로 사용하지 않는다.
- 일반 문서화 테스트 작성만을 위해 `OpenApi3Normalizer`를 직접 호출하거나 수정하지 않는다.
- `build/api-spec/openapi3.yml`과 REST Docs build 산출물을 Git에 추가하지 않는다.

## 완료 체크리스트

- [ ] 파일과 클래스 이름이 `XxxControllerDocsTest`인가?
- [ ] 검사 클래스에 `@WebMvcTest`·`@MockkBean`·`@Import`가 없고, 새 의존 목은 `AbstractWebTest`에 더했는가?
- [ ] 성공과 실제 핵심 오류만 포함했는가?
- [ ] identifier와 operationId가 규칙에 맞고 같은 operation에서 일관적인가?
- [ ] status, content type, 핵심 body와 service 호출을 검증하는가?
- [ ] request/response schema 이름이 외부 presentation 계약을 나타내는가?
- [ ] 모든 field와 parameter에 required/optional, nullable, example, enum, format 및 제약을 실제 계약대로 기록했는가?
- [ ] 보호/public operation과 cookie/header 처리가 실제 Security 설정과 일치하는가?
- [ ] `./gradlew clean openapi3`이 통과하는가? (**`clean`을 먼저** 돌린다 — 안 그러면 `build/generated-snippets/`의 옛 스니펫이 섞여 삭제된 경로가 계약에 되살아난다. 이 태스크가 `check`를 통해 `test`·`spotlessCheck`를 이미 끌어오므로 앞에 덧붙이지 않는다 — `clean`이 중간에 들어가면 Gradle이 교착에 빠진다)
- [ ] `build/api-spec/openapi3.yml`에서 대상 operation의 security, status examples와 schema metadata를 직접 확인했는가?
- [ ] build 산출물을 Git에 추가하지 않았는가?
