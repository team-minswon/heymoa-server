# REST Docs OpenAPI Specification Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Spring REST Docs 테스트로 검증한 `UserController` 계약을 `restdocs-api-spec`으로 수집하고, 성공·401·404 예시와 쿠키 인증 및 정확한 nullable/optional 정보를 포함한 `build/api-spec/openapi3.yml`을 생성한다.

**Architecture:** 운영 Controller와 실제 `SecurityConfig`를 사용하는 `@WebMvcTest` 슬라이스 위에 문서화 전용 공통 지원 계층을 둔다. `restdocs-api-spec`이 만든 resource snippet과 원본 YAML을 테스트 소스의 `OpenApi3Normalizer`가 함께 읽어 생성기의 표현 한계를 보정하며, Gradle `openapi3` 태스크의 finalizer로 최종 `.yml`을 만든다.

**Tech Stack:** Kotlin 2.3.21, Spring Boot 3.5.16, Spring MVC Test, Spring Security Test, Spring REST Docs, `restdocs-api-spec` 0.19.4, MockK/SpringMockK, Jackson YAML, JUnit 5, AssertJ, Gradle Kotlin DSL

## Global Constraints

- `com.epages.restdocs-api-spec` Gradle plugin과 `com.epages:restdocs-api-spec-mockmvc`는 정확히 `0.19.4`를 사용한다.
- Swagger UI, springdoc, `io.swagger.v3.oas.annotations.*`, Asciidoctor HTML을 다시 도입하지 않는다.
- 공통 문서 지원 코드는 `src/test/kotlin/com/heymoa/support/docs`에만 둔다.
- 문서 테스트는 대상 Controller 하나만 로드하는 `@WebMvcTest(XxxController::class)`와 `XxxControllerDocsTest` 이름을 사용한다.
- 운영 `SecurityConfig`, `GlobalExceptionHandler`, `RestAuthenticationEntryPoint`, `RestAccessDeniedHandler`, `AppResponseWriter`를 실제로 사용한다.
- 성공, 명시적 업무 예외, 실제 요청 검증 400, 보호 API 401, 실제 권한 분기 403만 문서화하며 일반 500은 제외한다.
- 문서 식별자는 `{operationId}_Success`, `{operationId}_{ExceptionName}`, `{operationId}_Unauthorized`, `{operationId}_Forbidden`, `{operationId}_BadRequest` 형식을 사용한다.
- 외부 식별자는 13자리 TSID 문자열이고 pattern은 `^[0-9A-HJKMNP-TV-Z]{13}$`이다.
- 최종 산출물은 `build/api-spec/openapi3.yml`이며 Git에 커밋하지 않는다. 중간 `openapi3.yaml`은 정규화 후 삭제한다.
- OpenAPI 정보는 title `Heymoa API`, description `Heymoa 서버 REST API`, version `1.0.0`, server URL `/`로 고정한다.
- 모든 테스트 메서드는 `@DisplayName` 없이 Kotlin backtick 한글 이름을 사용한다.

---

## File Map

- `build.gradle.kts`: REST Docs/API spec 의존성, OpenAPI 원본 생성 설정, 정규화 JavaExec 연결을 담당한다.
- `AGENTS.md`: 이후 Controller 문서 테스트가 따라야 할 이름·위치·범위·산출물 규칙을 기록한다.
- `src/test/kotlin/com/heymoa/support/docs/DocsFixtures.kt`: 모든 Docs 테스트가 공유하는 안정적인 TSID와 사용자 응답 예시를 제공한다.
- `src/test/kotlin/com/heymoa/support/docs/DocsDescriptorAttributes.kt`: nullable, example, enum, format, pattern, 길이·범위를 resource snippet에 보존하는 descriptor 확장을 제공한다.
- `src/test/kotlin/com/heymoa/support/docs/AppResponseDocumentation.kt`: 운영 `AppResponse`의 성공·오류·검증 오류 외피 descriptor를 한 곳에서 정의한다.
- `src/test/kotlin/com/heymoa/support/docs/WithMockMember.kt`: 문서 테스트용 인증 사용자 어노테이션을 정의한다.
- `src/test/kotlin/com/heymoa/support/docs/WithMockMemberSecurityContextFactory.kt`: 실제 `UserAuthenticationToken`을 SecurityContext에 넣는다.
- `src/test/kotlin/com/heymoa/support/docs/AbstractWebTest.kt`: 웹 슬라이스에서 운영 Security/예외 응답 구성과 필요한 테스트 대역을 공통 제공한다.
- `src/test/kotlin/com/heymoa/support/docs/AbstractDocsTest.kt`: REST Docs용 MockMvc와 pretty-print 전처리기를 구성한다.
- `src/test/kotlin/com/heymoa/support/docs/OpenApi3Normalizer.kt`: 원본 YAML과 resource snippet 메타데이터를 결합해 최종 명세를 만든다.
- `src/test/kotlin/com/heymoa/support/docs/DocsDescriptorAttributesTest.kt`: descriptor 속성 계약을 고정한다.
- `src/test/kotlin/com/heymoa/support/docs/AppResponseDocumentationTest.kt`: 공통 응답 필드의 required/nullable 계약을 고정한다.
- `src/test/kotlin/com/heymoa/support/docs/WithMockMemberSecurityContextFactoryTest.kt`: mock member가 운영 principal을 만드는지 검증한다.
- `src/test/kotlin/com/heymoa/support/docs/OpenApi3NormalizerTest.kt`: operation 병합 보정, 보안, 예시 이름, nullable/constraint 보정을 검증한다.
- `src/test/kotlin/com/heymoa/user/presentation/api/UserControllerDocsTest.kt`: `/v1/users/me`의 200, 401, 404 실제 계약과 resource snippet을 생성한다.

---

### Task 1: REST Docs 및 API spec 빌드 기반 추가

**Files:**
- Modify: `build.gradle.kts`

**Interfaces:**
- Consumes: 기존 Gradle `test` 및 `check` 생명주기
- Produces: `restdocsApiSpecVersion`, REST Docs/MockMvc/YAML 테스트 classpath, `openapi3` extension의 원본 `build/api-spec/openapi3.yaml`

- [ ] **Step 1: 현재 빌드가 문서화 라이브러리를 제공하지 않음을 확인한다**

Run:

```bash
rtk ./gradlew dependencyInsight --dependency restdocs-api-spec-mockmvc --configuration testRuntimeClasspath
```

Expected: `No dependencies matching given input were found`가 출력된다.

- [ ] **Step 2: plugin과 테스트 의존성을 추가한다**

`build.gradle.kts`의 plugin, version, dependencies 영역을 다음처럼 확장한다.

```kotlin
plugins {
    kotlin("jvm") version "2.3.21"
    kotlin("plugin.spring") version "2.3.21"
    kotlin("plugin.jpa") version "2.3.21"

    id("org.springframework.boot") version "3.5.16"
    id("io.spring.dependency-management") version "1.1.7"

    id("com.google.devtools.ksp") version "2.3.9"
    id("com.diffplug.spotless") version "8.7.0"
    id("com.epages.restdocs-api-spec") version "0.19.4"
}

val restdocsApiSpecVersion = "0.19.4"
```

기존 test dependencies 옆에 다음 세 줄을 추가한다.

```kotlin
testImplementation("org.springframework.restdocs:spring-restdocs-mockmvc")
testImplementation("com.epages:restdocs-api-spec-mockmvc:$restdocsApiSpecVersion")
testImplementation("com.fasterxml.jackson.dataformat:jackson-dataformat-yaml")
```

파일 마지막에 원본 명세 설정을 추가한다.

```kotlin
openapi3 {
    setServer("/")
    title = "Heymoa API"
    description = "Heymoa 서버 REST API"
    version = "1.0.0"
    format = "yaml"
    outputDirectory = "build/api-spec"
    outputFileNamePrefix = "openapi3"
    snippetsDirectory = "build/generated-snippets"
}
```

- [ ] **Step 3: 의존성과 plugin DSL이 해석되는지 확인한다**

Run:

```bash
rtk ./gradlew dependencyInsight --dependency restdocs-api-spec-mockmvc --configuration testRuntimeClasspath
rtk ./gradlew tasks --group documentation
```

Expected: 첫 명령에 `com.epages:restdocs-api-spec-mockmvc:0.19.4`, 두 번째 명령에 `openapi3`가 표시된다.

- [ ] **Step 4: 빌드 기반을 커밋한다**

```bash
rtk git add build.gradle.kts
rtk git commit -m "build: REST Docs OpenAPI 생성 기반 추가"
```

---

### Task 2: 문서 descriptor와 공통 AppResponse 계약 구현

**Files:**
- Create: `src/test/kotlin/com/heymoa/support/docs/DocsFixtures.kt`
- Create: `src/test/kotlin/com/heymoa/support/docs/DocsDescriptorAttributes.kt`
- Create: `src/test/kotlin/com/heymoa/support/docs/AppResponseDocumentation.kt`
- Create: `src/test/kotlin/com/heymoa/support/docs/DocsDescriptorAttributesTest.kt`
- Create: `src/test/kotlin/com/heymoa/support/docs/AppResponseDocumentationTest.kt`

**Interfaces:**
- Consumes: Spring REST Docs `FieldDescriptor`, `ParameterDescriptorWithType`, 운영 `AppResponse` JSON 구조
- Produces: `docsField(...)`, `docsParameter(...)`, `DocsFixtures.MEMBER_ID`, `AppResponseDocumentation.successResponseFields(...)`, `errorResponseFields()`, `validationErrorResponseFields()`

- [ ] **Step 1: descriptor 메타데이터의 실패 테스트를 작성한다**

`DocsDescriptorAttributesTest.kt`를 다음 내용으로 만든다.

```kotlin
package com.heymoa.support.docs

import com.epages.restdocs.apispec.ResourceDocumentation.parameterWithName
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath

class DocsDescriptorAttributesTest {
    @Test
    fun `필드 문서 속성은 nullable 예시 enum과 제약 조건을 보존한다`() {
        val descriptor = fieldWithPath("data.status").docsField(
            type = JsonFieldType.STRING,
            nullable = true,
            example = "ACTIVE",
            enumValues = listOf("READY", "ACTIVE", "COMPLETED", "INTERRUPTED"),
            format = "transcription-status",
            pattern = "^[A-Z]+$",
            minLength = 5,
            maxLength = 11,
        )

        assertThat(descriptor.type).isEqualTo(JsonFieldType.STRING)
        assertThat(descriptor.attributes).containsEntry(DocsAttribute.NULLABLE, true)
        assertThat(descriptor.attributes).containsEntry(DocsAttribute.EXAMPLE, "ACTIVE")
        assertThat(descriptor.attributes).containsEntry(
            DocsAttribute.ENUM,
            listOf("READY", "ACTIVE", "COMPLETED", "INTERRUPTED"),
        )
        assertThat(descriptor.attributes).containsEntry(DocsAttribute.FORMAT, "transcription-status")
        assertThat(descriptor.attributes).containsEntry(DocsAttribute.PATTERN, "^[A-Z]+$")
        assertThat(descriptor.attributes).containsEntry(DocsAttribute.MIN_LENGTH, 5)
        assertThat(descriptor.attributes).containsEntry(DocsAttribute.MAX_LENGTH, 11)
    }

    @Test
    fun `파라미터 문서 속성은 optional과 숫자 범위를 구분한다`() {
        val descriptor = parameterWithName("page").docsParameter(
            optional = true,
            example = 1,
            minimum = 1,
            maximum = 100,
        )

        assertThat(descriptor.optional).isTrue()
        assertThat(descriptor.attributes).containsEntry(DocsAttribute.NULLABLE, false)
        assertThat(descriptor.attributes).containsEntry(DocsAttribute.EXAMPLE, 1)
        assertThat(descriptor.attributes).containsEntry(DocsAttribute.MINIMUM, 1)
        assertThat(descriptor.attributes).containsEntry(DocsAttribute.MAXIMUM, 100)
    }
}
```

- [ ] **Step 2: descriptor 테스트가 컴파일 실패하는지 확인한다**

Run:

```bash
rtk ./gradlew test --tests com.heymoa.support.docs.DocsDescriptorAttributesTest
```

Expected: `DocsAttribute`, `docsField`, `docsParameter`를 찾지 못해 Kotlin compilation이 실패한다.

- [ ] **Step 3: fixture와 descriptor 확장을 구현한다**

`DocsFixtures.kt`:

```kotlin
package com.heymoa.support.docs

object DocsFixtures {
    const val MEMBER_ID = "0HZX2K7M9Q4AC"
    const val MEMBER_NAME = "홍길동"
    const val MEMBER_EMAIL = "hong@example.com"
    const val TSID_PATTERN = "^[0-9A-HJKMNP-TV-Z]{13}$"
}
```

`DocsDescriptorAttributes.kt`:

```kotlin
package com.heymoa.support.docs

import com.epages.restdocs.apispec.ParameterDescriptorWithType
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.snippet.Attributes

object DocsAttribute {
    const val NULLABLE = "docsNullable"
    const val EXAMPLE = "docsExample"
    const val ENUM = "docsEnum"
    const val FORMAT = "docsFormat"
    const val PATTERN = "docsPattern"
    const val MIN_LENGTH = "docsMinLength"
    const val MAX_LENGTH = "docsMaxLength"
    const val MINIMUM = "docsMinimum"
    const val MAXIMUM = "docsMaximum"
}

fun FieldDescriptor.docsField(
    type: JsonFieldType,
    optional: Boolean = false,
    nullable: Boolean = false,
    example: Any? = null,
    enumValues: List<String> = emptyList(),
    format: String? = null,
    pattern: String? = null,
    minLength: Int? = null,
    maxLength: Int? = null,
    minimum: Number? = null,
    maximum: Number? = null,
): FieldDescriptor {
    this.type(type)
    if (optional) optional()
    attributes(
        *docsAttributes(nullable, example, enumValues, format, pattern, minLength, maxLength, minimum, maximum),
    )
    return this
}

fun ParameterDescriptorWithType.docsParameter(
    optional: Boolean = false,
    nullable: Boolean = false,
    example: Any? = null,
    enumValues: List<String> = emptyList(),
    format: String? = null,
    pattern: String? = null,
    minLength: Int? = null,
    maxLength: Int? = null,
    minimum: Number? = null,
    maximum: Number? = null,
): ParameterDescriptorWithType {
    if (optional) optional()
    attributes(
        *docsAttributes(nullable, example, enumValues, format, pattern, minLength, maxLength, minimum, maximum),
    )
    return this
}

private fun docsAttributes(
    nullable: Boolean,
    example: Any?,
    enumValues: List<String>,
    format: String?,
    pattern: String?,
    minLength: Int?,
    maxLength: Int?,
    minimum: Number?,
    maximum: Number?,
): Array<Attributes.Attribute> = buildList {
    add(Attributes.key(DocsAttribute.NULLABLE).value(nullable))
    example?.let { add(Attributes.key(DocsAttribute.EXAMPLE).value(it)) }
    if (enumValues.isNotEmpty()) add(Attributes.key(DocsAttribute.ENUM).value(enumValues))
    format?.let { add(Attributes.key(DocsAttribute.FORMAT).value(it)) }
    pattern?.let { add(Attributes.key(DocsAttribute.PATTERN).value(it)) }
    minLength?.let { add(Attributes.key(DocsAttribute.MIN_LENGTH).value(it)) }
    maxLength?.let { add(Attributes.key(DocsAttribute.MAX_LENGTH).value(it)) }
    minimum?.let { add(Attributes.key(DocsAttribute.MINIMUM).value(it)) }
    maximum?.let { add(Attributes.key(DocsAttribute.MAXIMUM).value(it)) }
}.toTypedArray()
```

- [ ] **Step 4: descriptor 테스트를 통과시킨다**

Run:

```bash
rtk ./gradlew test --tests com.heymoa.support.docs.DocsDescriptorAttributesTest
```

Expected: 2 tests PASS.

- [ ] **Step 5: 공통 응답 descriptor 실패 테스트를 작성한다**

`AppResponseDocumentationTest.kt`:

```kotlin
package com.heymoa.support.docs

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath

class AppResponseDocumentationTest {
    @Test
    fun `성공 응답은 data 필드를 포함하고 error만 nullable이다`() {
        val fields = AppResponseDocumentation.successResponseFields(
            fieldWithPath("data.userId").description("사용자 ID").docsField(JsonFieldType.STRING),
        )

        assertThat(fields.map { it.path }).containsExactly("success", "data", "error", "data.userId")
        assertThat(fields.single { it.path == "data" }.attributes[DocsAttribute.NULLABLE]).isEqualTo(false)
        assertThat(fields.single { it.path == "error" }.attributes[DocsAttribute.NULLABLE]).isEqualTo(true)
    }

    @Test
    fun `오류 응답은 nullable data와 선택적인 details 항목 계약을 표현한다`() {
        val fields = AppResponseDocumentation.errorResponseFields()

        assertThat(fields.map { it.path }).containsExactly(
            "success",
            "data",
            "error",
            "error.code",
            "error.message",
            "error.details",
            "error.details[].field",
            "error.details[].message",
        )
        assertThat(fields.single { it.path == "data" }.attributes[DocsAttribute.NULLABLE]).isEqualTo(true)
        assertThat(fields.single { it.path == "error" }.attributes[DocsAttribute.NULLABLE]).isEqualTo(false)
        assertThat(fields.single { it.path == "error.details" }.isOptional).isTrue()
    }

    @Test
    fun `검증 오류 응답은 details 배열 예시를 제공한다`() {
        val details = AppResponseDocumentation.validationErrorResponseFields()
            .single { it.path == "error.details" }

        assertThat(details.attributes[DocsAttribute.EXAMPLE]).isEqualTo(
            listOf(mapOf("field" to "name", "message" to "이름은 필수입니다.")),
        )
    }
}
```

- [ ] **Step 6: 공통 응답 테스트가 실패하는지 확인한다**

Run:

```bash
rtk ./gradlew test --tests com.heymoa.support.docs.AppResponseDocumentationTest
```

Expected: `AppResponseDocumentation`을 찾지 못해 compilation FAIL.

- [ ] **Step 7: 공통 응답 descriptor를 구현한다**

`AppResponseDocumentation.kt`:

```kotlin
package com.heymoa.support.docs

import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath

object AppResponseDocumentation {
    fun successResponseFields(vararg dataFields: FieldDescriptor): List<FieldDescriptor> = listOf(
        fieldWithPath("success").description("요청 성공 여부").docsField(
            type = JsonFieldType.BOOLEAN,
            example = true,
        ),
        fieldWithPath("data").description("성공 응답 데이터").docsField(
            type = JsonFieldType.OBJECT,
        ),
        fieldWithPath("error").description("성공 시 null인 오류 정보").docsField(
            type = JsonFieldType.NULL,
            nullable = true,
            example = null,
        ),
    ) + dataFields

    fun errorResponseFields(): List<FieldDescriptor> = listOf(
        fieldWithPath("success").description("요청 성공 여부").docsField(
            type = JsonFieldType.BOOLEAN,
            example = false,
        ),
        fieldWithPath("data").description("실패 시 null인 응답 데이터").docsField(
            type = JsonFieldType.NULL,
            nullable = true,
            example = null,
        ),
        fieldWithPath("error").description("오류 정보").docsField(JsonFieldType.OBJECT),
        fieldWithPath("error.code").description("애플리케이션 오류 코드").docsField(JsonFieldType.STRING),
        fieldWithPath("error.message").description("사용자에게 표시할 오류 메시지").docsField(JsonFieldType.STRING),
        fieldWithPath("error.details").description("필드별 오류 상세").docsField(
            type = JsonFieldType.ARRAY,
            optional = true,
            nullable = true,
        ),
        fieldWithPath("error.details[].field").description("오류가 발생한 필드").docsField(
            type = JsonFieldType.STRING,
            optional = true,
        ),
        fieldWithPath("error.details[].message").description("필드 오류 메시지").docsField(
            type = JsonFieldType.STRING,
            optional = true,
        ),
    )

    fun validationErrorResponseFields(): List<FieldDescriptor> = errorResponseFields().map { descriptor ->
        if (descriptor.path == "error.details") {
            descriptor.attributes(
                org.springframework.restdocs.snippet.Attributes.key(DocsAttribute.EXAMPLE).value(
                    listOf(mapOf("field" to "name", "message" to "이름은 필수입니다.")),
                ),
            )
        } else {
            descriptor
        }
    }
}
```

- [ ] **Step 8: 공통 문서 계약 테스트와 포맷을 검증한다**

Run:

```bash
rtk ./gradlew test --tests 'com.heymoa.support.docs.*DocumentationTest'
rtk ./gradlew spotlessCheck
```

Expected: 5 tests PASS, Spotless PASS.

- [ ] **Step 9: descriptor 지원을 커밋한다**

```bash
rtk git add src/test/kotlin/com/heymoa/support/docs
rtk git commit -m "test: REST Docs 공통 응답 계약 추가"
```

---

### Task 3: 실제 Security 구성을 사용하는 문서 Web MVC 기반 구현

**Files:**
- Create: `src/test/kotlin/com/heymoa/support/docs/WithMockMember.kt`
- Create: `src/test/kotlin/com/heymoa/support/docs/WithMockMemberSecurityContextFactory.kt`
- Create: `src/test/kotlin/com/heymoa/support/docs/WithMockMemberSecurityContextFactoryTest.kt`
- Create: `src/test/kotlin/com/heymoa/support/docs/AbstractWebTest.kt`
- Create: `src/test/kotlin/com/heymoa/support/docs/AbstractDocsTest.kt`

**Interfaces:**
- Consumes: `DocsFixtures.MEMBER_ID`, `UserAuthenticationToken.authenticated(String)`, 운영 security/exception beans
- Produces: `@WithMockMember(userId: String)`, 문서 테스트가 상속할 `AbstractDocsTest`, protected `mockMvc`, protected `objectMapper`

- [ ] **Step 1: mock member factory 실패 테스트를 작성한다**

`WithMockMemberSecurityContextFactoryTest.kt`:

```kotlin
package com.heymoa.support.docs

import com.heymoa.common.presentation.api.security.UserAuthenticationToken
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class WithMockMemberSecurityContextFactoryTest {
    private class SecuredFixture {
        @WithMockMember
        fun secured() = Unit
    }

    @Test
    fun `mock member는 운영 인증 토큰과 principal을 만든다`() {
        val annotation = SecuredFixture::class.java
            .getDeclaredMethod("secured")
            .getAnnotation(WithMockMember::class.java)
        val context = WithMockMemberSecurityContextFactory().createSecurityContext(
            annotation = annotation,
        )

        assertThat(context.authentication).isInstanceOf(UserAuthenticationToken::class.java)
        assertThat(context.authentication.name).isEqualTo(DocsFixtures.MEMBER_ID)
        assertThat(context.authentication.isAuthenticated).isTrue()
    }
}
```

- [ ] **Step 2: factory 테스트가 컴파일 실패하는지 확인한다**

Run:

```bash
rtk ./gradlew test --tests com.heymoa.support.docs.WithMockMemberSecurityContextFactoryTest
```

Expected: `WithMockMember`와 factory를 찾지 못해 compilation FAIL.

- [ ] **Step 3: 인증 어노테이션과 factory를 구현한다**

`WithMockMember.kt`:

```kotlin
package com.heymoa.support.docs

import org.springframework.security.test.context.support.WithSecurityContext

@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
@WithSecurityContext(factory = WithMockMemberSecurityContextFactory::class)
annotation class WithMockMember(
    val userId: String = DocsFixtures.MEMBER_ID,
)
```

`WithMockMemberSecurityContextFactory.kt`:

```kotlin
package com.heymoa.support.docs

import com.heymoa.common.presentation.api.security.UserAuthenticationToken
import org.springframework.security.core.context.SecurityContext
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.test.context.support.WithSecurityContextFactory

class WithMockMemberSecurityContextFactory : WithSecurityContextFactory<WithMockMember> {
    override fun createSecurityContext(annotation: WithMockMember): SecurityContext =
        SecurityContextHolder.createEmptyContext().apply {
            authentication = UserAuthenticationToken.authenticated(annotation.userId)
        }
}
```

- [ ] **Step 4: 인증 factory 테스트를 통과시킨다**

Run:

```bash
rtk ./gradlew test --tests com.heymoa.support.docs.WithMockMemberSecurityContextFactoryTest
```

Expected: 1 test PASS.

- [ ] **Step 5: 실제 웹 보안 구성을 공통 지원에 연결한다**

`AbstractWebTest.kt`:

```kotlin
package com.heymoa.support.docs

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.common.presentation.api.GlobalExceptionHandler
import com.heymoa.common.presentation.api.security.AppResponseWriter
import com.heymoa.common.presentation.api.security.AuthProperties
import com.heymoa.common.presentation.api.security.CookieBearerTokenResolver
import com.heymoa.common.presentation.api.security.RestAccessDeniedHandler
import com.heymoa.common.presentation.api.security.RestAuthenticationEntryPoint
import com.heymoa.common.presentation.api.security.SecurityConfig
import com.heymoa.common.presentation.api.security.oauth2.HttpCookieOAuth2AuthorizationRequestRepository
import com.heymoa.common.presentation.api.security.oauth2.OAuth2AuthenticationFailureHandler
import com.heymoa.common.presentation.api.security.oauth2.OAuth2AuthenticationSuccessHandler
import com.ninjasquad.springmockk.MockkBean
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Import
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.web.context.WebApplicationContext

@ActiveProfiles("test")
@EnableConfigurationProperties(AuthProperties::class)
@Import(
    SecurityConfig::class,
    GlobalExceptionHandler::class,
    AppResponseWriter::class,
    RestAuthenticationEntryPoint::class,
    RestAccessDeniedHandler::class,
    CookieBearerTokenResolver::class,
)
abstract class AbstractWebTest {
    @Autowired
    protected lateinit var context: WebApplicationContext

    @Autowired
    protected lateinit var objectMapper: ObjectMapper

    protected lateinit var mockMvc: MockMvc

    @MockkBean
    private lateinit var oauth2AuthenticationSuccessHandler: OAuth2AuthenticationSuccessHandler

    @MockkBean
    private lateinit var oauth2AuthenticationFailureHandler: OAuth2AuthenticationFailureHandler

    @MockkBean
    private lateinit var cookieAuthorizationRequestRepository: HttpCookieOAuth2AuthorizationRequestRepository

    @MockkBean
    private lateinit var clientRegistrationRepository: ClientRegistrationRepository

    @MockkBean
    private lateinit var jwtDecoder: JwtDecoder
}
```

`@MockkBean ClientRegistrationRepository`는 OAuth2 client auto-configuration의 실제 bean이 있으면 이를 교체하고, 없으면 새 mock bean을 등록한다. OAuth2 성공/실패 handler와 authorization request repository도 Controller 문서 범위 밖이므로 mock으로 격리한다.

`AbstractDocsTest.kt`:

```kotlin
package com.heymoa.support.docs

import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.restdocs.RestDocumentationContextProvider
import org.springframework.restdocs.RestDocumentationExtension
import org.springframework.restdocs.mockmvc.MockMvcRestDocumentation.documentationConfiguration
import org.springframework.restdocs.operation.preprocess.Preprocessors.prettyPrint
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders

@ExtendWith(RestDocumentationExtension::class)
abstract class AbstractDocsTest : AbstractWebTest() {
    @BeforeEach
    fun configureMockMvc(restDocumentation: RestDocumentationContextProvider) {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
            .apply<DefaultMockMvcBuilder>(springSecurity())
            .apply<DefaultMockMvcBuilder>(
                documentationConfiguration(restDocumentation)
                    .operationPreprocessors()
                    .withRequestDefaults(prettyPrint())
                    .withResponseDefaults(prettyPrint()),
            )
            .build()
    }
}
```

- [ ] **Step 6: 공통 지원 코드의 compilation과 포맷을 확인한다**

Run:

```bash
rtk ./gradlew testClasses spotlessCheck
```

Expected: BUILD SUCCESSFUL. `AbstractWebTest`에는 OAuth2/JWT infrastructure mock 다섯 개와 운영 응답 handler 실제 bean 여섯 개가 선언되어 있어야 한다.

- [ ] **Step 7: 웹 문서 지원을 커밋한다**

```bash
rtk git add src/test/kotlin/com/heymoa/support/docs
rtk git commit -m "test: REST Docs 웹 보안 지원 추가"
```

---

### Task 4: UserController 성공·404·401 문서 테스트 구현

**Files:**
- Create: `src/test/kotlin/com/heymoa/user/presentation/api/UserControllerDocsTest.kt`

**Interfaces:**
- Consumes: `AbstractDocsTest`, `@WithMockMember`, `AppResponseDocumentation`, `DocsFixtures`, mocked `GetCurrentUserInfoService`
- Produces: `build/generated-snippets/getCurrentUser_Success/resource.json`, `getCurrentUser_UserNotFoundException/resource.json`, `getCurrentUser_Unauthorized/resource.json`

- [ ] **Step 1: 성공 문서 테스트를 작성한다**

`UserControllerDocsTest.kt`의 클래스와 첫 테스트를 다음처럼 만든다.

```kotlin
package com.heymoa.user.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema.schema
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.user.application.GetCurrentUserInfoService
import com.heymoa.user.application.dto.CurrentUserInfoProjection
import com.heymoa.user.application.exception.UserNotFoundException
import com.ninjasquad.springmockk.MockkBean
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(UserController::class)
class UserControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var getCurrentUserInfoService: GetCurrentUserInfoService

    @Test
    @WithMockMember
    fun `현재 인증된 사용자 정보를 조회한다`() {
        every { getCurrentUserInfoService(DocsFixtures.MEMBER_ID) } returns CurrentUserInfoProjection(
            userId = DocsFixtures.MEMBER_ID,
            name = DocsFixtures.MEMBER_NAME,
            email = DocsFixtures.MEMBER_EMAIL,
        )

        mockMvc.perform(get("/v1/users/me").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.userId").value(DocsFixtures.MEMBER_ID))
            .andExpect(jsonPath("$.data.name").value(DocsFixtures.MEMBER_NAME))
            .andExpect(jsonPath("$.data.email").value(DocsFixtures.MEMBER_EMAIL))
            .andExpect(jsonPath("$.error").isEmpty)
            .andDo(
                document(
                    "getCurrentUser_Success",
                    resourceDetails()
                        .tag("Users")
                        .summary("현재 사용자 조회")
                        .description("현재 인증된 사용자의 기본 정보를 조회한다.")
                        .responseSchema(schema("CurrentUserResponse")),
                    responseFields(
                        *AppResponseDocumentation.successResponseFields(
                            org.springframework.restdocs.payload.PayloadDocumentation
                                .fieldWithPath("data.userId")
                                .description("사용자의 13자리 TSID")
                                .docsField(
                                    type = JsonFieldType.STRING,
                                    example = DocsFixtures.MEMBER_ID,
                                    pattern = DocsFixtures.TSID_PATTERN,
                                    minLength = 13,
                                    maxLength = 13,
                                ),
                            org.springframework.restdocs.payload.PayloadDocumentation
                                .fieldWithPath("data.name")
                                .description("사용자 이름")
                                .docsField(JsonFieldType.STRING, example = DocsFixtures.MEMBER_NAME),
                            org.springframework.restdocs.payload.PayloadDocumentation
                                .fieldWithPath("data.email")
                                .description("사용자 이메일")
                                .docsField(JsonFieldType.STRING, example = DocsFixtures.MEMBER_EMAIL, format = "email"),
                        ).toTypedArray(),
                    ),
                ),
            )

        verify(exactly = 1) { getCurrentUserInfoService(DocsFixtures.MEMBER_ID) }
    }
}
```

- [ ] **Step 2: 성공 테스트가 웹 slice 구성 오류 또는 단일 테스트 실패로 RED인지 확인한다**

Run:

```bash
rtk ./gradlew test --tests 'com.heymoa.user.presentation.api.UserControllerDocsTest.현재 인증된 사용자 정보를 조회한다'
```

Expected: 테스트 PASS. 이 테스트의 RED 단계는 Task 3 이전에는 `AbstractDocsTest`와 descriptor 지원을 찾을 수 없었던 compilation failure이며, Task 3 완료 후에는 기존 Controller 계약을 그대로 문서화해 GREEN이 된다.

- [ ] **Step 3: 성공 테스트와 resource snippet을 통과시킨다**

Run:

```bash
rtk ./gradlew test --tests 'com.heymoa.user.presentation.api.UserControllerDocsTest.현재 인증된 사용자 정보를 조회한다'
rtk test -f build/generated-snippets/getCurrentUser_Success/resource.json
```

Expected: 테스트 PASS, resource snippet 파일 존재.

- [ ] **Step 4: 404 업무 예외 문서 테스트를 추가한다**

같은 클래스에 다음 테스트를 추가한다.

```kotlin
@Test
@WithMockMember
fun `인증 사용자를 찾을 수 없으면 핵심 예외를 응답한다`() {
    every { getCurrentUserInfoService(DocsFixtures.MEMBER_ID) } throws UserNotFoundException()

    mockMvc.perform(get("/v1/users/me").accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isNotFound)
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.success").value(false))
        .andExpect(jsonPath("$.data").isEmpty)
        .andExpect(jsonPath("$.error.code").value("USER_NOT_FOUND"))
        .andExpect(jsonPath("$.error.message").value("사용자를 찾을 수 없습니다."))
        .andDo(
            document(
                "getCurrentUser_UserNotFoundException",
                resourceDetails()
                    .tag("Users")
                    .summary("현재 사용자 조회")
                    .description("현재 인증된 사용자의 기본 정보를 조회한다.")
                    .responseSchema(schema("AppErrorResponse")),
                responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
            ),
        )

    verify(exactly = 1) { getCurrentUserInfoService(DocsFixtures.MEMBER_ID) }
}
```

- [ ] **Step 5: 404 테스트와 실제 GlobalExceptionHandler 응답을 검증한다**

Run:

```bash
rtk ./gradlew test --tests 'com.heymoa.user.presentation.api.UserControllerDocsTest.인증 사용자를 찾을 수 없으면 핵심 예외를 응답한다'
rtk test -f build/generated-snippets/getCurrentUser_UserNotFoundException/resource.json
```

Expected: PASS, `USER_NOT_FOUND`가 들어 있는 resource snippet 존재.

- [ ] **Step 6: 인증 없음 401 문서 테스트를 추가한다**

같은 클래스에 `@WithMockMember` 없이 다음 테스트를 추가한다.

```kotlin
@Test
fun `인증 정보가 없으면 보안 필터가 요청을 거부한다`() {
    mockMvc.perform(get("/v1/users/me").accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isUnauthorized)
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.success").value(false))
        .andExpect(jsonPath("$.data").isEmpty)
        .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"))
        .andExpect(jsonPath("$.error.message").value("인증이 필요합니다."))
        .andDo(
            document(
                "getCurrentUser_Unauthorized",
                resourceDetails()
                    .tag("Users")
                    .summary("현재 사용자 조회")
                    .description("현재 인증된 사용자의 기본 정보를 조회한다.")
                    .responseSchema(schema("AppErrorResponse")),
                responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
            ),
        )

    verify(exactly = 0) { getCurrentUserInfoService(any()) }
}
```

- [ ] **Step 7: 세 계약과 snippet 식별자를 함께 검증한다**

Run:

```bash
rtk ./gradlew test --tests com.heymoa.user.presentation.api.UserControllerDocsTest
rtk find build/generated-snippets -path '*getCurrentUser*/resource.json' -type f | rtk sort
```

Expected: 3 tests PASS, 정확히 세 식별자의 `resource.json`이 출력된다.

- [ ] **Step 8: User 문서 테스트를 커밋한다**

```bash
rtk git add src/test/kotlin/com/heymoa/user/presentation/api/UserControllerDocsTest.kt
rtk git commit -m "test: 현재 사용자 API 문서화"
```

---

### Task 5: OpenAPI 정규화기를 TDD로 구현

**Files:**
- Create: `src/test/kotlin/com/heymoa/support/docs/OpenApi3Normalizer.kt`
- Create: `src/test/kotlin/com/heymoa/support/docs/OpenApi3NormalizerTest.kt`

**Interfaces:**
- Consumes: `OpenApi3Normalizer.normalize(source: Path, snippets: Path, target: Path)`, 원본 `openapi3.yaml`, `**/resource.json`
- Produces: 최종 `openapi3.yml`; CLI `OpenApi3Normalizer.main(arrayOf(source, snippets, target))`

- [ ] **Step 1: 핵심 병합·보안·예시 보정 실패 테스트를 작성한다**

`OpenApi3NormalizerTest.kt`에 `@TempDir lateinit var tempDir: Path`와 Jackson YAML mapper를 두고 다음 테스트를 작성한다. Fixture는 실제 generator 형태와 동일하게 `paths -> /v1/users/me -> get -> responses -> content -> application/json` 구조를 사용한다.

```kotlin
@Test
fun `보호 operation의 식별자 보안 공통 401과 오류 예시를 정규화한다`() {
    val source = tempDir.resolve("openapi3.yaml")
    val snippets = tempDir.resolve("snippets")
    val target = tempDir.resolve("openapi3.yml")
    Files.createDirectories(snippets.resolve("getCurrentUser_UserNotFoundException"))
    Files.writeString(
        source,
        """
        openapi: 3.0.1
        info: {title: Heymoa API, description: Heymoa 서버 REST API, version: 1.0.0}
        servers: [{url: /}]
        paths:
          /v1/users/me:
            get:
              operationId: getCurrentUser_
              tags: [Users]
              responses:
                '200': {description: OK}
                '404':
                  description: Not Found
                  content:
                    application/json:
                      schema: {$ref: '#/components/schemas/AppErrorResponse'}
                      examples:
                        getCurrentUser_UserNotFoundException:
                          value: {success: false, data: null, error: {code: USER_NOT_FOUND, message: 사용자를 찾을 수 없습니다., details: null}}
        components: {schemas: {}}
        """.trimIndent(),
    )
    Files.writeString(
        snippets.resolve("getCurrentUser_UserNotFoundException/resource.json"),
        """{"operationId":"getCurrentUser_UserNotFoundException","request":{"path":"/v1/users/me","method":"GET"},"response":{"status":404,"responseFields":[]}}""",
    )

    OpenApi3Normalizer.normalize(source, snippets, target)

    val root = yamlMapper.readTree(target.toFile())
    val operation = root.at("/paths/~1v1~1users~1me/get")
    assertThat(operation["operationId"].asText()).isEqualTo("getCurrentUser")
    assertThat(operation.at("/security/0/accessCookie").isArray).isTrue()
    assertThat(operation.at("/responses/401/${'$'}ref").asText())
        .isEqualTo("#/components/responses/Unauthorized")
    assertThat(operation.at("/responses/404/description").asText()).isEqualTo("사용자를 찾을 수 없음")
    assertThat(operation.at("/responses/404/content/application~1json/examples/USER_NOT_FOUND/value/error/code").asText())
        .isEqualTo("USER_NOT_FOUND")
    assertThat(root.at("/components/securitySchemes/accessCookie/in").asText()).isEqualTo("cookie")
    assertThat(root.at("/components/securitySchemes/accessCookie/name").asText()).isEqualTo("access_token")
    assertThat(root.at("/components/responses/Unauthorized/description").asText()).isEqualTo("인증 필요")
    assertThat(root.at("/components/responses/Unauthorized/content/application~1json/examples/UNAUTHORIZED/value/error/code").asText())
        .isEqualTo("UNAUTHORIZED")
    assertThat(source).doesNotExist()
}
```

- [ ] **Step 2: nullable/optional/constraint 보정 실패 테스트를 추가한다**

같은 파일에 다음 테스트를 추가한다. Resource fixture의 field attributes는 Task 2의 key를 그대로 사용한다.

```kotlin
@Test
fun `resource descriptor 속성으로 nullable optional 예시 enum과 제약을 보정한다`() {
    val source = tempDir.resolve("openapi3.yaml")
    val snippets = tempDir.resolve("snippets")
    val target = tempDir.resolve("openapi3.yml")
    Files.createDirectories(snippets.resolve("getCurrentUser_Success"))
    Files.writeString(
        source,
        """
        openapi: 3.0.1
        info: {title: Heymoa API, version: 1.0.0}
        paths:
          /v1/users/me:
            get:
              operationId: getCurrentUser_Success
              responses:
                '200':
                  description: OK
                  content:
                    application/json:
                      schema: {$ref: '#/components/schemas/CurrentUserResponse'}
        components:
          schemas:
            CurrentUserResponse:
              type: object
              required: [success, data, error]
              properties:
                success: {type: boolean}
                data:
                  type: object
                  required: [userId, status]
                  properties:
                    userId: {type: string}
                    status: {type: string}
                error: {type: object}
        """.trimIndent(),
    )
    Files.writeString(
        snippets.resolve("getCurrentUser_Success/resource.json"),
        """
        {
          "operationId":"getCurrentUser_Success",
          "request":{"path":"/v1/users/me","method":"GET","pathParameters":[],"queryParameters":[]},
          "response":{"status":200,"responseFields":[
            {"path":"error","optional":false,"attributes":{"docsNullable":true}},
            {"path":"data.userId","optional":false,"attributes":{"docsNullable":false,"docsExample":"0HZX2K7M9Q4AC","docsPattern":"^[0-9A-HJKMNP-TV-Z]{13}${'$'}","docsMinLength":13,"docsMaxLength":13}},
            {"path":"data.status","optional":true,"attributes":{"docsNullable":false,"docsExample":"ACTIVE","docsEnum":["READY","ACTIVE","COMPLETED","INTERRUPTED"]}}
          ]}
        }
        """.trimIndent(),
    )

    OpenApi3Normalizer.normalize(source, snippets, target)

    val root = yamlMapper.readTree(target.toFile())
    val schema = root.at("/components/schemas/CurrentUserResponse")
    assertThat(schema.at("/properties/error/nullable").asBoolean()).isTrue()
    assertThat(schema.at("/properties/data/properties/userId/example").asText()).isEqualTo("0HZX2K7M9Q4AC")
    assertThat(schema.at("/properties/data/properties/userId/minLength").asInt()).isEqualTo(13)
    assertThat(schema.at("/properties/data/properties/data/status").isMissingNode).isTrue()
    assertThat(schema.at("/properties/data/properties/status/enum").map { it.asText() })
        .containsExactly("READY", "ACTIVE", "COMPLETED", "INTERRUPTED")
    assertThat(schema.at("/properties/data/required").map { it.asText() }).doesNotContain("status")
}
```

- [ ] **Step 3: 공개 operation과 query/path parameter 보정 실패 테스트를 추가한다**

```kotlin
@Test
fun `공개 operation은 빈 security를 갖고 parameter 계약을 보정한다`() {
    val source = tempDir.resolve("openapi3.yaml")
    val snippets = tempDir.resolve("snippets")
    val target = tempDir.resolve("openapi3.yml")
    Files.createDirectories(snippets.resolve("refreshToken_Success"))
    Files.writeString(
        source,
        """
        openapi: 3.0.1
        info: {title: API, version: 0}
        paths:
          /v1/auth/refresh:
            post:
              operationId: refreshToken_Success
              parameters:
                - name: status
                  in: query
                  required: false
                  schema: {type: string}
              responses:
                '200': {description: OK}
        components: {schemas: {}}
        """.trimIndent(),
    )
    Files.writeString(
        snippets.resolve("refreshToken_Success/resource.json"),
        """
        {
          "operationId":"refreshToken_Success",
          "request":{
            "path":"/v1/auth/refresh",
            "method":"POST",
            "pathParameters":[],
            "queryParameters":[
              {"name":"status","optional":true,"attributes":{"docsNullable":false,"docsExample":"ACTIVE","docsEnum":["READY","ACTIVE","COMPLETED","INTERRUPTED"]}}
            ]
          },
          "response":{"status":200,"responseFields":[]}
        }
        """.trimIndent(),
    )

    OpenApi3Normalizer.normalize(source, snippets, target)

    val normalizedRoot = yamlMapper.readTree(target.toFile())
    val operation = normalizedRoot.at("/paths/~1v1~1auth~1refresh/post")
    assertThat(operation["security"].isArray).isTrue()
    assertThat(operation["security"]).isEmpty()
    assertThat(operation["responses"].has("401")).isFalse()
    val statusParameter = operation["parameters"].single { it["name"].asText() == "status" }
    assertThat(statusParameter["required"].asBoolean()).isFalse()
    assertThat(statusParameter["example"].asText()).isEqualTo("ACTIVE")
    assertThat(statusParameter.at("/schema/enum").map { it.asText() })
        .containsExactly("READY", "ACTIVE", "COMPLETED", "INTERRUPTED")
}
```

- [ ] **Step 4: 정규화기 테스트가 RED인지 확인한다**

Run:

```bash
rtk ./gradlew test --tests com.heymoa.support.docs.OpenApi3NormalizerTest
```

Expected: `OpenApi3Normalizer`를 찾지 못해 compilation FAIL.

- [ ] **Step 5: YAML 입출력, 보안, operation/response 정규화를 구현한다**

`OpenApi3Normalizer.kt`는 다음 public entry point를 정확히 제공한다.

```kotlin
package com.heymoa.support.docs

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.deleteIfExists
import kotlin.io.path.extension
import kotlin.io.path.isRegularFile
import kotlin.io.path.name

object OpenApi3Normalizer {
    private val yamlMapper = ObjectMapper(YAMLFactory())
    private val jsonMapper = ObjectMapper()
    private val publicOperations = setOf(
        OperationKey("/v1/auth/refresh", "post"),
        OperationKey("/v1/auth/logout", "post"),
    )

    @JvmStatic
    fun main(args: Array<String>) {
        require(args.size == 3) { "source, snippets, target 경로가 필요합니다." }
        normalize(Path.of(args[0]), Path.of(args[1]), Path.of(args[2]))
    }

    fun normalize(source: Path, snippets: Path, target: Path) {
        val root = yamlMapper.readTree(source.toFile()) as ObjectNode
        val resources = readResources(snippets)
        normalizeInfo(root)
        addCommonComponents(root)
        normalizeOperations(root, resources)
        Files.createDirectories(target.parent)
        yamlMapper.writeValue(target.toFile(), root)
        if (source != target) source.deleteIfExists()
    }
}
```

같은 object 안의 private 구현은 아래 행위를 각각 이름이 드러나는 함수로 분리한다.

```kotlin
private fun readResources(snippets: Path): List<ResourceMetadata>
private fun normalizeInfo(root: ObjectNode)
private fun addCommonComponents(root: ObjectNode)
private fun normalizeOperations(root: ObjectNode, resources: List<ResourceMetadata>)
private fun normalizeOperation(operation: ObjectNode, key: OperationKey, resources: List<ResourceMetadata>)
private fun normalizeResponses(operation: ObjectNode)
private fun normalizeExampleKeys(response: ObjectNode)
private fun applyFieldMetadata(root: ObjectNode, operation: ObjectNode, resource: ResourceMetadata)
private fun applyParameterMetadata(operation: ObjectNode, resource: ResourceMetadata)
private fun schemaAtPath(schema: ObjectNode, path: String): ObjectNode?
private fun applyAttributes(schema: ObjectNode, descriptor: DescriptorMetadata)
private fun removeOptionalFromRequired(schemaRoot: ObjectNode, path: String)
```

내부 모델은 JSON tree에서 실제 필요한 값만 가져온다.

```kotlin
private data class OperationKey(val path: String, val method: String)

private data class ResourceMetadata(
    val operationId: String,
    val key: OperationKey,
    val status: String,
    val responseFields: List<DescriptorMetadata>,
    val pathParameters: List<DescriptorMetadata>,
    val queryParameters: List<DescriptorMetadata>,
)

private data class DescriptorMetadata(
    val path: String,
    val optional: Boolean,
    val attributes: JsonNode,
)
```

구현 세부 계약:

- `normalizeInfo`는 기존 generator 값과 무관하게 title/description/version/server를 Global Constraints 값으로 덮어쓴다.
- `addCommonComponents`는 `AppErrorResponse` schema, `accessCookie`, 실제 response object인 `Unauthorized`를 만든다.
- `Unauthorized` example value는 `success=false`, `data=null`, `error.code=UNAUTHORIZED`, `error.message=인증이 필요합니다.`, `error.details=null`이다.
- 각 path의 HTTP method `get/post/put/patch/delete`만 operation으로 순회한다.
- operation ID는 마지막 `_`만 제거한다. `_Success` 등이 남아 있는 단일 resource operation은 첫 `_` 앞의 prefix로 정규화한다.
- 공개 operation은 `security: []`, 보호 operation은 `security: [{accessCookie: []}]`와 `401: {$ref: '#/components/responses/Unauthorized'}`를 갖는다.
- response example key는 example value의 `error.code`가 있으면 그 코드로 바꾼다. 성공 example은 `SUCCESS`로 바꾸되 같은 status에 하나만 유지한다.
- status 설명은 `200/201/204/400/401/403/404/409`에 대해 각각 성공 문맥 또는 `잘못된 요청`, `인증 필요`, `권한 없음`, `...찾을 수 없음`, `요청 상태 충돌`의 한글 설명을 사용한다. `UserController` 200은 `현재 사용자 조회 성공`, 404는 `사용자를 찾을 수 없음`으로 resource operation prefix를 기준으로 특화한다.
- field schema는 response의 `$ref`가 가리키는 component schema에서 dot path를 따라간다. `[]`는 array items로 이동한다.
- `docsNullable`은 OpenAPI 3.0 `nullable`; 나머지 custom key는 각각 `example`, `enum`, `format`, `pattern`, `minLength`, `maxLength`, `minimum`, `maximum`으로 옮긴다.
- descriptor `optional=true`이면 해당 field를 부모 schema의 `required` 배열에서 제거한다. nullable=true만으로 required에서 제거하지 않는다.
- parameter metadata는 name과 `in`으로 matching하고 `example`은 parameter level, enum/format/pattern/길이/범위/nullable은 parameter `schema`에 적용한다.

- [ ] **Step 6: 정규화기 단위 테스트를 통과시킨다**

Run:

```bash
rtk ./gradlew test --tests com.heymoa.support.docs.OpenApi3NormalizerTest
```

Expected: 3 tests PASS.

- [ ] **Step 7: 실제 User snippet으로 원본 YAML을 수동 생성해 정규화기의 입력 호환성을 확인한다**

Run:

```bash
rtk ./gradlew test --tests com.heymoa.user.presentation.api.UserControllerDocsTest openapi3
```

Expected: 아직 Gradle finalizer를 연결하지 않았으므로 `build/api-spec/openapi3.yaml` 생성. 생성 파일의 `/v1/users/me` GET에 200/401/404와 세 resource example이 존재하고, 정규화기 단위 fixture의 path/schema 구조와 일치한다.

- [ ] **Step 8: 정규화기와 테스트를 커밋한다**

```bash
rtk git add src/test/kotlin/com/heymoa/support/docs/OpenApi3Normalizer.kt src/test/kotlin/com/heymoa/support/docs/OpenApi3NormalizerTest.kt
rtk git commit -m "test: OpenAPI 명세 정규화기 추가"
```

---

### Task 6: Gradle 단일 명령 파이프라인과 프로젝트 규칙 연결

**Files:**
- Modify: `build.gradle.kts`
- Modify: `AGENTS.md`

**Interfaces:**
- Consumes: plugin의 `openapi3` task, `OpenApi3Normalizer.main`
- Produces: `./gradlew openapi3` 한 번으로 생성되는 `build/api-spec/openapi3.yml`

- [ ] **Step 1: 현재 openapi3가 최종 확장자와 정규화를 만족하지 못함을 확인한다**

Run:

```bash
rtk ./gradlew clean openapi3
rtk test -f build/api-spec/openapi3.yaml
rtk test ! -f build/api-spec/openapi3.yml
```

Expected: 두 파일 검사 모두 exit 0. 즉 원본 `.yaml`만 존재한다.

- [ ] **Step 2: 정규화 JavaExec를 openapi3 finalizer로 연결한다**

`build.gradle.kts`의 task 영역에 다음을 추가한다.

```kotlin
val normalizeOpenApi3 by tasks.registering(JavaExec::class) {
    group = "documentation"
    description = "Normalize generated OpenAPI 3 YAML into the final contract"
    dependsOn(tasks.named("testClasses"))
    classpath = sourceSets["test"].runtimeClasspath
    mainClass = "com.heymoa.support.docs.OpenApi3Normalizer"
    args(
        layout.buildDirectory.file("api-spec/openapi3.yaml").get().asFile.absolutePath,
        layout.buildDirectory.dir("generated-snippets").get().asFile.absolutePath,
        layout.buildDirectory.file("api-spec/openapi3.yml").get().asFile.absolutePath,
    )
}

tasks.named("openapi3") {
    finalizedBy(normalizeOpenApi3)
}
```

`openapi3` plugin task 자체가 `check`에 의존하므로 Docs 테스트와 전체 테스트가 먼저 실행된다. finalizer는 원본 생성 성공 후 test runtime classpath로 정규화기를 실행한다.

- [ ] **Step 3: AGENTS.md에 REST Docs 규칙을 추가한다**

`AGENTS.md`의 테스트 기술 스택 뒤에 다음 subsection을 추가한다.

```markdown
### ② REST Docs 및 OpenAPI 문서화
- REST Docs 기반 Controller 문서화 테스트는 **`XxxControllerDocsTest`** 로 명명하고 대상 Controller 하나만 `@WebMvcTest(XxxController::class)`에 포함합니다.
- 공통 문서화 지원 코드는 **`src/test/kotlin/com/heymoa/support/docs`** 에 둡니다.
- API별 성공, 요청 검증 400, 인증 401, 실제 인가 403, 명시적인 핵심 업무 예외만 문서화하며 일반 500과 발생하지 않는 가상 예외는 제외합니다.
- 문서 식별자는 `{operationId}_Success`, `{operationId}_{ExceptionName}`, `{operationId}_Unauthorized`, `{operationId}_Forbidden`, `{operationId}_BadRequest` 형식을 사용합니다.
- field와 parameter는 required/optional과 nullable을 구분하고 실제 example, enum, format, pattern, 길이 및 범위 제약을 기록합니다.
- OpenAPI 최종 산출물은 `./gradlew openapi3`으로 **`build/api-spec/openapi3.yml`** 에 생성하며 build 산출물을 Git에 커밋하지 않습니다.
```

기존 `### ② 테스트 중요도 우선순위`는 `### ③ 테스트 중요도 우선순위`로 번호를 바꾼다.

- [ ] **Step 4: 단일 명령으로 최종 산출물을 생성한다**

Run:

```bash
rtk ./gradlew clean openapi3
rtk test -f build/api-spec/openapi3.yml
rtk test ! -f build/api-spec/openapi3.yaml
```

Expected: BUILD SUCCESSFUL, 최종 `.yml`만 존재.

- [ ] **Step 5: 최종 명세의 핵심 계약을 자동 검증한다**

Run:

```bash
rtk rg -n 'operationId: getCurrentUser|accessCookie:|name: access_token|USER_NOT_FOUND|UNAUTHORIZED|^    "?(200|401|404)"?:' build/api-spec/openapi3.yml
```

Expected: `getCurrentUser`, `accessCookie`, `access_token`, `USER_NOT_FOUND`, `UNAUTHORIZED`, 200/401/404 항목이 모두 출력된다. 이 검사는 Task 5의 Jackson tree assertions가 검증한 구조를 사람이 읽을 수 있는 최종 파일에서도 재확인한다.

- [ ] **Step 6: 빌드 연결과 규칙을 커밋한다**

```bash
rtk git add build.gradle.kts AGENTS.md
rtk git commit -m "build: OpenAPI 최종 명세 생성 연결"
```

---

### Task 7: 전체 회귀 검증과 산출물 감사

**Files:**
- Verify only: all files from Tasks 1-6

**Interfaces:**
- Consumes: 전체 테스트 suite와 `openapi3` pipeline
- Produces: 통과 증거와 clean Git worktree; build 산출물은 untracked가 아니어야 한다.

- [ ] **Step 1: 문서화 집중 테스트를 실행한다**

Run:

```bash
rtk ./gradlew test --tests 'com.heymoa.support.docs.*' --tests com.heymoa.user.presentation.api.UserControllerDocsTest
```

Expected: 모든 support 단위 테스트와 User Docs 3 cases PASS.

- [ ] **Step 2: 전체 테스트와 스타일 검사를 실행한다**

Run:

```bash
rtk ./gradlew test spotlessCheck
```

Expected: BUILD SUCCESSFUL. 실패가 있으면 `superpowers:systematic-debugging`으로 원인을 분리하고 관련 task의 테스트를 먼저 재실행한다.

- [ ] **Step 3: 최종 OpenAPI를 clean 상태에서 재생성한다**

Run:

```bash
rtk ./gradlew clean openapi3
```

Expected: BUILD SUCCESSFUL; `build/api-spec/openapi3.yml` 생성, `.yaml` 없음.

- [ ] **Step 4: Swagger/springdoc 재도입과 산출물 추적 여부를 감사한다**

Run:

```bash
rtk rg -n 'springdoc|swagger|io\.swagger\.v3\.oas\.annotations' build.gradle.kts src/main src/test || true
rtk git status --short
```

Expected: 첫 명령은 결과 없음. 두 번째 명령은 clean이며 `build/api-spec/openapi3.yml`이 표시되지 않는다.

- [ ] **Step 5: 완료 전 diff와 커밋 이력을 확인한다**

Run:

```bash
rtk git log --oneline 7
rtk git diff HEAD~6..HEAD --check
```

Expected: Tasks 1-6의 의도별 커밋이 보이고 `git diff --check` 오류 없음. 검증 때문에 코드 수정이 생겼다면 해당 책임의 기존 커밋에 amend하지 말고 `fix: REST Docs OpenAPI 생성 검증 보완` 커밋을 추가한 뒤 Step 1-4를 다시 실행한다.
