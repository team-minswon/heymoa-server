# Google Auth Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Implement Google login for `realillust-server` using Google ID token verification, JWT access tokens, opaque HttpOnly refresh tokens, and refresh-token rotation.

**Architecture:** Next.js obtains a Google ID token and sends it to Spring. Spring verifies the Google token, persists `users/accounts/sessions`, returns a short-lived JWT access token in the response body, and sets an opaque refresh token as an HttpOnly cookie. Spring Security validates access tokens for protected APIs while application services own login, refresh, logout, and session rotation policy.

**Tech Stack:** Kotlin 2.3, Spring Boot 4.1, Spring MVC, Spring Security, Spring Data JPA, Flyway, JJWT 0.13, Google API Client 2.9, H2/MySQL, RestAssured, Spring Security Test.

**User Constraint:** Do not commit implementation changes unless explicitly asked later.

---

## Current Implementation Snapshot

Already present:

- `src/main/kotlin/com/realillust/auth/presentation/AuthV1Controller.kt`
  - Contains empty `POST /api/v1/auth/google`, `/refresh`, `/logout` handlers.
- `src/main/kotlin/com/realillust/auth/application/AuthService.kt`
  - Empty service.
- `src/main/kotlin/com/realillust/user/domain/User.kt`
  - Entity with only `id`.
- `src/main/kotlin/com/realillust/common/presentation/security/SecurityConfig.kt`
  - Existing untracked user change. Inspect and preserve it before editing.
- `build.gradle.kts`
  - Already includes Spring Security, JJWT, and Google API Client dependencies.
- `docs/superpowers/specs/2026-06-18-google-auth-design.md`
  - Approved auth design.

Important existing constraints:

- `V1__init.sql` is empty.
- `application.yaml` is empty.
- `GlobalExceptionHandler` currently logs exceptions but does not return `AppResponse`.
- Existing repository pattern is application interface + infra implementation + Spring Data JPA repository.

## File Structure To Create Or Modify

### Configuration and Security

- Modify: `src/main/kotlin/com/realillust/common/presentation/security/SecurityConfig.kt`
  - Define `SecurityFilterChain`, CORS, stateless security, public/protected endpoint rules, JWT filter wiring.
- Create: `src/main/kotlin/com/realillust/auth/application/AuthProperties.kt`
  - `@ConfigurationProperties(prefix = "realillust.auth")`.
  - Uses `Duration` for token TTL values.
- Modify: `src/main/kotlin/com/realillust/Application.kt`
  - Enable configuration properties if not using component scanning registration.
- Create: `src/main/kotlin/com/realillust/common/presentation/security/JwtAuthenticationFilter.kt`
  - Parses Bearer access token and populates `SecurityContext`.
- Create: `src/main/kotlin/com/realillust/common/presentation/security/UserPrincipal.kt`
  - Authenticated principal containing `userId`.
- Create: `src/main/kotlin/com/realillust/common/presentation/security/RestAuthenticationEntryPoint.kt`
  - Writes JSON `AppResponse.error(UNAUTHORIZED)`.
- Create: `src/main/kotlin/com/realillust/common/presentation/security/RestAccessDeniedHandler.kt`
  - Writes JSON `AppResponse.error(FORBIDDEN)`.

### Auth Domain

- Create: `src/main/kotlin/com/realillust/auth/domain/Account.kt`
  - OAuth account link.
- Create: `src/main/kotlin/com/realillust/auth/domain/AccountProvider.kt`
  - `GOOGLE`.
- Create: `src/main/kotlin/com/realillust/auth/domain/AccountType.kt`
  - `OAUTH`.
- Create: `src/main/kotlin/com/realillust/auth/domain/Session.kt`
  - Opaque refresh token session row.

### User Domain

- Modify: `src/main/kotlin/com/realillust/user/domain/User.kt`
  - Add `name`, `email`, `emailVerifiedAt`, `profileImageUrl`.

### Application Ports and Services

- Create: `src/main/kotlin/com/realillust/auth/application/TokenProvider.kt`
  - Application port for access token issuing/parsing.
- Create: `src/main/kotlin/com/realillust/auth/application/RefreshTokenGenerator.kt`
  - Opaque token generator and SHA-256 hash helper.
- Create: `src/main/kotlin/com/realillust/auth/application/GoogleTokenVerifier.kt`
  - Application port for Google token verification.
- Create: `src/main/kotlin/com/realillust/auth/application/GoogleUserInfo.kt`
  - Verified Google user payload.
- Create: `src/main/kotlin/com/realillust/auth/application/AccountRepository.kt`
  - Account lookup/save port.
- Create: `src/main/kotlin/com/realillust/auth/application/SessionRepository.kt`
  - Session lookup/save port.
- Modify: `src/main/kotlin/com/realillust/auth/application/AuthService.kt`
  - Implement Google login, refresh, logout.
- Modify: `src/main/kotlin/com/realillust/user/application/UserRepository.kt`
  - Add save/find methods needed by auth.

### Infrastructure

- Create: `src/main/kotlin/com/realillust/auth/infra/google/GoogleTokenVerifierImpl.kt`
  - Uses `GoogleIdTokenVerifier`.
- Create: `src/main/kotlin/com/realillust/auth/infra/jwt/JwtTokenProvider.kt`
  - Uses JJWT for access token issue/parse.
- Create: `src/main/kotlin/com/realillust/auth/infra/persistence/AccountJpaRepository.kt`
- Create: `src/main/kotlin/com/realillust/auth/infra/persistence/AccountRepositoryImpl.kt`
- Create: `src/main/kotlin/com/realillust/auth/infra/persistence/SessionJpaRepository.kt`
- Create: `src/main/kotlin/com/realillust/auth/infra/persistence/SessionRepositoryImpl.kt`
- Modify: `src/main/kotlin/com/realillust/user/infra/persistence/UserJpaRepository.kt`
- Modify: `src/main/kotlin/com/realillust/user/infra/persistence/UserRepositoryImpl.kt`

### Presentation

- Modify: `src/main/kotlin/com/realillust/auth/presentation/AuthV1Controller.kt`
  - Add request/response DTOs, cookie handling, status codes.
- Create: `src/main/kotlin/com/realillust/auth/presentation/AuthCookieWriter.kt`
  - Centralizes refresh token cookie and clearing cookie.
- Modify: `src/main/kotlin/com/realillust/user/presentation/UserV1Controller.kt`
  - Add `GET /api/v1/users/me`.

### Error Handling

- Modify: `src/main/kotlin/com/realillust/common/presentation/response/AppErrorType.kt`
  - Add auth-specific error types.
- Modify: `src/main/kotlin/com/realillust/common/presentation/GlobalExceptionHandler.kt`
  - Return `ResponseEntity<AppResponse<Unit>>` for known exceptions.
- Create: `src/main/kotlin/com/realillust/auth/domain/AuthException.kt`
  - Typed auth exception wrapping `AppErrorType`.

### Database

- Modify: `src/main/resources/db/migration/V1__init.sql`
  - Create `users`, `accounts`, `sessions`.

### Testing Notes

Do not write test code as part of this implementation pass. Each task includes a "How to test later" section that documents the cases the user can implement manually later.

---

## Task 1: Configuration Properties

**Files:**

- Create: `src/main/kotlin/com/realillust/auth/application/AuthProperties.kt`
- Modify: `src/main/resources/application.yaml`
- Modify: `src/main/kotlin/com/realillust/Application.kt`

- [ ] **Step 1: Implement `AuthProperties`**

Create:

```kotlin
package com.realillust.auth.application

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties(prefix = "realillust.auth")
data class AuthProperties(
    val accessToken: AccessTokenProperties,
    val refreshToken: RefreshTokenProperties,
    val google: GoogleProperties,
    val cors: CorsProperties,
) {
    data class AccessTokenProperties(
        val secret: String,
        val ttl: Duration,
    )

    data class RefreshTokenProperties(
        val ttl: Duration,
        val cookieName: String,
        val cookiePath: String,
        val sameSite: String,
        val secure: Boolean,
    )

    data class GoogleProperties(
        val clientId: String,
    )

    data class CorsProperties(
        val allowedOrigins: List<String>,
    )
}
```

- [ ] **Step 2: Register configuration properties**

In `Application.kt`, add `@ConfigurationPropertiesScan`.

- [ ] **Step 3: Add local configuration defaults**

In `application.yaml`, add non-secret development defaults. Use environment variables for secrets:

```yaml
realillust:
  auth:
    access-token:
      secret: ${REALILLUST_AUTH_ACCESS_TOKEN_SECRET:dev-secret-dev-secret-dev-secret-dev-secret}
      ttl: 30m
    refresh-token:
      ttl: 30d
      cookie-name: refresh_token
      cookie-path: /api/v1/auth
      same-site: Lax
      secure: false
    google:
      client-id: ${REALILLUST_AUTH_GOOGLE_CLIENT_ID:dev-google-client-id}
    cors:
      allowed-origins:
        - http://localhost:3000
```

- [ ] **Step 4: How to test later**

When writing tests later, verify:

- `realillust.auth.access-token.ttl=30m` binds to `Duration.ofMinutes(30)`.
- `realillust.auth.refresh-token.ttl=30d` binds to `Duration.ofDays(30)`.
- `cookie-name`, `cookie-path`, `same-site`, `secure`, `google.client-id`, and `cors.allowed-origins` bind correctly.
- missing required secrets fail clearly in non-local profiles.

---

## Task 2: User, Account, Session Domain And Persistence

**Files:**

- Modify: `src/main/kotlin/com/realillust/user/domain/User.kt`
- Create: `src/main/kotlin/com/realillust/auth/domain/Account.kt`
- Create: `src/main/kotlin/com/realillust/auth/domain/AccountProvider.kt`
- Create: `src/main/kotlin/com/realillust/auth/domain/AccountType.kt`
- Create: `src/main/kotlin/com/realillust/auth/domain/Session.kt`
- Modify: `src/main/resources/db/migration/V1__init.sql`

- [ ] **Step 1: Implement `User`**

`User` should extend `AuditableEntity` and include:

```kotlin
name: String?
email: String?
emailVerifiedAt: Instant?
profileImageUrl: String?
```

- [ ] **Step 2: Implement `Account`**

Fields:

```kotlin
id: Long
user: User
type: AccountType
provider: AccountProvider
providerAccountId: String
email: String?
```

Add unique constraint on `provider, provider_account_id`.

- [ ] **Step 3: Implement `Session`**

Fields:

```kotlin
id: Long
sessionFamilyId: String
user: User
refreshTokenHash: String
expiresAt: Instant
revokedAt: Instant?
rotatedAt: Instant?
userAgent: String?
```

Domain methods:

```kotlin
fun isActive(now: Instant): Boolean
fun rotate(now: Instant)
fun revoke(now: Instant)
```

- [ ] **Step 4: Implement Flyway tables**

`V1__init.sql` should create:

- `users`
- `accounts`
- `sessions`

Use MySQL-compatible column names:

```sql
profile_image_url
email_verified_at
session_family_id
refresh_token_hash
expires_at
revoked_at
rotated_at
user_agent
```

- [ ] **Step 5: How to test later**

When writing tests later, verify:

- a `User`, Google `Account`, and `Session` persist successfully.
- account lookup by `provider` + `providerAccountId` returns the expected account.
- session lookup by `refreshTokenHash` returns the expected session.
- `Session.isActive(now)` returns false for expired, revoked, or rotated rows.
- Flyway migration works on H2 for tests and remains MySQL-compatible.

---

## Task 3: Repository Ports And Implementations

**Files:**

- Modify: `src/main/kotlin/com/realillust/user/application/UserRepository.kt`
- Modify: `src/main/kotlin/com/realillust/user/infra/persistence/UserJpaRepository.kt`
- Modify: `src/main/kotlin/com/realillust/user/infra/persistence/UserRepositoryImpl.kt`
- Create: `src/main/kotlin/com/realillust/auth/application/AccountRepository.kt`
- Create: `src/main/kotlin/com/realillust/auth/application/SessionRepository.kt`
- Create: `src/main/kotlin/com/realillust/auth/infra/persistence/AccountJpaRepository.kt`
- Create: `src/main/kotlin/com/realillust/auth/infra/persistence/AccountRepositoryImpl.kt`
- Create: `src/main/kotlin/com/realillust/auth/infra/persistence/SessionJpaRepository.kt`
- Create: `src/main/kotlin/com/realillust/auth/infra/persistence/SessionRepositoryImpl.kt`

- [ ] **Step 1: Add application repository methods**

Define ports with only methods AuthService needs:

```kotlin
interface UserRepository {
    fun save(user: User): User
    fun findById(id: Long): User?
}

interface AccountRepository {
    fun save(account: Account): Account
    fun findByProviderAndProviderAccountId(
        provider: AccountProvider,
        providerAccountId: String,
    ): Account?
}

interface SessionRepository {
    fun save(session: Session): Session
    fun findByRefreshTokenHash(refreshTokenHash: String): Session?
    fun findActiveBySessionFamilyId(sessionFamilyId: String, now: Instant): List<Session>
}
```

- [ ] **Step 2: Implement JPA repositories and adapters**

Use existing pattern:

```text
application interface
infra persistence adapter with @Repository
Spring Data JPA repository underneath
```

- [ ] **Step 3: How to test later**

When writing tests later, verify:

- `UserRepository.save(user)` returns a persisted user.
- `AccountRepository.findByProviderAndProviderAccountId(GOOGLE, "google-sub")` returns the expected account.
- `SessionRepository.findByRefreshTokenHash(hash)` returns the expected session.
- `SessionRepository.findActiveBySessionFamilyId(familyId, now)` excludes rotated, revoked, and expired sessions.

---

## Task 4: TokenProvider And JJWT Implementation

**Files:**

- Create: `src/main/kotlin/com/realillust/auth/application/TokenProvider.kt`
- Create: `src/main/kotlin/com/realillust/auth/application/AccessTokenClaims.kt`
- Create: `src/main/kotlin/com/realillust/auth/infra/jwt/JwtTokenProvider.kt`

- [ ] **Step 1: Define application port**

Use result types instead of throwing from normal parse failure:

```kotlin
interface TokenProvider {
    fun issueAccessToken(userId: Long): IssuedAccessToken
    fun parseAccessToken(token: String): AccessTokenParseResult
}
```

Define:

```kotlin
data class IssuedAccessToken(
    val token: String,
    val expiresInSeconds: Long,
)

sealed interface AccessTokenParseResult {
    data class Valid(val claims: AccessTokenClaims) : AccessTokenParseResult
    data object Expired : AccessTokenParseResult
    data object Invalid : AccessTokenParseResult
}

data class AccessTokenClaims(
    val userId: Long,
)
```

- [ ] **Step 2: Implement `JwtTokenProvider`**

Use:

- subject = `userId.toString()`
- claim `typ = "access"`
- issued at = now
- expiration = now + `authProperties.accessToken.ttl`

Use a `Clock` bean or constructor default so expiry behavior can be tested deterministically later.

- [ ] **Step 3: How to test later**

When writing tests later, verify:

- issued token parses to `userId`.
- issued token has `typ=access`.
- expired token returns `AccessTokenParseResult.Expired`.
- malformed token returns `AccessTokenParseResult.Invalid`.
- `expiresInSeconds` matches `AuthProperties.accessToken.ttl`.

---

## Task 5: Refresh Token Generator

**Files:**

- Create: `src/main/kotlin/com/realillust/auth/application/RefreshTokenGenerator.kt`

- [ ] **Step 1: Implement generator**

Use `SecureRandom` and URL-safe Base64 without padding.

Expose:

```kotlin
class RefreshTokenGenerator {
    fun generate(): String
    fun hash(rawToken: String): String
}
```

Hash with SHA-256 and hex encoding.

- [ ] **Step 2: How to test later**

When writing tests later, verify:

- generated token is non-empty and URL-safe.
- two generated tokens differ.
- hash is deterministic.
- hash does not equal raw token.

---

## Task 6: Google Token Verifier Port And Infra Adapter

**Files:**

- Create: `src/main/kotlin/com/realillust/auth/application/GoogleTokenVerifier.kt`
- Create: `src/main/kotlin/com/realillust/auth/application/GoogleUserInfo.kt`
- Create: `src/main/kotlin/com/realillust/auth/infra/google/GoogleTokenVerifierImpl.kt`

- [ ] **Step 1: Define application port**

```kotlin
interface GoogleTokenVerifier {
    fun verify(idToken: String): GoogleUserInfo
}

data class GoogleUserInfo(
    val providerAccountId: String,
    val email: String?,
    val emailVerified: Boolean,
    val name: String?,
    val profileImageUrl: String?,
)
```

- [ ] **Step 2: Implement Google adapter**

Use `GoogleIdTokenVerifier` with:

- `NetHttpTransport`
- `GsonFactory.getDefaultInstance()`
- audience = `authProperties.google.clientId`

Reject:

- invalid token
- unverified email when email exists and `emailVerified != true`

- [ ] **Step 3: How to test later**

When writing tests later:

- avoid network calls in `AuthService` tests by using a fake `GoogleTokenVerifier`.
- verify the adapter is constructed with the configured Google client ID as audience.
- verify invalid tokens are rejected.
- verify unverified email is rejected when email exists and `emailVerified != true`.

---

## Task 7: AuthService Login, Refresh, Logout

**Files:**

- Modify: `src/main/kotlin/com/realillust/auth/application/AuthService.kt`
- Create: `src/main/kotlin/com/realillust/auth/application/AuthCommands.kt`
- Create: `src/main/kotlin/com/realillust/auth/application/AuthResults.kt`
- Create: `src/main/kotlin/com/realillust/auth/domain/AuthException.kt`
- Modify: `src/main/kotlin/com/realillust/common/presentation/response/AppErrorType.kt`

- [ ] **Step 1: Add auth error types**

Add to `AppErrorType`:

```kotlin
ACCESS_TOKEN_EXPIRED(HttpStatus.UNAUTHORIZED, "Access token has expired."),
INVALID_ACCESS_TOKEN(HttpStatus.UNAUTHORIZED, "Invalid access token."),
REFRESH_TOKEN_MISSING(HttpStatus.UNAUTHORIZED, "Refresh token is missing."),
REFRESH_TOKEN_EXPIRED(HttpStatus.UNAUTHORIZED, "Refresh token has expired."),
REFRESH_TOKEN_REVOKED(HttpStatus.UNAUTHORIZED, "Refresh token has been revoked."),
REFRESH_TOKEN_REUSED(HttpStatus.UNAUTHORIZED, "Refresh token has already been used."),
INVALID_GOOGLE_TOKEN(HttpStatus.UNAUTHORIZED, "Invalid Google token."),
```

- [ ] **Step 2: Implement login command/result**

Inputs:

```kotlin
data class GoogleLoginCommand(
    val idToken: String,
    val userAgent: String?,
)
```

Result:

```kotlin
data class LoginResult(
    val accessToken: String,
    val accessTokenExpiresInSeconds: Long,
    val refreshToken: String,
    val refreshTokenMaxAgeSeconds: Long,
    val user: AuthenticatedUserResult,
)
```

- [ ] **Step 3: Implement refresh command/result**

Inputs:

```kotlin
data class RefreshCommand(
    val refreshToken: String?,
    val userAgent: String?,
)
```

Result:

```kotlin
data class RefreshResult(
    val accessToken: String,
    val accessTokenExpiresInSeconds: Long,
    val refreshToken: String,
    val refreshTokenMaxAgeSeconds: Long,
)
```

- [ ] **Step 4: Implement logout**

Input:

```kotlin
data class LogoutCommand(
    val refreshToken: String?,
)
```

Behavior:

- no cookie: no-op success
- known active token: revoke session
- unknown token: no-op success

- [ ] **Step 5: How to test later**

When writing tests later, cover:

- Google login creates new user/account/session.
- Google login reuses existing account/user.
- Refresh with active token rotates old session and creates a new session in the same `sessionFamilyId`.
- Refresh with missing token returns `REFRESH_TOKEN_MISSING`.
- Refresh with unknown token returns `REFRESH_TOKEN_MISSING` or `UNAUTHORIZED`, depending on final exception policy.
- Refresh with expired session returns `REFRESH_TOKEN_EXPIRED`.
- Refresh with rotated session returns `REFRESH_TOKEN_REUSED` and revokes active sessions in the same family.
- Logout revokes the current session.
- Logout without a cookie is a no-op success.

---

## Task 8: HTTP Controller And Cookie Writer

**Files:**

- Modify: `src/main/kotlin/com/realillust/auth/presentation/AuthV1Controller.kt`
- Create: `src/main/kotlin/com/realillust/auth/presentation/AuthCookieWriter.kt`
- Create: `src/main/kotlin/com/realillust/auth/presentation/AuthDtos.kt`

- [ ] **Step 1: Implement DTOs**

Requests:

```kotlin
data class GoogleLoginRequest(
    val idToken: String,
)
```

Responses:

```kotlin
data class AuthTokenResponse(
    val accessToken: String,
    val tokenType: String = "Bearer",
    val expiresIn: Long,
    val user: AuthUserResponse? = null,
)

data class AuthUserResponse(
    val id: Long,
    val email: String?,
    val name: String?,
    val profileImageUrl: String?,
)
```

- [ ] **Step 2: Implement cookie writer**

Use `ResponseCookie`:

```kotlin
ResponseCookie.from(cookieName, refreshToken)
    .httpOnly(true)
    .secure(properties.refreshToken.secure)
    .sameSite(properties.refreshToken.sameSite)
    .path(properties.refreshToken.cookiePath)
    .maxAge(properties.refreshToken.ttl)
    .build()
```

Clear cookie with `maxAge(Duration.ZERO)`.

- [ ] **Step 3: Implement controller**

Endpoints:

```text
POST /api/v1/auth/google
POST /api/v1/auth/refresh
POST /api/v1/auth/logout
```

Read `User-Agent` header for session metadata.

- [ ] **Step 4: How to test later**

When writing tests later, verify:

- `POST /api/v1/auth/google` returns `AppResponse<AuthTokenResponse>`.
- response has `Set-Cookie: refresh_token=...; HttpOnly`.
- cookie includes configured `Path`, `SameSite`, `Secure`, and `Max-Age`.
- `POST /api/v1/auth/refresh` reads cookie and returns a new access token.
- refresh failure clears cookie.
- `POST /api/v1/auth/logout` clears cookie and returns the chosen success response.

---

## Task 9: Spring Security Access Token Authentication

**Files:**

- Modify: `src/main/kotlin/com/realillust/common/presentation/security/SecurityConfig.kt`
- Create: `src/main/kotlin/com/realillust/common/presentation/security/JwtAuthenticationFilter.kt`
- Create: `src/main/kotlin/com/realillust/common/presentation/security/UserPrincipal.kt`
- Create: `src/main/kotlin/com/realillust/common/presentation/security/RestAuthenticationEntryPoint.kt`
- Create: `src/main/kotlin/com/realillust/common/presentation/security/RestAccessDeniedHandler.kt`

- [ ] **Step 1: Inspect existing untracked `SecurityConfig.kt`**

Before editing, read:

```bash
sed -n '1,220p' src/main/kotlin/com/realillust/common/presentation/security/SecurityConfig.kt
```

Preserve any user-created configuration that does not conflict with this plan.

- [ ] **Step 2: Implement `UserPrincipal`**

```kotlin
data class UserPrincipal(
    val userId: Long,
)
```

Use it inside an `Authentication` with empty authorities for MVP.

- [ ] **Step 3: Implement JWT filter**

Behavior:

- If no `Authorization: Bearer` header, continue chain.
- If valid token, set `SecurityContext`.
- If expired token, stop with 401 `ACCESS_TOKEN_EXPIRED`.
- If invalid token, stop with 401 `INVALID_ACCESS_TOKEN`.

- [ ] **Step 4: Implement SecurityConfig**

Rules:

```text
permitAll:
  POST /api/v1/auth/google
  POST /api/v1/auth/refresh
  POST /api/v1/auth/logout
  POST /api/v1/checks/sync

authenticated:
  GET /api/v1/users/me
  all future protected endpoints
```

Disable CSRF for Bearer-token API unless cookie-authenticated unsafe endpoints require a CSRF strategy later. Refresh/logout use HttpOnly cookies, but the refresh token alone only issues a new access token. Revisit CSRF before adding state-changing cookie-only endpoints beyond auth.

- [ ] **Step 5: How to test later**

When writing tests later, verify:

- public endpoints do not require authentication.
- protected endpoint returns 401 without token.
- protected endpoint succeeds with valid access token.
- expired token returns `ACCESS_TOKEN_EXPIRED`.
- invalid token returns `INVALID_ACCESS_TOKEN`.
- valid token sets `UserPrincipal(userId)` in `SecurityContext`.

---

## Task 10: Current User Endpoint

**Files:**

- Modify: `src/main/kotlin/com/realillust/user/presentation/UserV1Controller.kt`
- Modify: `src/main/kotlin/com/realillust/user/application/UserService.kt`

- [ ] **Step 1: Implement service method**

Add:

```kotlin
fun getMe(userId: Long): UserMeResult
```

Result fields:

```kotlin
id
email
name
profileImageUrl
```

- [ ] **Step 2: Implement controller**

Read `UserPrincipal` from `@AuthenticationPrincipal`.

- [ ] **Step 3: How to test later**

When writing tests later, verify:

- `GET /api/v1/users/me` returns the authenticated user.
- response contains `id`, `email`, `name`, and `profileImageUrl`.
- unauthenticated request returns 401.
- an access token for a deleted/nonexistent user returns a clear 401 or 404 based on final policy.

---

## Task 11: Global Exception Responses

**Files:**

- Modify: `src/main/kotlin/com/realillust/common/presentation/GlobalExceptionHandler.kt`
- Modify: `src/main/kotlin/com/realillust/common/domain/BaseException.kt`
- Create or Modify: `src/main/kotlin/com/realillust/auth/domain/AuthException.kt`

- [ ] **Step 1: Make `BaseException` carry `AppErrorType`**

Change `BaseException` to expose:

```kotlin
abstract val errorType: AppErrorType
```

or create a dedicated `AppException` if modifying `BaseException` would disrupt existing code.

- [ ] **Step 2: Return `ResponseEntity` from handler**

`GlobalExceptionHandler` should return:

```kotlin
ResponseEntity
    .status(errorType.status)
    .body(AppResponse.error(errorType))
```

- [ ] **Step 3: How to test later**

When writing tests later, verify:

- `AuthException(AppErrorType.REFRESH_TOKEN_EXPIRED)` returns HTTP 401 and `AppResponse.error`.
- generic exception returns HTTP 500 and `INTERNAL_SERVER_ERROR`.
- validation errors still return the existing validation response shape if one exists when implementation starts.

---

## Task 12: End-To-End Auth Flow Verification Notes

**Files:**

- No production files are required for this task if Tasks 1-11 are complete.

- [ ] **Step 1: Document the integration flow to test later**

When writing an integration test later, use a fake Google verifier and cover:

1. `POST /api/v1/auth/google`
2. capture refresh cookie
3. call `GET /api/v1/users/me` with access token
4. call `POST /api/v1/auth/refresh` with cookie
5. verify new access token differs
6. call `POST /api/v1/auth/logout`
7. verify subsequent refresh fails

- [ ] **Step 2: Manual verification command after implementation**

Run:

```bash
./gradlew test
```

Expected after the user adds tests later: PASS.

---

## Implementation Order Summary

1. `AuthProperties` and local configuration.
2. DB/domain entities: `User`, `Account`, `Session`.
3. Repository ports and adapters.
4. `TokenProvider` and `JwtTokenProvider`.
5. `RefreshTokenGenerator`.
6. `GoogleTokenVerifier` port and Google adapter.
7. `AuthService`.
8. Auth controller and refresh cookie writer.
9. Spring Security JWT filter and authorization rules.
10. `GET /api/v1/users/me`.
11. Global exception response cleanup.
12. End-to-end auth flow verification notes.

## Manual Verification Checklist

After implementation, at minimum run:

```bash
./gradlew test
```

Then manually verify with HTTP requests:

```bash
curl -i -X POST http://localhost:8080/api/v1/auth/google \
  -H 'Content-Type: application/json' \
  -d '{"idToken":"test-token"}'
```

For real Google verification, use a real web client token and check:

- response body contains `accessToken`.
- response headers contain HttpOnly `refresh_token`.
- `GET /api/v1/users/me` works with `Authorization: Bearer`.
- refresh rotates the cookie.
- logout clears the cookie.

## Plan Self-Review

Spec coverage:

- Google ID token verification: Task 6, Task 7, Task 12.
- Access JWT: Task 4, Task 9, Task 12.
- Opaque refresh token: Task 5, Task 7, Task 8.
- HttpOnly cookie: Task 8.
- `users/accounts/sessions`: Task 2, Task 3.
- Rotation: Task 7, Task 12.
- Unlimited active devices: no limiting task included.
- `ConfigurationProperties` with `Duration`: Task 1.
- `TokenProvider` application port and `JwtTokenProvider` infra implementation: Task 4.
- `UserPrincipal`: Task 9.
- Expired/revoked rows retained initially: no cleanup task included.

Testing approach:

- This plan intentionally does not ask the implementer to create test files or test code.
- Each task documents how the user can test the behavior later.

Placeholder scan:

- No `TBD`, `TODO`, or unspecified implementation step remains.

Type consistency:

- `profileImageUrl`, `sessionFamilyId`, `refreshTokenHash`, and `UserPrincipal` naming matches the design document.
