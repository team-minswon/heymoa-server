# 문서화 테스트 에이전트 가이드 구현 계획

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 에이전트가 REST Docs 지원 코드의 역할과 프로젝트 계약을 빠르게 이해하고 일관된 `XxxControllerDocsTest`를 작성할 수 있는 경로 한정 가이드를 제공한다.

**Architecture:** `src/test/kotlin/com/heymoa/support/docs` 아래에 중첩 `AGENTS.md` 하나를 추가한다. 루트 규칙을 재정의하지 않고 지원 코드 지도, 작업 순서, 계약 표현법, 최소 예제, 금지 사항과 검증 체크리스트를 제공한다.

**Tech Stack:** Markdown, Spring MVC Test, Spring REST Docs, restdocs-api-spec, MockK, Spring Security Test

## Global Constraints

- Controller 문서화 테스트는 `XxxControllerDocsTest`로 명명한다.
- `@WebMvcTest`에는 대상 Controller 하나만 지정한다.
- 성공, 요청 검증 400, 인증 401, 실제 인가 403, 명시적인 핵심 업무 예외만 문서화한다.
- 문서 식별자는 `{operationId}_Success`, `{operationId}_{ExceptionName}`, `{operationId}_Unauthorized`, `{operationId}_Forbidden`, `{operationId}_BadRequest` 형식을 따른다.
- 최종 산출물은 `build/api-spec/openapi3.yml`이며 build 산출물은 커밋하지 않는다.
- 기존 Kotlin 지원 코드의 동작은 변경하지 않는다.

---

### Task 1: 경로 한정 REST Docs 에이전트 가이드 추가

**Files:**
- Create: `src/test/kotlin/com/heymoa/support/docs/AGENTS.md`
- Modify: `AGENTS.md`
- Reference: `src/test/kotlin/com/heymoa/support/docs/*.kt`
- Reference: `src/test/kotlin/com/heymoa/*/presentation/api/*ControllerDocsTest.kt`

**Interfaces:**
- Consumes: 루트 REST Docs 규칙, `AbstractDocsTest`, `AppResponseDocumentation`, descriptor helper, `DocsFixtures`, `WithMockMember`, `OpenApi3Normalizer`
- Produces: 해당 디렉터리에서 작업하는 에이전트가 따라야 할 Markdown 지침

- [ ] **Step 1: 현재 지원 코드와 대표 문서화 테스트의 이름을 확인한다**

Run:

```shell
rg --files src/test/kotlin/com/heymoa/support/docs src/test/kotlin/com/heymoa | rg '(support/docs|ControllerDocsTest\\.kt$)'
```

Expected: 모든 지원 코드와 기존 `*ControllerDocsTest.kt`가 출력된다.

- [ ] **Step 2: 루트 가이드에서 중첩 가이드를 연결하고 목적과 선행 조사 규칙을 작성한다**

루트 `AGENTS.md`의 REST Docs 절에 Controller 문서화 테스트 또는 공통 지원 코드 작업 전에 `src/test/kotlin/com/heymoa/support/docs/AGENTS.md`를 읽으라는 규칙을 추가한다. 중첩 가이드는 다음 문장으로 시작한다.

```markdown
# REST Docs Test Support Guide

이 디렉터리는 Spring REST Docs와 restdocs-api-spec을 이용해 `openapi3.yml`을 생성하는 테스트 지원 코드다. 루트 `AGENTS.md`의 규칙을 우선 적용하고, 아래 지침은 문서화 테스트 및 이 지원 코드를 다룰 때 추가로 적용한다.

문서화 테스트를 작성하기 전에 실제 Controller, presentation 요청·응답 DTO, Controller가 호출하는 application service, `GlobalExceptionHandler`, `SecurityConfig`를 확인한다. 기존 DocsTest만 복사하여 실제 동작과 다른 예외나 계약을 만들지 않는다.
```

- [ ] **Step 3: 지원 코드 지도를 작성한다**

아래 책임을 빠짐없이 명시한다.

```markdown
- `AbstractWebTest`: Security, 전역 예외 처리와 Web MVC 공통 bean 로드
- `AbstractDocsTest`: Spring Security 및 REST Docs가 적용된 MockMvc 구성
- `AppResponseDocumentation`: 공통 AppResponse 성공·오류·validation field 제공
- `DocsDescriptorAttributes`: docsField/docsParameter를 통한 OpenAPI metadata 기록
- `ApiFieldDocumentation`: TSID와 Instant 반복 계약 제공
- `DocsFixtures`: 고정되고 재현 가능한 문서 example 제공
- `WithMockMember`: 보호 API 테스트용 인증 사용자 구성
- `OpenApi3Normalizer`: operationId, response example, security와 schema metadata 정규화
```

일반 DocsTest를 추가할 때 `OpenApi3Normalizer`를 직접 호출하거나 수정하지 않는다는 경계를 함께 기록한다.

- [ ] **Step 4: DocsTest 작성 순서와 문서화 범위를 작성한다**

다음 순서를 명시한다.

```markdown
1. XxxControllerDocsTest가 AbstractDocsTest를 상속하고 @WebMvcTest에 Controller 하나만 지정한다.
2. Controller의 직접 의존 service만 @MockkBean으로 선언한다.
3. 성공, validation 400, 실제 인가 403, 명시적인 핵심 업무 예외만 선정한다.
4. 보호 API 테스트에 @WithMockMember를 사용하며 공통 401을 endpoint마다 반복하지 않는다.
5. status, content type, 핵심 response body를 검증한 뒤 document(...)를 호출한다.
6. service 호출 또는 validation 실패 시 미호출을 verify한다.
7. 테스트와 OpenAPI 생성을 실행하고 최종 YAML을 확인한다.
```

발생하지 않는 가상 예외와 일반 500을 제외한다.

- [ ] **Step 5: operation, 오류, field와 parameter 계약을 작성한다**

다음 규칙을 구체적으로 설명한다.

```markdown
- identifier: {operationId}_Success, {operationId}_{ExceptionName}, {operationId}_Unauthorized, {operationId}_Forbidden, {operationId}_BadRequest
- 같은 status의 업무 예외: 예외별 테스트를 만들고 최종 OpenAPI에서 error.code별 examples로 병합
- optional: 값 자체가 생략 가능
- nullable: 존재하는 값이 null 가능
- contractRequired: snippet에서는 optional이지만 API schema에서는 required인 조건부 field
- enumValues/example/format/pattern/minLength/maxLength/minimum/maximum: 실제 validation과 타입에 맞게 기록
- TSID: tsidField/tsidParameter를 사용해 string, 13자리, pattern과 example 표현
- path parameter: 항상 required; query parameter: 실제 생략 가능 여부 표현
```

- [ ] **Step 6: 인증·cookie/header 규칙과 최소 예제를 작성한다**

일반 보호 API에는 `@WithMockMember`, 최종 `accessCookie` security와 공통 401이 적용됨을 설명한다. refresh/logout에는 실제로 읽고 쓰는 `refresh_token`, `User-Agent`, `X-Forwarded-For`, `Set-Cookie`만 문서화하도록 한다.

예제는 아래 구조를 완전한 Kotlin 코드로 제공한다.

```kotlin
@WebMvcTest(ExampleController::class)
class ExampleControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var getExampleService: GetExampleService

    @Test
    @WithMockMember
    fun `예시를 조회한다`() {
        every { getExampleService(DocsFixtures.MEMBER_ID, DocsFixtures.PROJECT_ID) } returns exampleResult()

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
                            tsidParameter("exampleId", "조회할 예시 식별자", DocsFixtures.PROJECT_ID),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                tsidField("data.exampleId", "예시 식별자", DocsFixtures.PROJECT_ID),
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

예제의 가상 타입을 실제 코드에 만들지 말고 endpoint 계약에 맞게 치환하도록 경고한다.

- [ ] **Step 7: 완료 체크리스트와 금지 사항을 작성한다**

체크리스트에 이름, 단일 Controller slice, 예외 범위, identifier, HTTP assertion, schema, field metadata, 인증/public 구분, 검증 명령, 최종 YAML 수동 확인과 build 산출물 미커밋을 포함한다.

금지 사항에 다중 Controller `@WebMvcTest`, 가상 오류와 일반 500, application/domain 모델 직접 노출, 동적 example, 숫자 TSID, normalizer 임의 수정, build 산출물 커밋을 포함한다.

- [ ] **Step 8: 문서를 정적으로 검증한다**

Run:

```shell
rg -n 'AbstractDocsTest|AppResponseDocumentation|OpenApi3Normalizer|XxxControllerDocsTest|openapi3.yml' src/test/kotlin/com/heymoa/support/docs/AGENTS.md
rg -n 'TBD|TODO|springdoc|Swagger' src/test/kotlin/com/heymoa/support/docs/AGENTS.md
```

Expected: 첫 명령은 각 필수 개념을 출력한다. 두 번째 명령은 결과가 없으며 exit code 1이다.

- [ ] **Step 9: 프로젝트 검증을 실행한다**

Run:

```shell
./gradlew test spotlessCheck openapi3
```

Expected: `BUILD SUCCESSFUL`; `build/api-spec/openapi3.yml`이 생성된다.

- [ ] **Step 10: 변경 범위와 생성 산출물을 확인한다**

Run:

```shell
git diff --check
git status --short
```

Expected: whitespace 오류가 없고, 추적 대상 변경은 `AGENTS.md`, 계획 보정 파일과 `src/test/kotlin/com/heymoa/support/docs/AGENTS.md`뿐이다. `build/api-spec/openapi3.yml`은 출력되지 않는다.

- [ ] **Step 11: 가이드를 커밋한다**

```shell
git add AGENTS.md docs/superpowers/plans/2026-07-14-docs-test-agent-guide-implementation.md src/test/kotlin/com/heymoa/support/docs/AGENTS.md
git commit -m "docs: REST Docs 테스트 지원 가이드 추가"
```
