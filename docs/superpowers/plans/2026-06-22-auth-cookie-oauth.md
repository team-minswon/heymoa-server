# Cookie OAuth Authentication Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make the existing Google OAuth authentication flow issue and consume HttpOnly access/refresh cookies, with refresh rotation and focused E2E coverage.

**Architecture:** Keep the existing Spring Security OAuth2 Login and OAuth2 Resource Server setup. Add access-token cookie support, resolve JWTs from the `access_token` cookie through `BearerTokenResolver`, keep `/api/v1/users/me` as the canonical current-user endpoint, and preserve existing refresh-session persistence. Keep CSRF disabled for MVP with strict SameSite/CORS constraints documented in the design.

**Tech Stack:** Spring Boot 4.1, Spring Security 7, Kotlin 2.3, PostgreSQL/Flyway, RestAssured, JUnit 5, Testcontainers.

---

## File Structure

Create:

- `src/main/kotlin/com/realillust/common/presentation/security/CookieBearerTokenResolver.kt`  
  Reads `access_token` from request cookies and returns it to Spring Security Resource Server.

- `src/test/kotlin/com/realillust/auth/AuthCookieE2eTest.kt`  
  Focused E2E coverage for cookie-authenticated `/api/v1/users/me`, refresh rotation, and logout cookie expiry.

Modify:

- `src/main/kotlin/com/realillust/auth/application/AuthProperties.kt`  
  Add access-token cookie configuration alongside refresh-token cookie configuration.

- `src/main/resources/application.yml`  
  Add `auth.access-token.cookie` defaults.

- `src/main/resources/application-local.yml`  
  Add local access-token cookie domain.

- `src/main/resources/application-prod.yml`  
  Add production access-token cookie domain and keep refresh-token cookie domain as `.realillust.com`.

- `src/main/kotlin/com/realillust/auth/presentation/AuthCookieWriter.kt`  
  Add create/expire methods for access-token cookies and make cookie deletion include the configured domain.

- `src/main/kotlin/com/realillust/common/presentation/security/SecurityConfig.kt`  
  Register the cookie `BearerTokenResolver` with Resource Server.

- `src/main/kotlin/com/realillust/common/presentation/security/OAuth2AuthenticationSuccessHandler.kt`  
  Set both access and refresh cookies, then redirect to frontend callback with safe return path.

- `src/main/kotlin/com/realillust/common/presentation/security/OAuth2AuthenticationFailureHandler.kt`  
  Clear OAuth2 temporary cookies before redirecting to the configured failure URL.

- `src/main/kotlin/com/realillust/common/presentation/security/HttpCookieOAuth2AuthorizationRequestRepository.kt`  
  Preserve and validate `returnTo` through the OAuth2 round trip. If serializing `OAuth2AuthorizationRequest` is brittle, replace the storage shape with a smaller cookie payload in this same task.

- `src/main/kotlin/com/realillust/auth/presentation/AuthV1Controller.kt`  
  On refresh, set both cookies. On logout, expire both cookies.

Do not modify:

- `Session.token` naming.
- `sessions` table name.
- `/api/v1/users/me` route.
- refresh token rotation behavior in `AuthService.refresh()`.

---

### Task 1: Add Access Token Cookie Configuration and Writer

**Files:**

- Modify: `src/main/kotlin/com/realillust/auth/application/AuthProperties.kt`
- Modify: `src/main/resources/application.yml`
- Modify: `src/main/resources/application-local.yml`
- Modify: `src/main/resources/application-prod.yml`
- Modify: `src/main/kotlin/com/realillust/auth/presentation/AuthCookieWriter.kt`
- Test: `src/test/kotlin/com/realillust/auth/AuthCookieE2eTest.kt`

- [ ] **Step 1: Write the failing E2E test for refresh setting both cookies**

Create `src/test/kotlin/com/realillust/auth/AuthCookieE2eTest.kt` with this initial test class. This intentionally calls existing application services to create a valid session, then verifies the HTTP refresh endpoint returns both cookies.

```kotlin
package com.realillust.auth

import com.realillust.auth.application.AuthProperties
import com.realillust.auth.application.RefreshTokenGenerator
import com.realillust.auth.application.TokenProvider
import com.realillust.auth.domain.Session
import com.realillust.auth.application.SessionRepository
import com.realillust.support.AbstractE2eTest
import com.realillust.user.application.UserRepository
import com.realillust.user.domain.User
import io.kotest.matchers.shouldBe
import io.restassured.RestAssured.given
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import java.time.Instant

class AuthCookieE2eTest(
    private val userRepository: UserRepository,
    private val sessionRepository: SessionRepository,
    private val refreshTokenGenerator: RefreshTokenGenerator,
    private val tokenProvider: TokenProvider,
    private val authProperties: AuthProperties,
) : AbstractE2eTest() {

    @Test
    fun `refresh token을 회전하고 access token과 refresh token 쿠키를 설정한다`() {
        val user = userRepository.save(
            User(
                name = "Kim",
                email = "kim@example.com",
                emailVerified = true,
                image = null,
            ),
        )
        val rawRefreshToken = refreshTokenGenerator.generate()
        sessionRepository.save(
            Session(
                userId = user.id,
                token = refreshTokenGenerator.hash(rawRefreshToken),
                expiresAt = Instant.now().plus(authProperties.refreshToken.ttl),
                ipAddress = "127.0.0.1",
                userAgent = "test",
            ),
        )

        val response = given()
            .cookie(authProperties.refreshToken.cookie.name, rawRefreshToken)
            .post("/api/v1/auth/refresh")
            .then()
            .statusCode(HttpStatus.OK.value())
            .extract()

        val setCookieHeaders = response.headers().getValues(HttpHeaders.SET_COOKIE)
        setCookieHeaders.any { it.startsWith("access_token=") } shouldBe true
        setCookieHeaders.any { it.startsWith("refresh_token=") } shouldBe true
        setCookieHeaders.any { it.contains("HttpOnly") } shouldBe true
        setCookieHeaders.any { it.contains("SameSite=Lax") } shouldBe true
    }
}
```

- [ ] **Step 2: Run the test to verify it fails**

Run:

```bash
./gradlew test --tests com.realillust.auth.AuthCookieE2eTest
```

Expected: FAIL because refresh currently sets only `refresh_token`, and `AuthProperties` has no access-token cookie properties.

- [ ] **Step 3: Add access-token cookie properties**

Update `src/main/kotlin/com/realillust/auth/application/AuthProperties.kt` so `AccessTokenProperties` includes a cookie config. Reuse the same shape as refresh-token cookies to keep cookie construction simple.

```kotlin
data class AccessTokenProperties(
    val secret: String,
    val ttl: Duration,
    val cookie: CookieProperties,
)

data class CookieProperties(
    val name: String,
    val path: String,
    val domain: String?,
    val sameSite: String,
    val secure: Boolean,
    val httpOnly: Boolean,
)
```

Then change `RefreshTokenProperties` to reference the shared cookie type:

```kotlin
data class RefreshTokenProperties(
    val ttl: Duration,
    val hashSecret: String,
    val cookie: CookieProperties,
)
```

Final nesting should be:

```kotlin
@ConfigurationProperties(prefix = "auth")
data class AuthProperties(
    val accessToken: AccessTokenProperties,
    val refreshToken: RefreshTokenProperties,
    val google: GoogleProperties,
    val cors: CorsProperties,
) {
    data class AccessTokenProperties(
        val secret: String,
        val ttl: Duration,
        val cookie: CookieProperties,
    )

    data class RefreshTokenProperties(
        val ttl: Duration,
        val hashSecret: String,
        val cookie: CookieProperties,
    )

    data class CookieProperties(
        val name: String,
        val path: String,
        val domain: String?,
        val sameSite: String,
        val secure: Boolean,
        val httpOnly: Boolean,
    )

    data class GoogleProperties(
        val successRedirectUri: String,
        val failureRedirectUri: String,
    )

    data class CorsProperties(
        val allowedOrigins: List<String>,
        val allowedMethods: List<String>,
        val allowedHeaders: List<String>,
        val allowCredentials: Boolean,
        val pathPattern: String,
    )
}
```

- [ ] **Step 4: Add access-token cookie YAML**

In `src/main/resources/application.yml`, under `auth.access-token`, add:

```yaml
    cookie:
      name: access_token
      path: /
      domain:
      same-site: Lax
      secure: true
      http-only: true
```

In `src/main/resources/application-local.yml`, under `auth.access-token`, add:

```yaml
  access-token:
    cookie:
      domain: localhost
```

In `src/main/resources/application-prod.yml`, make the production cookie domains explicit:

```yaml
auth:
  access-token:
    cookie:
      domain: .realillust.com
  refresh-token:
    cookie:
      domain: .realillust.com
```

- [ ] **Step 5: Extend AuthCookieWriter**

Replace `AuthCookieWriter` with methods for both token cookies. Keep refresh behavior the same except cookie expiry must include the configured domain.

```kotlin
package com.realillust.auth.presentation

import com.realillust.auth.application.AuthProperties
import org.springframework.http.ResponseCookie
import org.springframework.stereotype.Component
import java.time.Duration

@Component
class AuthCookieWriter(
    private val authProperties: AuthProperties,
) {

    fun createAccessTokenCookie(accessToken: String): ResponseCookie {
        return createCookie(
            cookie = authProperties.accessToken.cookie,
            value = accessToken,
            maxAge = authProperties.accessToken.ttl,
        )
    }

    fun createRefreshTokenCookie(refreshToken: String): ResponseCookie {
        return createCookie(
            cookie = authProperties.refreshToken.cookie,
            value = refreshToken,
            maxAge = authProperties.refreshToken.ttl,
        )
    }

    fun createExpiredAccessTokenCookie(): ResponseCookie {
        return createCookie(
            cookie = authProperties.accessToken.cookie,
            value = "",
            maxAge = Duration.ZERO,
        )
    }

    fun createExpiredRefreshTokenCookie(): ResponseCookie {
        return createCookie(
            cookie = authProperties.refreshToken.cookie,
            value = "",
            maxAge = Duration.ZERO,
        )
    }

    private fun createCookie(
        cookie: AuthProperties.CookieProperties,
        value: String,
        maxAge: Duration,
    ): ResponseCookie {
        return ResponseCookie.from(cookie.name, value)
            .httpOnly(cookie.httpOnly)
            .secure(cookie.secure)
            .sameSite(cookie.sameSite)
            .domain(cookie.domain)
            .path(cookie.path)
            .maxAge(maxAge)
            .build()
    }
}
```

- [ ] **Step 6: Set both cookies from refresh**

In `AuthV1Controller.refresh`, add both cookies:

```kotlin
response.addHeader(
    HttpHeaders.SET_COOKIE,
    authCookieWriter.createAccessTokenCookie(result.accessToken).toString(),
)
response.addHeader(
    HttpHeaders.SET_COOKIE,
    authCookieWriter.createRefreshTokenCookie(result.refreshToken).toString(),
)
```

Remove the old single-cookie local variable.

- [ ] **Step 7: Run the E2E test**

Run:

```bash
./gradlew test --tests com.realillust.auth.AuthCookieE2eTest
```

Expected: PASS for `refresh token을 회전하고 access token과 refresh token 쿠키를 설정한다`.

- [ ] **Step 8: Commit Task 1**

```bash
git add src/main/kotlin/com/realillust/auth/application/AuthProperties.kt \
  src/main/resources/application.yml \
  src/main/resources/application-local.yml \
  src/main/resources/application-prod.yml \
  src/main/kotlin/com/realillust/auth/presentation/AuthCookieWriter.kt \
  src/main/kotlin/com/realillust/auth/presentation/AuthV1Controller.kt \
  src/test/kotlin/com/realillust/auth/AuthCookieE2eTest.kt
git commit -m "feat: issue access token cookie on refresh"
```

---

### Task 2: Authenticate Requests from the Access Token Cookie

**Files:**

- Create: `src/main/kotlin/com/realillust/common/presentation/security/CookieBearerTokenResolver.kt`
- Modify: `src/main/kotlin/com/realillust/common/presentation/security/SecurityConfig.kt`
- Test: `src/test/kotlin/com/realillust/common/presentation/security/HttpCookieOAuth2AuthorizationRequestRepositoryTest.kt`

- [ ] **Step 1: Add failing E2E tests for `/api/v1/users/me`**

Append these tests to `AuthCookieE2eTest`:

```kotlin
@Test
fun `access token 쿠키가 유효하면 현재 사용자를 조회한다`() {
    val user = userRepository.save(
        User(
            name = "Cookie User",
            email = "cookie-user@example.com",
            emailVerified = true,
            image = "https://example.com/me.png",
        ),
    )
    val accessToken = tokenProvider.issueAccessToken(user.id).token

    given()
        .cookie(authProperties.accessToken.cookie.name, accessToken)
        .get("/api/v1/users/me")
        .then()
        .statusCode(HttpStatus.OK.value())
}

@Test
fun `access token 쿠키가 없으면 인증 실패를 반환한다`() {
    given()
        .get("/api/v1/users/me")
        .then()
        .statusCode(HttpStatus.UNAUTHORIZED.value())
}
```

- [ ] **Step 2: Run the tests to verify the first one fails**

Run:

```bash
./gradlew test --tests com.realillust.auth.AuthCookieE2eTest
```

Expected: `access token 쿠키가 유효하면 현재 사용자를 조회한다` FAILS with 401 because Resource Server is not reading cookies yet. The missing-cookie test should pass.

- [ ] **Step 3: Create CookieBearerTokenResolver**

Create `src/main/kotlin/com/realillust/common/presentation/security/CookieBearerTokenResolver.kt`:

```kotlin
package com.realillust.common.presentation.security

import com.realillust.auth.application.AuthProperties
import jakarta.servlet.http.HttpServletRequest
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver
import org.springframework.stereotype.Component

@Component
class CookieBearerTokenResolver(
    private val authProperties: AuthProperties,
) : BearerTokenResolver {

    override fun resolve(request: HttpServletRequest): String? {
        return request.cookies
            ?.firstOrNull { it.name == authProperties.accessToken.cookie.name }
            ?.value
            ?.takeIf { it.isNotBlank() }
    }
}
```

- [ ] **Step 4: Wire resolver into SecurityConfig**

Add constructor dependency:

```kotlin
private val cookieBearerTokenResolver: CookieBearerTokenResolver,
```

Then update `oauth2ResourceServer`:

```kotlin
oauth2ResourceServer {
    bearerTokenResolver = cookieBearerTokenResolver
    jwt {
        jwtAuthenticationConverter = jwtAuthenticationConverter()
    }
    authenticationEntryPoint = this@SecurityConfig.authenticationEntryPoint
    accessDeniedHandler = this@SecurityConfig.accessDeniedHandler
}
```

Keep CSRF disabled.

- [ ] **Step 5: Run the E2E tests**

Run:

```bash
./gradlew test --tests com.realillust.auth.AuthCookieE2eTest
```

Expected: PASS for refresh and `/api/v1/users/me` cookie-auth tests.

- [ ] **Step 6: Commit Task 2**

```bash
git add src/main/kotlin/com/realillust/common/presentation/security/CookieBearerTokenResolver.kt \
  src/main/kotlin/com/realillust/common/presentation/security/SecurityConfig.kt \
  src/test/kotlin/com/realillust/auth/AuthCookieE2eTest.kt
git commit -m "feat: authenticate access token cookie"
```

---

### Task 3: Set Both Cookies on OAuth2 Success and Preserve Return Path

**Files:**

- Modify: `src/main/kotlin/com/realillust/common/presentation/security/OAuth2AuthenticationSuccessHandler.kt`
- Modify: `src/main/kotlin/com/realillust/common/presentation/security/OAuth2AuthenticationFailureHandler.kt`
- Modify: `src/main/kotlin/com/realillust/common/presentation/security/HttpCookieOAuth2AuthorizationRequestRepository.kt`
- Test: `src/test/kotlin/com/realillust/common/presentation/security/HttpCookieOAuth2AuthorizationRequestRepositoryTest.kt`

- [ ] **Step 1: Add a focused failing test for safe return path validation**

Create `src/test/kotlin/com/realillust/common/presentation/security/HttpCookieOAuth2AuthorizationRequestRepositoryTest.kt`. This is a narrow unit test because return path validation is pure string behavior and does not need a full OAuth browser round trip.

The implementation step will add this public method to the repository:

```kotlin
fun normalizeReturnTo(rawReturnTo: String?): String {
    if (rawReturnTo.isNullOrBlank()) return "/"
    if (!rawReturnTo.startsWith("/")) return "/"
    if (rawReturnTo.startsWith("//")) return "/"
    if (rawReturnTo.contains("\\") || rawReturnTo.contains("\u0000")) return "/"
    return rawReturnTo
}
```

Use this test:

```kotlin
package com.realillust.common.presentation.security

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tools.jackson.module.kotlin.jacksonObjectMapper

class HttpCookieOAuth2AuthorizationRequestRepositoryTest {

    private val repository = HttpCookieOAuth2AuthorizationRequestRepository(jacksonObjectMapper())

    @Test
    fun `return path는 내부 경로만 허용한다`() {
        repository.normalizeReturnTo("/editor/123?tab=a") shouldBe "/editor/123?tab=a"
        repository.normalizeReturnTo(null) shouldBe "/"
        repository.normalizeReturnTo("") shouldBe "/"
        repository.normalizeReturnTo("https://evil.example") shouldBe "/"
        repository.normalizeReturnTo("//evil.example") shouldBe "/"
        repository.normalizeReturnTo("javascript:alert(1)") shouldBe "/"
    }
}
```

- [ ] **Step 2: Run the focused test to verify it fails**

Run:

```bash
./gradlew test --tests com.realillust.common.presentation.security.HttpCookieOAuth2AuthorizationRequestRepositoryTest
```

Expected: FAIL because `normalizeReturnTo` does not exist.

- [ ] **Step 3: Add return path constants and normalization**

In `HttpCookieOAuth2AuthorizationRequestRepository`, add:

```kotlin
companion object {
    const val OAUTH2_AUTHORIZATION_REQUEST_COOKIE_NAME = "oauth2_auth_request"
    const val OAUTH2_RETURN_TO_COOKIE_NAME = "oauth2_return_to"
    private const val COOKIE_EXPIRE_SECONDS = 180
}

fun normalizeReturnTo(rawReturnTo: String?): String {
    if (rawReturnTo.isNullOrBlank()) return "/"
    if (!rawReturnTo.startsWith("/")) return "/"
    if (rawReturnTo.startsWith("//")) return "/"
    if (rawReturnTo.contains("\\") || rawReturnTo.contains("\u0000")) return "/"
    return rawReturnTo
}
```

In `saveAuthorizationRequest`, after saving the authorization request cookie, save the normalized return path:

```kotlin
val returnTo = normalizeReturnTo(request.getParameter("returnTo"))
val returnCookie = Cookie(OAUTH2_RETURN_TO_COOKIE_NAME, returnTo).apply {
    path = "/"
    isHttpOnly = true
    maxAge = COOKIE_EXPIRE_SECONDS
    secure = request.isSecure
}
response.addCookie(returnCookie)
```

In `removeAuthorizationRequest`, delete both cookies:

```kotlin
deleteCookie(request, response, OAUTH2_AUTHORIZATION_REQUEST_COOKIE_NAME)
deleteCookie(request, response, OAUTH2_RETURN_TO_COOKIE_NAME)
```

Add a lookup method:

```kotlin
fun loadReturnTo(request: HttpServletRequest): String {
    val rawReturnTo = request.cookies
        ?.firstOrNull { it.name == OAUTH2_RETURN_TO_COOKIE_NAME }
        ?.value
    return normalizeReturnTo(rawReturnTo)
}
```

- [ ] **Step 4: Update OAuth2 success handler to set both cookies**

In `OAuth2AuthenticationSuccessHandler.onAuthenticationSuccess`, replace the single refresh cookie with:

```kotlin
response.addHeader(
    HttpHeaders.SET_COOKIE,
    authCookieWriter.createAccessTokenCookie(result.accessToken).toString(),
)
response.addHeader(
    HttpHeaders.SET_COOKIE,
    authCookieWriter.createRefreshTokenCookie(result.refreshToken).toString(),
)
```

Then compute callback redirect:

```kotlin
val returnTo = cookieAuthorizationRequestRepository.loadReturnTo(request)
val redirectUri = UriComponentsBuilder
    .fromUriString(authProperties.google.successRedirectUri)
    .path("/auth/callback")
    .queryParam("returnTo", returnTo)
    .build()
    .toUriString()

redirectStrategy.sendRedirect(request, response, redirectUri)
```

Add imports:

```kotlin
import org.springframework.web.util.UriComponentsBuilder
```

The current `authProperties.google.successRedirectUri` should represent the frontend base URL, for example `http://localhost:3000` or `https://realillust.com`.

- [ ] **Step 5: Update failure handler to clear temporary cookies**

Inject `HttpCookieOAuth2AuthorizationRequestRepository` into `OAuth2AuthenticationFailureHandler`, then clear temporary OAuth2 cookies before redirecting. Keep the existing failure redirect URI.

Use this shape:

```kotlin
class OAuth2AuthenticationFailureHandler(
    private val authProperties: AuthProperties,
    private val cookieAuthorizationRequestRepository: HttpCookieOAuth2AuthorizationRequestRepository,
) : SimpleUrlAuthenticationFailureHandler() {

    override fun onAuthenticationFailure(
        request: HttpServletRequest,
        response: HttpServletResponse,
        exception: AuthenticationException,
    ) {
        log.warn(
            "OAuth2 authentication failed. uri={}, error={}",
            request.requestURI,
            exception.message,
            exception,
        )
cookieAuthorizationRequestRepository.removeAuthorizationRequest(request, response)
redirectStrategy.sendRedirect(request, response, authProperties.google.failureRedirectUri)
    }
}
```

- [ ] **Step 6: Run focused and auth E2E tests**

Run:

```bash
./gradlew test --tests com.realillust.common.presentation.security.HttpCookieOAuth2AuthorizationRequestRepositoryTest \
  --tests com.realillust.auth.AuthCookieE2eTest
```

Expected: PASS.

- [ ] **Step 7: Commit Task 3**

```bash
git add src/main/kotlin/com/realillust/common/presentation/security/OAuth2AuthenticationSuccessHandler.kt \
  src/main/kotlin/com/realillust/common/presentation/security/OAuth2AuthenticationFailureHandler.kt \
  src/main/kotlin/com/realillust/common/presentation/security/HttpCookieOAuth2AuthorizationRequestRepository.kt \
  src/test/kotlin/com/realillust/common/presentation/security/HttpCookieOAuth2AuthorizationRequestRepositoryTest.kt \
  src/test/kotlin/com/realillust/auth/AuthCookieE2eTest.kt
git commit -m "feat: preserve oauth return path"
```

---

### Task 4: Expire Both Cookies on Logout and Cover Refresh Failures

**Files:**

- Modify: `src/main/kotlin/com/realillust/auth/presentation/AuthV1Controller.kt`
- Test: `src/test/kotlin/com/realillust/auth/AuthCookieE2eTest.kt`

- [ ] **Step 1: Add failing E2E tests for logout and missing refresh**

Append:

```kotlin
@Test
fun `logout은 session을 폐기하고 access token과 refresh token 쿠키를 만료한다`() {
    val user = userRepository.save(
        User(
            name = "Logout User",
            email = "logout@example.com",
            emailVerified = true,
            image = null,
        ),
    )
    val rawRefreshToken = refreshTokenGenerator.generate()
    sessionRepository.save(
        Session(
            userId = user.id,
            token = refreshTokenGenerator.hash(rawRefreshToken),
            expiresAt = Instant.now().plus(authProperties.refreshToken.ttl),
            ipAddress = "127.0.0.1",
            userAgent = "test",
        ),
    )

    val response = given()
        .cookie(authProperties.refreshToken.cookie.name, rawRefreshToken)
        .post("/api/v1/auth/logout")
        .then()
        .statusCode(HttpStatus.OK.value())
        .extract()

    val setCookieHeaders = response.headers().getValues(HttpHeaders.SET_COOKIE)
    setCookieHeaders.any { it.startsWith("access_token=") && (it.contains("Max-Age=0") || it.contains("max-age=0")) } shouldBe true
    setCookieHeaders.any { it.startsWith("refresh_token=") && (it.contains("Max-Age=0") || it.contains("max-age=0")) } shouldBe true
}

@Test
fun `refresh token이 없으면 인증 실패를 반환한다`() {
    given()
        .post("/api/v1/auth/refresh")
        .then()
        .statusCode(HttpStatus.UNAUTHORIZED.value())
}
```

- [ ] **Step 2: Run tests to verify logout cookie assertion fails**

Run:

```bash
./gradlew test --tests com.realillust.auth.AuthCookieE2eTest
```

Expected: logout test FAILS because logout currently expires only `refresh_token`.

- [ ] **Step 3: Expire both cookies in logout**

In `AuthV1Controller.logout`, replace the single expired refresh cookie with:

```kotlin
response.addHeader(
    HttpHeaders.SET_COOKIE,
    authCookieWriter.createExpiredAccessTokenCookie().toString(),
)
response.addHeader(
    HttpHeaders.SET_COOKIE,
    authCookieWriter.createExpiredRefreshTokenCookie().toString(),
)
```

Keep `authService.logout(command)` before cookie deletion.

- [ ] **Step 4: Run tests**

Run:

```bash
./gradlew test --tests com.realillust.auth.AuthCookieE2eTest
```

Expected: PASS.

- [ ] **Step 5: Commit Task 4**

```bash
git add src/main/kotlin/com/realillust/auth/presentation/AuthV1Controller.kt \
  src/test/kotlin/com/realillust/auth/AuthCookieE2eTest.kt
git commit -m "feat: clear auth cookies on logout"
```

---

### Task 5: Final Verification and Frontend Handoff Notes

**Files:**

- No backend source files are modified in this task.
- No frontend code is in this repository.

- [ ] **Step 1: Run full backend tests**

Run:

```bash
./gradlew test
```

Expected: BUILD SUCCESS.

- [ ] **Step 2: Run build**

Run:

```bash
./gradlew build
```

Expected: BUILD SUCCESS.

- [ ] **Step 3: Manually verify final changed behavior list**

Check these conditions from test output or a local run:

```text
POST /api/v1/auth/refresh sets access_token and refresh_token cookies.
POST /api/v1/auth/logout expires access_token and refresh_token cookies.
GET /api/v1/users/me authenticates with access_token cookie.
GET /api/v1/users/me returns 401 without access_token cookie.
OAuth2 success handler sets both cookies.
OAuth2 success redirect points to /auth/callback with a safe returnTo path.
CSRF remains disabled.
Authorization header support was not added.
```

- [ ] **Step 4: Prepare frontend handoff summary**

Include this summary in the final implementation response:

```text
Frontend integration contract:
- Login by browser navigation to /api/v1/auth/oauth2/authorize/google?returnTo=<internal-path>.
- Use /auth/callback to call GET /api/v1/users/me with credentials include, then navigate to returnTo.
- Use credentials: "include" for all API calls.
- On normal API 401, call POST /api/v1/auth/refresh once, then retry the original request once.
- Share one refreshPromise across concurrent 401s because refresh token rotation is enabled.
- If refresh fails or the retried request still returns 401, clear user cache and go to login.
- Do not run refresh retry logic for refresh, logout, OAuth callback, or public requests.
```

## Self-Review

Spec coverage:

- Access/refresh HttpOnly cookies: Task 1, Task 3, Task 4.
- Cookie-based JWT auth through Spring Security Resource Server: Task 2.
- `/api/v1/users/me` as canonical current-user endpoint: Task 2.
- Refresh rotation retained: Task 1 and Task 4 tests exercise existing service behavior.
- Return path handling: Task 3.
- CSRF disabled for MVP: preserved in Task 2 and final checklist.
- Frontend contract: Task 5.
- Focused E2E only: Tasks 1, 2, and 4 use E2E; Task 3 allows a narrow unit test only for pure return-path normalization.

Placeholder scan:

- No `TBD` or open-ended implementation placeholders are intentionally left.
- `application-prod.yml` exists and Task 1 gives the exact production cookie-domain YAML.

Type consistency:

- `AuthProperties.CookieProperties` is shared by `accessToken.cookie` and `refreshToken.cookie`.
- `AuthCookieWriter` method names used by controllers and handlers are defined in Task 1.
- `CookieBearerTokenResolver` uses `authProperties.accessToken.cookie.name`, matching Task 1.
