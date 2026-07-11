# Annotation-based OpenAPI UI Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 현재 REST API 세 개를 presentation 계층 어노테이션으로 문서화하고, local 전용 Swagger UI를 제공하면서 refresh 응답의 토큰 본문 노출을 제거한다.

**Architecture:** application의 `Result`/`Projection`은 내부 모델로 유지하고 Controller에서 presentation의 `*Response`로 변환한다. OpenAPI 설정과 어노테이션은 presentation 계층에만 두며, local에서는 문서 경로를 공개하고 production에서는 springdoc endpoint를 비활성화한다.

**Tech Stack:** Kotlin 2.3.21, Java 21, Spring Boot 3.5.16, Spring Security, springdoc-openapi 2.8.17, Kotest DescribeSpec, MockK, JUnit 5, RestAssured

## Global Constraints

- `org.springdoc:springdoc-openapi-starter-webmvc-ui` 버전은 `2.8.17`로 고정한다.
- OpenAPI 어노테이션과 관련 설정은 presentation 계층에만 둔다.
- application의 `Result`, `Projection` 및 domain 모델을 API 응답으로 직접 노출하지 않는다.
- 외부 응답 DTO는 presentation 계층에 두고 `*Response`로 명명한다.
- Controller에서 application 결과를 presentation 응답으로 변환한다.
- API interface와 커스텀 조합 문서 어노테이션은 만들지 않는다.
- Swagger UI와 OpenAPI endpoint는 local에서만 활성화하고 production에서는 비활성화한다.
- refresh 성공 본문에 access token과 refresh token을 포함하지 않는다.
- 단위 테스트는 Kotest `DescribeSpec`와 MockK를 사용한다.
- 통합/E2E 테스트는 JUnit 5와 저장소 공통 기반 클래스를 사용한다.
- 모든 테스트 명칭은 한글로 작성한다.
- 각 구현 task가 끝날 때 해당 범위만 별도 커밋한다.

---

## File Structure

### 새 파일

- `src/main/kotlin/com/heymoa/common/presentation/api/openapi/OpenApiConfig.kt`: API metadata와 `accessCookie` security scheme 정의
- `src/main/kotlin/com/heymoa/auth/presentation/api/response/RefreshTokensResponse.kt`: refresh 외부 성공 계약
- `src/main/kotlin/com/heymoa/auth/presentation/api/response/LogoutResponse.kt`: logout 외부 성공 계약
- `src/main/kotlin/com/heymoa/user/presentation/api/response/CurrentUserInfoResponse.kt`: current-user 외부 성공 계약과 projection 변환
- `src/test/kotlin/com/heymoa/auth/presentation/api/AuthV1ControllerTest.kt`: auth Controller 응답 및 cookie 계약 단위 테스트
- `src/test/kotlin/com/heymoa/user/presentation/api/UserV1ControllerTest.kt`: projection-to-response 변환 단위 테스트
- `src/test/kotlin/com/heymoa/openapi/OpenApiE2eTest.kt`: 생성된 OpenAPI 문서와 security scheme 검증
- `src/test/kotlin/com/heymoa/openapi/OpenApiDisabledE2eTest.kt`: springdoc 비활성화 시 endpoint 부재 검증

### 수정 파일

- `build.gradle.kts`: springdoc starter 의존성 추가
- `src/main/resources/application-local.yml`: Swagger UI와 API docs 활성화
- `src/main/resources/application-prod.yml`: Swagger UI와 API docs 비활성화
- `src/main/kotlin/com/heymoa/common/presentation/api/security/SecurityConfig.kt`: 문서 endpoint 허용
- `src/main/kotlin/com/heymoa/auth/presentation/api/AuthV1Controller.kt`: response 매핑, token 본문 제거, cookie placeholder 수정, OpenAPI operation 선언
- `src/main/kotlin/com/heymoa/user/presentation/api/UserV1Controller.kt`: response 매핑과 OpenAPI operation 선언
- `src/main/kotlin/com/heymoa/common/presentation/api/response/AppResponse.kt`: 공통 envelope schema 설명
- `src/main/kotlin/com/heymoa/common/presentation/api/response/AppErrorBody.kt`: 공통 error schema 설명
- `src/main/kotlin/com/heymoa/common/presentation/api/response/AppErrorDetail.kt`: validation detail schema 설명
- `AGENTS.md`: API 계약 및 OpenAPI 계층 규칙 추가

---

### Task 1: Local-only OpenAPI 기반과 프로젝트 규칙

**Files:**
- Modify: `build.gradle.kts`
- Create: `src/main/kotlin/com/heymoa/common/presentation/api/openapi/OpenApiConfig.kt`
- Modify: `src/main/resources/application-local.yml`
- Modify: `src/main/resources/application-prod.yml`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/security/SecurityConfig.kt`
- Create: `src/test/kotlin/com/heymoa/openapi/OpenApiE2eTest.kt`
- Create: `src/test/kotlin/com/heymoa/openapi/OpenApiDisabledE2eTest.kt`
- Modify: `AGENTS.md`

**Interfaces:**
- Consumes: 기존 `SecurityConfig.securityFilterChain(HttpSecurity)`와 profile YAML
- Produces: `OpenApiConfig.openApi(): OpenAPI`, security scheme 이름 `accessCookie`, local `/v3/api-docs`와 `/swagger-ui.html`

- [ ] **Step 1: springdoc 의존성을 추가한다**

`build.gradle.kts`의 버전 상수와 Spring dependencies에 다음을 추가한다.

```kotlin
val springdocVersion = "2.8.17"
```

```kotlin
implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:$springdocVersion")
```

- [ ] **Step 2: local OpenAPI 계약의 실패 테스트를 작성한다**

`src/test/kotlin/com/heymoa/openapi/OpenApiE2eTest.kt`를 생성한다.

```kotlin
package com.heymoa.openapi

import com.heymoa.support.AbstractE2eTest
import io.restassured.RestAssured.given
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.hasKey
import org.junit.jupiter.api.Test
import org.springframework.test.context.ActiveProfiles

@ActiveProfiles("test", "local")
class OpenApiE2eTest : AbstractE2eTest() {
    @Test
    fun `local에서는 OpenAPI 문서와 access cookie 보안 스키마를 제공한다`() {
        given()
            .get("/v3/api-docs")
            .then()
            .statusCode(200)
            .body("components.securitySchemes", hasKey("accessCookie"))
            .body("components.securitySchemes.accessCookie.type", equalTo("apiKey"))
            .body("components.securitySchemes.accessCookie.in", equalTo("cookie"))
            .body("components.securitySchemes.accessCookie.name", equalTo("access_token"))
    }
}
```

- [ ] **Step 3: local 계약 테스트가 실패하는지 확인한다**

Run:

```bash
./gradlew test --tests 'com.heymoa.openapi.OpenApiE2eTest'
```

Expected: FAIL. `/v3/api-docs`가 `401` 또는 `404`이고 `accessCookie`가 아직 없다.

- [ ] **Step 4: local 전용 OpenAPI configuration을 구현한다**

`src/main/kotlin/com/heymoa/common/presentation/api/openapi/OpenApiConfig.kt`를 생성한다.

```kotlin
package com.heymoa.common.presentation.api.openapi

import io.swagger.v3.oas.models.Components
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.info.Info
import io.swagger.v3.oas.models.security.SecurityScheme
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile

@Configuration
@Profile("local")
class OpenApiConfig {
    @Bean
    fun openApi(): OpenAPI = OpenAPI()
        .info(
            Info()
                .title("Heymoa API")
                .version("v1")
                .description("Google 로그인 후 같은 local API origin에서 Try it out을 실행하세요."),
        )
        .components(
            Components().addSecuritySchemes(
                ACCESS_COOKIE_SCHEME,
                SecurityScheme()
                    .type(SecurityScheme.Type.APIKEY)
                    .`in`(SecurityScheme.In.COOKIE)
                    .name("access_token"),
            ),
        )

    companion object {
        const val ACCESS_COOKIE_SCHEME = "accessCookie"
    }
}
```

`@ActiveProfiles("test", "local")`은 두 profile을 함께 활성화하므로 test DB 설정을 유지하면서 이 configuration을 로드한다.

- [ ] **Step 5: 환경별 springdoc 설정을 추가한다**

`src/main/resources/application-local.yml`에 다음을 추가한다.

```yaml
springdoc:
  api-docs:
    enabled: true
  swagger-ui:
    enabled: true
    path: /swagger-ui.html
```

`src/main/resources/application-prod.yml`에 다음을 추가한다.

```yaml
springdoc:
  api-docs:
    enabled: false
  swagger-ui:
    enabled: false
```

- [ ] **Step 6: SecurityFilterChain에 문서 경로 허용 규칙을 추가한다**

`SecurityConfig.securityFilterChain`의 `authorizeHttpRequests` 첫 부분에 다음 세 규칙을 추가한다. production에서는 endpoint가 생성되지 않으므로 이 경로 허용이 문서를 노출시키지 않는다.

```kotlin
authorize("/swagger-ui.html", permitAll)
authorize("/swagger-ui/**", permitAll)
authorize("/v3/api-docs/**", permitAll)
```

- [ ] **Step 7: local 계약 테스트가 통과하는지 확인한다**

Run:

```bash
./gradlew test --tests 'com.heymoa.openapi.OpenApiE2eTest'
```

Expected: PASS. `/v3/api-docs`가 `200`이고 `accessCookie`의 type/in/name이 정확하다.

- [ ] **Step 8: springdoc 비활성화 실패 테스트를 작성한다**

`src/test/kotlin/com/heymoa/openapi/OpenApiDisabledE2eTest.kt`를 생성한다.

```kotlin
package com.heymoa.openapi

import com.heymoa.support.AbstractE2eTest
import io.restassured.RestAssured.given
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = [
        "springdoc.api-docs.enabled=false",
        "springdoc.swagger-ui.enabled=false",
    ],
)
class OpenApiDisabledE2eTest : AbstractE2eTest() {
    @Test
    fun `springdoc을 비활성화하면 OpenAPI 문서가 노출되지 않는다`() {
        given()
            .get("/v3/api-docs")
            .then()
            .statusCode(404)
    }

    @Test
    fun `springdoc을 비활성화하면 Swagger UI가 노출되지 않는다`() {
        given()
            .redirects().follow(false)
            .get("/swagger-ui.html")
            .then()
            .statusCode(404)
    }
}
```

- [ ] **Step 9: 비활성화 계약 테스트가 통과하는지 확인한다**

Run:

```bash
./gradlew test --tests 'com.heymoa.openapi.OpenApiDisabledE2eTest'
```

Expected: PASS. 두 endpoint 모두 `404`다.

- [ ] **Step 10: AGENTS.md에 API 계약 규칙을 추가한다**

`AGENTS.md`의 아키텍처 규칙에서 조회 DAO 규칙 다음에 아래 섹션을 추가한다.

```markdown
### ④ API 계약 및 OpenAPI 문서화 규칙 (API Contract & OpenAPI Rules)
- API 요청·응답 DTO는 **presentation 계층**에 둡니다.
- 외부 응답 DTO는 **`Response`** 접미사로 명명합니다.
- application의 `Result`, `Projection` 및 domain 모델을 API 응답으로 직접 노출하지 않습니다.
- Controller에서 application 결과를 presentation 응답 DTO로 변환합니다.
- OpenAPI 어노테이션은 presentation 계층의 Controller와 API DTO에만 사용합니다.
- application/domain 계층은 springdoc 및 Swagger 어노테이션에 의존하지 않습니다.
- 문서 어노테이션 분리만을 위한 API 인터페이스나 커스텀 조합 어노테이션은 반복 필요성이 확인되기 전까지 만들지 않습니다 (YAGNI).
- Swagger UI와 OpenAPI endpoint는 local 환경에서만 활성화합니다.
```

- [ ] **Step 11: Task 1 변경을 검증하고 커밋한다**

Run:

```bash
./gradlew spotlessCheck test --tests 'com.heymoa.openapi.*'
```

Expected: `BUILD SUCCESSFUL`.

Commit:

```bash
git add build.gradle.kts AGENTS.md src/main/resources/application-local.yml src/main/resources/application-prod.yml src/main/kotlin/com/heymoa/common/presentation/api/openapi/OpenApiConfig.kt src/main/kotlin/com/heymoa/common/presentation/api/security/SecurityConfig.kt src/test/kotlin/com/heymoa/openapi
git commit -m "feat: local OpenAPI UI 기반 추가"
```

---

### Task 2: Presentation 응답 계약과 토큰 본문 제거

**Files:**
- Create: `src/main/kotlin/com/heymoa/auth/presentation/api/response/RefreshTokensResponse.kt`
- Create: `src/main/kotlin/com/heymoa/auth/presentation/api/response/LogoutResponse.kt`
- Create: `src/main/kotlin/com/heymoa/user/presentation/api/response/CurrentUserInfoResponse.kt`
- Modify: `src/main/kotlin/com/heymoa/auth/presentation/api/AuthV1Controller.kt`
- Modify: `src/main/kotlin/com/heymoa/user/presentation/api/UserV1Controller.kt`
- Create: `src/test/kotlin/com/heymoa/auth/presentation/api/AuthV1ControllerTest.kt`
- Create: `src/test/kotlin/com/heymoa/user/presentation/api/UserV1ControllerTest.kt`

**Interfaces:**
- Consumes: `RefreshTokensService.invoke(RefreshTokensCommand): RefreshTokensResult`, `GetCurrentUserInfoService.invoke(Long): CurrentUserInfoProjection`
- Produces: `RefreshTokensResponse(message: String)`, `LogoutResponse(message: String)`, `CurrentUserInfoResponse.from(CurrentUserInfoProjection)`

- [ ] **Step 1: auth Controller의 실패 테스트를 작성한다**

`src/test/kotlin/com/heymoa/auth/presentation/api/AuthV1ControllerTest.kt`를 생성한다.

```kotlin
package com.heymoa.auth.presentation.api

import com.heymoa.auth.application.LogoutService
import com.heymoa.auth.application.RefreshTokensService
import com.heymoa.auth.application.dto.RefreshTokensResult
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseCookie

class AuthV1ControllerTest : DescribeSpec({
    val refreshTokensService = mockk<RefreshTokensService>()
    val logoutService = mockk<LogoutService>()
    val authCookieWriter = mockk<AuthCookieWriter>()
    val controller = AuthV1Controller(refreshTokensService, logoutService, authCookieWriter)

    describe("토큰 재발급") {
        it("토큰은 쿠키로만 전달하고 본문에는 성공 메시지만 반환한다") {
            val request = mockk<HttpServletRequest>()
            val response = mockk<HttpServletResponse>(relaxed = true)
            val accessCookie = ResponseCookie.from("access_token", "next-access").build()
            val refreshCookie = ResponseCookie.from("refresh_token", "next-refresh").build()
            every { request.getHeader("X-Forwarded-For") } returns null
            every { request.remoteAddr } returns "127.0.0.1"
            every { refreshTokensService(any()) } returns RefreshTokensResult("next-access", "next-refresh")
            every { authCookieWriter.createAccessTokenCookie("next-access") } returns accessCookie
            every { authCookieWriter.createRefreshTokenCookie("next-refresh") } returns refreshCookie

            val result = controller.refreshTokens(request, response, "test-agent", "old-refresh")

            result.statusCode.value() shouldBe 200
            result.body?.data?.message shouldBe "토큰이 갱신되었습니다."
            result.body?.data.toString().contains("next-access") shouldBe false
            result.body?.data.toString().contains("next-refresh") shouldBe false
            verify { response.addHeader(HttpHeaders.SET_COOKIE, accessCookie.toString()) }
            verify { response.addHeader(HttpHeaders.SET_COOKIE, refreshCookie.toString()) }
        }
    }

    describe("로그아웃") {
        it("성공 메시지 응답을 반환하고 인증 쿠키를 만료한다") {
            val response = mockk<HttpServletResponse>(relaxed = true)
            val accessCookie = ResponseCookie.from("access_token", "").maxAge(0).build()
            val refreshCookie = ResponseCookie.from("refresh_token", "").maxAge(0).build()
            every { logoutService(any()) } returns Unit
            every { authCookieWriter.createExpiredAccessTokenCookie() } returns accessCookie
            every { authCookieWriter.createExpiredRefreshTokenCookie() } returns refreshCookie

            val result = controller.logout("refresh-token", response)

            result.statusCode.value() shouldBe 200
            result.body?.data?.message shouldBe "성공적으로 로그아웃했습니다."
            verify { response.addHeader(HttpHeaders.SET_COOKIE, accessCookie.toString()) }
            verify { response.addHeader(HttpHeaders.SET_COOKIE, refreshCookie.toString()) }
        }
    }
})
```

- [ ] **Step 2: auth Controller 테스트가 컴파일 실패하는지 확인한다**

Run:

```bash
./gradlew test --tests 'com.heymoa.auth.presentation.api.AuthV1ControllerTest'
```

Expected: FAIL. `RefreshTokensResponse`/`LogoutResponse`가 없고 Controller 본문 타입이 아직 기존 타입이다.

- [ ] **Step 3: auth presentation 응답 DTO를 구현한다**

`RefreshTokensResponse.kt`:

```kotlin
package com.heymoa.auth.presentation.api.response

import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "토큰 갱신 결과")
data class RefreshTokensResponse(
    @field:Schema(description = "처리 결과 메시지", example = "토큰이 갱신되었습니다.")
    val message: String,
)
```

`LogoutResponse.kt`:

```kotlin
package com.heymoa.auth.presentation.api.response

import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "로그아웃 결과")
data class LogoutResponse(
    @field:Schema(description = "처리 결과 메시지", example = "성공적으로 로그아웃했습니다.")
    val message: String,
)
```

- [ ] **Step 4: AuthV1Controller를 presentation 응답으로 변환한다**

refresh method 전체를 다음과 같이 변경한다.

```kotlin
@PostMapping("/refresh")
fun refreshTokens(
    httpRequest: HttpServletRequest,
    httpResponse: HttpServletResponse,
    @RequestHeader(HttpHeaders.USER_AGENT, required = false) userAgent: String?,
    @CookieValue(name = "\${auth.refresh-token.cookie.name}", required = false) refreshToken: String?,
): ResponseEntity<AppResponse<RefreshTokensResponse>> {
    val ipAddress = getClientIp(httpRequest)
    val command = RefreshTokensCommand(
        refreshToken = refreshToken,
        ipAddress = ipAddress,
        userAgent = userAgent,
    )
    val result = refreshTokensService(command)

    httpResponse.addHeader(
        HttpHeaders.SET_COOKIE,
        authCookieWriter.createAccessTokenCookie(result.accessToken).toString(),
    )
    httpResponse.addHeader(
        HttpHeaders.SET_COOKIE,
        authCookieWriter.createRefreshTokenCookie(result.refreshToken).toString(),
    )

    return ResponseEntity.ok(
        AppResponse.success(RefreshTokensResponse(message = "토큰이 갱신되었습니다.")),
    )
}
```

logout method 전체를 다음과 같이 변경한다.

```kotlin
@PostMapping("/logout")
fun logout(
    @CookieValue(name = "\${auth.refresh-token.cookie.name}", required = false) refreshToken: String?,
    httpResponse: HttpServletResponse,
): ResponseEntity<AppResponse<LogoutResponse>> {
    val command = LogoutCommand(refreshToken = refreshToken)
    logoutService(command)

    httpResponse.addHeader(
        HttpHeaders.SET_COOKIE,
        authCookieWriter.createExpiredAccessTokenCookie().toString(),
    )
    httpResponse.addHeader(
        HttpHeaders.SET_COOKIE,
        authCookieWriter.createExpiredRefreshTokenCookie().toString(),
    )

    return ResponseEntity.ok(
        AppResponse.success(LogoutResponse(message = "성공적으로 로그아웃했습니다.")),
    )
}
```

- [ ] **Step 5: auth Controller 테스트가 통과하는지 확인한다**

Run:

```bash
./gradlew test --tests 'com.heymoa.auth.presentation.api.AuthV1ControllerTest'
```

Expected: PASS.

- [ ] **Step 6: user Controller의 실패 테스트를 작성한다**

`src/test/kotlin/com/heymoa/user/presentation/api/UserV1ControllerTest.kt`를 생성한다.

```kotlin
package com.heymoa.user.presentation.api

import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.user.application.GetCurrentUserInfoService
import com.heymoa.user.application.dto.CurrentUserInfoProjection
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk

class UserV1ControllerTest : DescribeSpec({
    val service = mockk<GetCurrentUserInfoService>()
    val controller = UserV1Controller(service)

    describe("현재 사용자 조회") {
        it("application projection을 presentation response로 변환한다") {
            every { service(userId = 1L) } returns CurrentUserInfoProjection(
                userId = 1L,
                name = "홍길동",
                email = "user@example.com",
            )

            val result = controller.getCurrentUserInfo(UserPrincipal(userId = 1L))

            result.statusCode.value() shouldBe 200
            result.body?.data?.userId shouldBe 1L
            result.body?.data?.name shouldBe "홍길동"
            result.body?.data?.email shouldBe "user@example.com"
        }
    }
})
```

- [ ] **Step 7: user Controller 테스트가 컴파일 실패하는지 확인한다**

Run:

```bash
./gradlew test --tests 'com.heymoa.user.presentation.api.UserV1ControllerTest'
```

Expected: FAIL. Controller가 아직 `CurrentUserInfoProjection`을 직접 반환한다.

- [ ] **Step 8: CurrentUserInfoResponse와 변환 함수를 구현한다**

`src/main/kotlin/com/heymoa/user/presentation/api/response/CurrentUserInfoResponse.kt`:

```kotlin
package com.heymoa.user.presentation.api.response

import com.heymoa.user.application.dto.CurrentUserInfoProjection
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "현재 사용자 정보")
data class CurrentUserInfoResponse(
    @field:Schema(description = "사용자 ID", example = "1")
    val userId: Long,
    @field:Schema(description = "사용자 이름", example = "홍길동")
    val name: String,
    @field:Schema(description = "이메일", example = "user@example.com")
    val email: String,
) {
    companion object {
        fun from(projection: CurrentUserInfoProjection): CurrentUserInfoResponse = CurrentUserInfoResponse(
            userId = projection.userId,
            name = projection.name,
            email = projection.email,
        )
    }
}
```

`UserV1Controller`의 반환 타입과 본문을 다음으로 변경한다.

```kotlin
fun getCurrentUserInfo(
    @AuthenticationPrincipal principal: UserPrincipal,
): ResponseEntity<AppResponse<CurrentUserInfoResponse>> {
    val projection = getCurrentUserInfoService(userId = principal.userId)
    val response = CurrentUserInfoResponse.from(projection)

    return ResponseEntity.ok(AppResponse.success(response))
}
```

- [ ] **Step 9: presentation 응답 계약 테스트 전체를 실행한다**

Run:

```bash
./gradlew test --tests 'com.heymoa.auth.presentation.api.AuthV1ControllerTest' --tests 'com.heymoa.user.presentation.api.UserV1ControllerTest'
```

Expected: PASS.

- [ ] **Step 10: Task 2 변경을 검증하고 커밋한다**

Run:

```bash
./gradlew spotlessCheck test --tests 'com.heymoa.*.presentation.api.*ControllerTest'
```

Expected: `BUILD SUCCESSFUL`.

Commit:

```bash
git add src/main/kotlin/com/heymoa/auth/presentation/api src/main/kotlin/com/heymoa/user/presentation/api src/test/kotlin/com/heymoa/auth/presentation/api src/test/kotlin/com/heymoa/user/presentation/api
git commit -m "refactor: API 응답 모델을 presentation 계층으로 분리"
```

---

### Task 3: API operation과 공통 schema 문서화

**Files:**
- Modify: `src/main/kotlin/com/heymoa/auth/presentation/api/AuthV1Controller.kt`
- Modify: `src/main/kotlin/com/heymoa/user/presentation/api/UserV1Controller.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/response/AppResponse.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/response/AppErrorBody.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/response/AppErrorDetail.kt`
- Modify: `src/test/kotlin/com/heymoa/openapi/OpenApiE2eTest.kt`

**Interfaces:**
- Consumes: Task 1의 `OpenApiConfig.ACCESS_COOKIE_SCHEME`, Task 2의 세 presentation response DTO
- Produces: 세 operation, 응답 상태, schema, `/v1/users/me`의 `accessCookie` requirement를 포함한 OpenAPI JSON

- [ ] **Step 1: 세 operation 문서 계약의 실패 테스트를 추가한다**

`OpenApiE2eTest`에 다음 테스트를 추가한다.

```kotlin
@Test
fun `현재 REST API 세 개를 모두 문서화한다`() {
    given()
        .get("/v3/api-docs")
        .then()
        .statusCode(200)
        .body("paths.'/v1/auth/refresh'.post.summary", equalTo("토큰 갱신"))
        .body("paths.'/v1/auth/logout'.post.summary", equalTo("로그아웃"))
        .body("paths.'/v1/users/me'.get.summary", equalTo("현재 사용자 조회"))
        .body("paths.'/v1/auth/refresh'.post.responses", hasKey("200"))
        .body("paths.'/v1/auth/refresh'.post.responses", hasKey("400"))
        .body("paths.'/v1/auth/refresh'.post.responses", hasKey("500"))
        .body("paths.'/v1/auth/logout'.post.responses", hasKey("200"))
        .body("paths.'/v1/auth/logout'.post.responses", hasKey("500"))
        .body("paths.'/v1/users/me'.get.responses", hasKey("200"))
        .body("paths.'/v1/users/me'.get.responses", hasKey("401"))
        .body("paths.'/v1/users/me'.get.responses", hasKey("404"))
        .body("paths.'/v1/users/me'.get.responses", hasKey("500"))
}

@Test
fun `현재 사용자 API에만 access cookie 인증 요구사항을 문서화한다`() {
    given()
        .get("/v3/api-docs")
        .then()
        .statusCode(200)
        .body("paths.'/v1/users/me'.get.security[0]", hasKey("accessCookie"))
        .body("paths.'/v1/auth/refresh'.post.security", equalTo(null))
        .body("paths.'/v1/auth/logout'.post.security", equalTo(null))
}
```

- [ ] **Step 2: operation 문서 계약 테스트가 실패하는지 확인한다**

Run:

```bash
./gradlew test --tests 'com.heymoa.openapi.OpenApiE2eTest'
```

Expected: FAIL. summary, 명시적 response 또는 user security requirement가 없다.

- [ ] **Step 3: 공통 response schema를 문서화한다**

`AppResponse`의 각 필드에 다음 `@field:Schema`를 추가한다.

```kotlin
@field:Schema(description = "요청 성공 여부", example = "true")
val success: Boolean

@field:Schema(description = "성공 응답 데이터", nullable = true)
val data: T? = null

@field:Schema(description = "실패 응답 정보", nullable = true)
val error: AppErrorBody? = null
```

`AppErrorBody` 필드는 다음과 같이 설명한다.

```kotlin
@field:Schema(description = "에러 코드", example = "BAD_REQUEST")
val code: String

@field:Schema(description = "에러 메시지", example = "잘못된 요청입니다.")
val message: String

@field:Schema(description = "필드별 상세 오류", nullable = true)
val details: List<AppErrorDetail>? = null
```

`AppErrorDetail` 필드는 다음과 같이 설명한다.

```kotlin
@field:Schema(description = "오류가 발생한 필드", example = "email")
val field: String

@field:Schema(description = "필드 오류 메시지", example = "올바른 이메일 형식이어야 합니다.")
val message: String
```

세 파일에 `io.swagger.v3.oas.annotations.media.Schema` import를 추가한다.

- [ ] **Step 4: AuthV1Controller operation을 직접 문서화한다**

`AuthV1Controller`에 다음 import를 추가한다.

```kotlin
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag
```

Controller에 `@Tag(name = "Auth", description = "인증 API")`를 추가한다.

refresh method에 다음을 추가한다.

```kotlin
@Operation(
    summary = "토큰 갱신",
    description = "refresh_token 쿠키를 검증하고 access_token과 refresh_token 쿠키를 갱신합니다.",
)
@ApiResponses(
    value = [
        ApiResponse(responseCode = "200", description = "토큰 갱신 성공", useReturnTypeSchema = true),
        ApiResponse(responseCode = "400", description = "refresh token이 없거나 유효하지 않음"),
        ApiResponse(responseCode = "500", description = "서버 내부 오류"),
    ],
)
```

refresh cookie parameter에 다음 설명을 추가한다.

```kotlin
@Parameter(description = "갱신에 사용할 refresh token 쿠키", required = false)
```

logout method에 다음을 추가한다.

```kotlin
@Operation(
    summary = "로그아웃",
    description = "서버 세션을 정리하고 인증 쿠키를 만료합니다. refresh_token이 없어도 성공합니다.",
)
@ApiResponses(
    value = [
        ApiResponse(responseCode = "200", description = "로그아웃 성공", useReturnTypeSchema = true),
        ApiResponse(responseCode = "500", description = "서버 내부 오류"),
    ],
)
```

logout cookie parameter에도 다음 설명을 추가한다.

```kotlin
@Parameter(description = "폐기할 refresh token 쿠키", required = false)
```

- [ ] **Step 5: UserV1Controller operation과 cookie 인증을 문서화한다**

`UserV1Controller`에 다음 import를 추가한다.

```kotlin
import com.heymoa.common.presentation.api.openapi.OpenApiConfig
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import io.swagger.v3.oas.annotations.tags.Tag
```

Controller에 `@Tag(name = "User", description = "사용자 API")`를 추가한다. `/me` method에 다음을 추가한다.

```kotlin
@Operation(
    summary = "현재 사용자 조회",
    description = "access_token 쿠키로 인증된 현재 사용자 정보를 조회합니다.",
)
@SecurityRequirement(name = OpenApiConfig.ACCESS_COOKIE_SCHEME)
@ApiResponses(
    value = [
        ApiResponse(responseCode = "200", description = "현재 사용자 조회 성공", useReturnTypeSchema = true),
        ApiResponse(responseCode = "401", description = "인증 쿠키가 없거나 유효하지 않음"),
        ApiResponse(responseCode = "404", description = "사용자를 찾을 수 없음"),
        ApiResponse(responseCode = "500", description = "서버 내부 오류"),
    ],
)
```

`@AuthenticationPrincipal` parameter에는 문서에서 숨기도록 다음을 함께 적용한다.

```kotlin
@Parameter(hidden = true)
```

- [ ] **Step 6: 전체 OpenAPI 계약 테스트가 통과하는지 확인한다**

Run:

```bash
./gradlew test --tests 'com.heymoa.openapi.OpenApiE2eTest'
```

Expected: PASS. 세 operation, 상태 코드, security requirement가 정확하다.

- [ ] **Step 7: Task 3 변경을 검증하고 커밋한다**

Run:

```bash
./gradlew spotlessCheck test --tests 'com.heymoa.openapi.*' --tests 'com.heymoa.*.presentation.api.*ControllerTest'
```

Expected: `BUILD SUCCESSFUL`.

Commit:

```bash
git add src/main/kotlin/com/heymoa/auth/presentation/api/AuthV1Controller.kt src/main/kotlin/com/heymoa/user/presentation/api/UserV1Controller.kt src/main/kotlin/com/heymoa/common/presentation/api/response src/test/kotlin/com/heymoa/openapi/OpenApiE2eTest.kt
git commit -m "docs: 현재 API OpenAPI 계약 추가"
```

---

### Task 4: 전체 회귀 검증과 local 실행 확인

**Files:**
- Modify only if verification exposes a defect in files already listed above

**Interfaces:**
- Consumes: Task 1~3의 OpenAPI endpoint, presentation response, security annotations
- Produces: 포맷·컴파일·전체 테스트가 통과한 구현

- [ ] **Step 1: application/domain에 OpenAPI 어노테이션이 침범하지 않았는지 확인한다**

Run:

```bash
rg -n 'io\.swagger|org\.springdoc' src/main/kotlin/com/heymoa --glob '!**/presentation/**'
```

Expected: 출력 없음.

- [ ] **Step 2: refresh 응답에서 token 필드가 제거되었는지 정적 확인한다**

Run:

```bash
rg -n 'AppResponse<RefreshTokensResult>|AppResponse\.success\(result\)' src/main/kotlin
```

Expected: 출력 없음.

- [ ] **Step 3: 전체 포맷과 테스트를 실행한다**

Run:

```bash
./gradlew spotlessCheck test
```

Expected: `BUILD SUCCESSFUL`이며 실패 테스트가 없다.

- [ ] **Step 4: local 애플리케이션을 실행해 Swagger UI redirect를 확인한다**

PostgreSQL과 필수 local 환경 변수가 준비된 환경에서 실행한다.

```bash
./gradlew bootRun --args='--spring.profiles.active=local'
```

별도 terminal에서 확인한다.

```bash
curl -I http://localhost:8080/swagger-ui.html
curl -s http://localhost:8080/v3/api-docs | jq '.info.title, .paths | keys'
```

Expected: Swagger UI 요청은 UI resource로 redirect 또는 `200`이고, OpenAPI 출력에는 `Heymoa API`와 세 API path가 있다. 확인 후 `bootRun`을 종료한다.

- [ ] **Step 5: 검증 중 수정이 있었다면 최종 커밋한다**

검증으로 인한 수정이 없으면 이 단계에서는 커밋하지 않는다. 수정이 있었다면 관련 테스트를 다시 실행한 뒤 다음처럼 커밋한다.

```bash
git add AGENTS.md build.gradle.kts src/main/kotlin src/main/resources src/test/kotlin
git commit -m "fix: OpenAPI 통합 검증 이슈 수정"
```

- [ ] **Step 6: 최종 상태를 확인한다**

Run:

```bash
git status --short
git log -4 --oneline
```

Expected: 작업 트리가 clean이고 Task별 커밋이 순서대로 존재한다.
