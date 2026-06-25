# Profile Onboarding Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build required profile onboarding, move API paths from `/api/v1` to `/v1`, and prevent authenticated users from using app features until onboarding is complete.

**Architecture:** The backend stores one `onboarding_profiles` row per user and exposes completion through `GET /v1/users/me`. The frontend uses a server-side route gate plus a Korean full-page wizard at `/onboarding`. Backend enforcement is final: only auth, current-user lookup, and onboarding submission are allowed before completion.

**Tech Stack:** Kotlin, Spring Boot 4.1, Spring Security, Spring MVC, JPA without object relationships, Querydsl, Flyway, RestAssured, Next.js 16 App Router, React 19, motion, Tailwind CSS.

---

## File Structure

Server files:

- Modify: `realillust-server/src/main/kotlin/com/realillust/auth/presentation/AuthV1Controller.kt`  
  Change auth base path to `/v1/auth`.
- Modify: `realillust-server/src/main/kotlin/com/realillust/user/presentation/UserV1Controller.kt`  
  Change user base path to `/v1/users`; return `onboardingCompleted`.
- Modify: `realillust-server/src/main/kotlin/com/realillust/inspection/presentation/InspectionV1Controller.kt`  
  Change inspection base path to `/v1/inspections`.
- Modify: `realillust-server/src/main/kotlin/com/realillust/common/presentation/security/SecurityConfig.kt`  
  Change OAuth2 custom paths and permit matchers to `/v1`.
- Modify: `realillust-server/src/main/resources/application.yml`  
  Change Google OAuth redirect URI to `/v1/auth/oauth2/callback/{registrationId}`.
- Create: `realillust-server/src/main/resources/db/migration/V2__create_onboarding_profiles.sql`  
  Add onboarding table.
- Create: `realillust-server/src/main/kotlin/com/realillust/onboarding/domain/OnboardingProfile.kt`  
  JPA entity with scalar `userId`; no JPA relationship annotations.
- Create: `realillust-server/src/main/kotlin/com/realillust/onboarding/application/OnboardingProfileRepository.kt`  
  Persistence port.
- Create: `realillust-server/src/main/kotlin/com/realillust/onboarding/infra/persistence/OnboardingProfileJpaRepository.kt`  
  Spring Data repository.
- Create: `realillust-server/src/main/kotlin/com/realillust/onboarding/infra/persistence/OnboardingProfileRepositoryImpl.kt`  
  Repository adapter.
- Create: `realillust-server/src/main/kotlin/com/realillust/onboarding/application/OnboardingService.kt`  
  Submit use case.
- Create: `realillust-server/src/main/kotlin/com/realillust/onboarding/application/dto/SubmitOnboardingProfileCommand.kt`  
  Application command.
- Create: `realillust-server/src/main/kotlin/com/realillust/onboarding/application/dto/OnboardingCompletionResult.kt`  
  Application result.
- Create: `realillust-server/src/main/kotlin/com/realillust/onboarding/application/exception/OnboardingAlreadyCompletedException.kt`  
  `409 Conflict`.
- Create: `realillust-server/src/main/kotlin/com/realillust/onboarding/application/exception/OnboardingRequiredException.kt`  
  `403 Forbidden`.
- Create: `realillust-server/src/main/kotlin/com/realillust/onboarding/presentation/OnboardingV1Controller.kt`  
  Submit endpoint.
- Create: `realillust-server/src/main/kotlin/com/realillust/onboarding/presentation/dto/SubmitOnboardingProfileRequest.kt`  
  Request validation.
- Create: `realillust-server/src/main/kotlin/com/realillust/onboarding/presentation/dto/OnboardingCompletionResponse.kt`  
  Response DTO.
- Create: `realillust-server/src/main/kotlin/com/realillust/onboarding/presentation/OnboardingRequiredInterceptor.kt`  
  Blocks app APIs until onboarding completion.
- Create: `realillust-server/src/main/kotlin/com/realillust/common/presentation/WebMvcConfig.kt`  
  Registers the interceptor.
- Modify: `realillust-server/src/main/kotlin/com/realillust/user/application/UserDao.kt`  
  Add `findMeById`.
- Modify: `realillust-server/src/main/kotlin/com/realillust/user/infra/persistence/UserDaoImpl.kt`  
  Querydsl left join to onboarding profiles.
- Modify: `realillust-server/src/main/kotlin/com/realillust/user/application/UserService.kt`  
  Use DAO projection.
- Modify: `realillust-server/src/main/kotlin/com/realillust/user/application/dto/UserMeResult.kt`  
  Add `onboardingCompleted`.
- Modify: `realillust-server/src/main/kotlin/com/realillust/common/presentation/response/AppErrorType.kt`  
  Add onboarding error codes.
- Modify: `realillust-server/src/main/kotlin/com/realillust/common/presentation/GlobalExceptionHandler.kt`  
  Map onboarding exceptions and validation errors.
- Modify tests under `realillust-server/src/test/kotlin/com/realillust`.

Web files:

- Modify: `realillust-web/lib/auth/types.ts`  
  Add `onboardingCompleted`.
- Modify: `realillust-web/lib/auth/server.ts`  
  Use `/v1/users/me`.
- Modify: `realillust-web/lib/auth/api.ts`  
  Use `/v1` paths.
- Modify: `realillust-web/lib/auth/paths.ts`  
  Use `/v1/auth/oauth2/authorize/google`.
- Modify: `realillust-web/lib/api/fetcher.ts`  
  Use `/v1` paths and redirect on `ONBOARDING_REQUIRED`.
- Modify: `realillust-web/proxy.ts`  
  Refresh through `/v1/auth/refresh`.
- Modify: `realillust-web/components/NavbarGate.tsx`, `realillust-web/components/FooterGate.tsx`  
  Hide chrome on `/onboarding`.
- Modify: `realillust-web/app/(main)/layout.tsx`  
  Server-side onboarding redirect.
- Create: `realillust-web/app/onboarding/page.tsx`  
  Server gate for onboarding route.
- Create: `realillust-web/app/onboarding/onboarding-wizard.tsx`  
  Client wizard UI.
- Create: `realillust-web/lib/onboarding/api.ts`  
  Submit helper.
- Create: `realillust-web/lib/onboarding/options.ts`  
  Korean option labels.
- Create: `realillust-web/lib/onboarding/types.ts`  
  Request/result types.

---

### Task 1: Move Existing API Paths To `/v1`

**Files:**
- Modify: `realillust-server/src/main/kotlin/com/realillust/auth/presentation/AuthV1Controller.kt`
- Modify: `realillust-server/src/main/kotlin/com/realillust/user/presentation/UserV1Controller.kt`
- Modify: `realillust-server/src/main/kotlin/com/realillust/inspection/presentation/InspectionV1Controller.kt`
- Modify: `realillust-server/src/main/kotlin/com/realillust/common/presentation/security/SecurityConfig.kt`
- Modify: `realillust-server/src/main/resources/application.yml`
- Modify: `realillust-server/src/test/kotlin/com/realillust/auth/presentation/AuthE2eTest.kt`
- Modify: `realillust-server/src/test/kotlin/com/realillust/common/presentation/security/HttpCookieOAuth2AuthorizationRequestRepositoryTest.kt`

- [ ] **Step 1: Update the failing server tests to expect `/v1`**

In `realillust-server/src/test/kotlin/com/realillust/auth/presentation/AuthE2eTest.kt`, replace old paths:

```kotlin
.post("/v1/auth/refresh")
.get("/v1/users/me")
.post("/v1/auth/logout")
```

In `realillust-server/src/test/kotlin/com/realillust/common/presentation/security/HttpCookieOAuth2AuthorizationRequestRepositoryTest.kt`, replace the redirect URI string:

```kotlin
"http://localhost:8080/v1/auth/oauth2/callback/google"
```

- [ ] **Step 2: Run the focused server tests and verify they fail**

Run:

```bash
cd /Users/kms/Desktop/realillust/realillust-server
rtk ./gradlew test --tests '*AuthE2eTest' --tests '*HttpCookieOAuth2AuthorizationRequestRepositoryTest'
```

Expected: at least one failure because controllers and security still use `/api/v1`.

- [ ] **Step 3: Change controller mappings**

In `AuthV1Controller.kt`:

```kotlin
@RestController
@RequestMapping("/v1/auth")
class AuthV1Controller(private val authService: AuthService, private val authCookieWriter: AuthCookieWriter) {
```

In `UserV1Controller.kt`:

```kotlin
@RestController
@RequestMapping("/v1/users")
class UserV1Controller(private val userService: UserService) {
```

In `InspectionV1Controller.kt`:

```kotlin
@RestController
@RequestMapping("/v1/inspections")
class InspectionV1Controller
```

- [ ] **Step 4: Change Spring Security custom paths**

In `SecurityConfig.kt`, replace the OAuth2 and permit matcher block with:

```kotlin
oauth2Login {
    authorizationEndpoint {
        baseUri = "/v1/auth/oauth2/authorize"
        authorizationRequestRepository = cookieAuthorizationRequestRepository
    }
    redirectionEndpoint { baseUri = "/v1/auth/oauth2/callback/*" }
    authenticationSuccessHandler = oauth2AuthenticationSuccessHandler
    authenticationFailureHandler = oauth2AuthenticationFailureHandler
}
oauth2ResourceServer {
    bearerTokenResolver = cookieBearerTokenResolver
    jwt {
        jwtAuthenticationConverter = jwtAuthenticationConverter()
    }
    authenticationEntryPoint = this@SecurityConfig.authenticationEntryPoint
    accessDeniedHandler = this@SecurityConfig.accessDeniedHandler
}
authorizeHttpRequests {
    authorize(HttpMethod.POST, "/v1/auth/refresh", permitAll)
    authorize(HttpMethod.POST, "/v1/auth/logout", permitAll)
    authorize("/v1/auth/oauth2/**", permitAll)
    authorize(anyRequest, authenticated)
}
```

- [ ] **Step 5: Change OAuth redirect config**

In `application.yml`, set:

```yaml
redirect-uri: "${app.api.base-url}/v1/auth/oauth2/callback/{registrationId}"
```

- [ ] **Step 6: Run server tests**

Run:

```bash
cd /Users/kms/Desktop/realillust/realillust-server
rtk ./gradlew test
```

Expected: all server tests pass.

- [ ] **Step 7: Commit**

```bash
cd /Users/kms/Desktop/realillust/realillust-server
rtk git add src/main/kotlin src/main/resources src/test/kotlin
rtk git commit -m "refactor: move api routes to v1"
```

---

### Task 2: Add Onboarding Persistence

**Files:**
- Create: `realillust-server/src/main/resources/db/migration/V2__create_onboarding_profiles.sql`
- Create: `realillust-server/src/main/kotlin/com/realillust/onboarding/domain/OnboardingProfile.kt`
- Create: `realillust-server/src/main/kotlin/com/realillust/onboarding/application/OnboardingProfileRepository.kt`
- Create: `realillust-server/src/main/kotlin/com/realillust/onboarding/infra/persistence/OnboardingProfileJpaRepository.kt`
- Create: `realillust-server/src/main/kotlin/com/realillust/onboarding/infra/persistence/OnboardingProfileRepositoryImpl.kt`
- Create: `realillust-server/src/test/kotlin/com/realillust/onboarding/infra/persistence/OnboardingProfileRepositoryTest.kt`

- [ ] **Step 1: Write the repository test**

Create `OnboardingProfileRepositoryTest.kt`:

```kotlin
package com.realillust.onboarding.infra.persistence

import com.realillust.onboarding.application.OnboardingProfileRepository
import com.realillust.onboarding.domain.OnboardingProfile
import com.realillust.support.AbstractIntegrationTest
import com.realillust.user.application.UserRepository
import com.realillust.user.domain.User
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant

class OnboardingProfileRepositoryTest(
    private val userRepository: UserRepository,
    private val onboardingProfileRepository: OnboardingProfileRepository,
) : AbstractIntegrationTest() {

    @Test
    fun `완료된 온보딩 프로필 존재 여부를 조회한다`() {
        val user = userRepository.save(
            User(name = "Kim", email = "kim-onboarding@example.com", emailVerified = true, image = null),
        )

        assertThat(onboardingProfileRepository.existsCompletedByUserId(user.id)).isFalse()

        onboardingProfileRepository.save(
            OnboardingProfile(
                userId = user.id,
                acquisitionSource = "검색",
                userType = "개발자",
                primaryUseCase = "API 연동",
                completedAt = Instant.parse("2026-06-25T00:00:00Z"),
            ),
        )

        assertThat(onboardingProfileRepository.existsCompletedByUserId(user.id)).isTrue()
        assertThat(onboardingProfileRepository.existsByUserId(user.id)).isTrue()
    }
}
```

- [ ] **Step 2: Run the test and verify it fails**

Run:

```bash
cd /Users/kms/Desktop/realillust/realillust-server
rtk ./gradlew test --tests '*OnboardingProfileRepositoryTest'
```

Expected: compilation fails because onboarding classes do not exist.

- [ ] **Step 3: Add the Flyway migration**

Create `V2__create_onboarding_profiles.sql`:

```sql
create table onboarding_profiles (
    id bigserial primary key,
    user_id bigint not null references users(id) on delete cascade,
    acquisition_source varchar(80) not null,
    user_type varchar(80) not null,
    primary_use_case varchar(80) not null,
    completed_at timestamp with time zone not null,
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null,
    unique (user_id)
);
```

- [ ] **Step 4: Add the entity**

Create `OnboardingProfile.kt`:

```kotlin
package com.realillust.onboarding.domain

import com.realillust.common.infra.persistence.AuditableEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "onboarding_profiles")
class OnboardingProfile(
    @Column(nullable = false, unique = true)
    val userId: Long,

    @Column(nullable = false, length = 80)
    val acquisitionSource: String,

    @Column(nullable = false, length = 80)
    val userType: String,

    @Column(nullable = false, length = 80)
    val primaryUseCase: String,

    @Column(nullable = false)
    val completedAt: Instant,
) : AuditableEntity() {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0L
}
```

- [ ] **Step 5: Add repository port and adapters**

Create `OnboardingProfileRepository.kt`:

```kotlin
package com.realillust.onboarding.application

import com.realillust.onboarding.domain.OnboardingProfile

interface OnboardingProfileRepository {
    fun save(profile: OnboardingProfile): OnboardingProfile
    fun existsByUserId(userId: Long): Boolean
    fun existsCompletedByUserId(userId: Long): Boolean
}
```

Create `OnboardingProfileJpaRepository.kt`:

```kotlin
package com.realillust.onboarding.infra.persistence

import com.realillust.onboarding.domain.OnboardingProfile
import org.springframework.data.jpa.repository.JpaRepository

interface OnboardingProfileJpaRepository : JpaRepository<OnboardingProfile, Long> {
    fun existsByUserId(userId: Long): Boolean
    fun existsByUserIdAndCompletedAtIsNotNull(userId: Long): Boolean
}
```

Create `OnboardingProfileRepositoryImpl.kt`:

```kotlin
package com.realillust.onboarding.infra.persistence

import com.realillust.onboarding.application.OnboardingProfileRepository
import com.realillust.onboarding.domain.OnboardingProfile
import org.springframework.stereotype.Repository

@Repository
class OnboardingProfileRepositoryImpl(
    private val onboardingProfileJpaRepository: OnboardingProfileJpaRepository,
) : OnboardingProfileRepository {
    override fun save(profile: OnboardingProfile): OnboardingProfile =
        onboardingProfileJpaRepository.save(profile)

    override fun existsByUserId(userId: Long): Boolean =
        onboardingProfileJpaRepository.existsByUserId(userId)

    override fun existsCompletedByUserId(userId: Long): Boolean =
        onboardingProfileJpaRepository.existsByUserIdAndCompletedAtIsNotNull(userId)
}
```

- [ ] **Step 6: Run the repository test**

Run:

```bash
cd /Users/kms/Desktop/realillust/realillust-server
rtk ./gradlew test --tests '*OnboardingProfileRepositoryTest'
```

Expected: test passes.

- [ ] **Step 7: Commit**

```bash
cd /Users/kms/Desktop/realillust/realillust-server
rtk git add src/main/resources/db/migration src/main/kotlin/com/realillust/onboarding src/test/kotlin/com/realillust/onboarding
rtk git commit -m "feat: add onboarding profile persistence"
```

---

### Task 3: Add `onboardingCompleted` To Current User Lookup

**Files:**
- Modify: `realillust-server/src/main/kotlin/com/realillust/user/application/UserDao.kt`
- Modify: `realillust-server/src/main/kotlin/com/realillust/user/infra/persistence/UserDaoImpl.kt`
- Modify: `realillust-server/src/main/kotlin/com/realillust/user/application/UserService.kt`
- Modify: `realillust-server/src/main/kotlin/com/realillust/user/application/dto/UserMeResult.kt`
- Modify: `realillust-server/src/test/kotlin/com/realillust/auth/presentation/AuthE2eTest.kt`

- [ ] **Step 1: Extend the current-user E2E test**

In `AuthE2eTest.kt`, change `access token 쿠키가 유효하면 현재 사용자를 조회한다` to assert the response body:

```kotlin
RestAssured.given()
    .cookie(authProperties.accessToken.cookie.name, accessToken)
    .get("/v1/users/me")
    .then()
    .statusCode(HttpStatus.OK.value())
    .body("success", org.hamcrest.Matchers.equalTo(true))
    .body("data.email", org.hamcrest.Matchers.equalTo("cookie-user@example.com"))
    .body("data.onboardingCompleted", org.hamcrest.Matchers.equalTo(false))
```

- [ ] **Step 2: Run the focused test and verify it fails**

Run:

```bash
cd /Users/kms/Desktop/realillust/realillust-server
rtk ./gradlew test --tests '*AuthE2eTest.access token*'
```

Expected: failure because `onboardingCompleted` is absent.

- [ ] **Step 3: Update the result DTO**

Replace `UserMeResult.kt` with:

```kotlin
package com.realillust.user.application.dto

data class UserMeResult(
    val id: Long,
    val email: String?,
    val name: String?,
    val image: String?,
    val onboardingCompleted: Boolean,
)
```

- [ ] **Step 4: Add DAO contract**

Replace `UserDao.kt` with:

```kotlin
package com.realillust.user.application

import com.realillust.user.application.dto.UserMeResult

interface UserDao {
    fun findMeById(userId: Long): UserMeResult?
}
```

- [ ] **Step 5: Implement Querydsl left join**

Replace `UserDaoImpl.kt` with:

```kotlin
package com.realillust.user.infra.persistence

import com.querydsl.core.types.Projections
import com.querydsl.core.types.dsl.CaseBuilder
import com.querydsl.jpa.impl.JPAQueryFactory
import com.realillust.onboarding.domain.QOnboardingProfile.onboardingProfile
import com.realillust.user.application.UserDao
import com.realillust.user.application.dto.UserMeResult
import com.realillust.user.domain.QUser.user
import org.springframework.stereotype.Repository

@Repository
class UserDaoImpl(private val queryFactory: JPAQueryFactory) : UserDao {
    override fun findMeById(userId: Long): UserMeResult? {
        val onboardingCompleted = CaseBuilder()
            .`when`(onboardingProfile.completedAt.isNotNull)
            .then(true)
            .otherwise(false)

        return queryFactory
            .select(
                Projections.constructor(
                    UserMeResult::class.java,
                    user.id,
                    user.email,
                    user.name,
                    user.image,
                    onboardingCompleted,
                ),
            )
            .from(user)
            .leftJoin(onboardingProfile).on(onboardingProfile.userId.eq(user.id))
            .where(user.id.eq(userId))
            .fetchOne()
    }
}
```

- [ ] **Step 6: Update service to use DAO projection**

Replace `UserService.kt` with:

```kotlin
package com.realillust.user.application

import com.realillust.user.application.dto.UserMeResult
import com.realillust.user.application.exception.UserNotFoundException
import org.springframework.stereotype.Service

@Service
class UserService(private val userDao: UserDao) {
    fun getMe(userId: Long): UserMeResult =
        userDao.findMeById(userId) ?: throw UserNotFoundException()
}
```

- [ ] **Step 7: Run tests**

Run:

```bash
cd /Users/kms/Desktop/realillust/realillust-server
rtk ./gradlew test --tests '*AuthE2eTest'
```

Expected: focused tests pass.

- [ ] **Step 8: Commit**

```bash
cd /Users/kms/Desktop/realillust/realillust-server
rtk git add src/main/kotlin/com/realillust/user src/test/kotlin/com/realillust/auth/presentation/AuthE2eTest.kt
rtk git commit -m "feat: expose onboarding status on current user"
```

---

### Task 4: Add Onboarding Submit API

**Files:**
- Create: `realillust-server/src/main/kotlin/com/realillust/onboarding/application/dto/SubmitOnboardingProfileCommand.kt`
- Create: `realillust-server/src/main/kotlin/com/realillust/onboarding/application/dto/OnboardingCompletionResult.kt`
- Create: `realillust-server/src/main/kotlin/com/realillust/onboarding/application/OnboardingService.kt`
- Create: `realillust-server/src/main/kotlin/com/realillust/onboarding/application/exception/OnboardingAlreadyCompletedException.kt`
- Create: `realillust-server/src/main/kotlin/com/realillust/onboarding/presentation/OnboardingV1Controller.kt`
- Create: `realillust-server/src/main/kotlin/com/realillust/onboarding/presentation/dto/SubmitOnboardingProfileRequest.kt`
- Create: `realillust-server/src/main/kotlin/com/realillust/onboarding/presentation/dto/OnboardingCompletionResponse.kt`
- Modify: `realillust-server/src/main/kotlin/com/realillust/common/presentation/response/AppErrorType.kt`
- Modify: `realillust-server/src/main/kotlin/com/realillust/common/presentation/GlobalExceptionHandler.kt`
- Create: `realillust-server/src/test/kotlin/com/realillust/onboarding/presentation/OnboardingE2eTest.kt`

- [ ] **Step 1: Write the E2E tests**

Create `OnboardingE2eTest.kt`:

```kotlin
package com.realillust.onboarding.presentation

import com.realillust.auth.application.AuthProperties
import com.realillust.auth.application.TokenProvider
import com.realillust.support.AbstractE2eTest
import com.realillust.user.application.UserRepository
import com.realillust.user.domain.User
import io.restassured.RestAssured
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus

class OnboardingE2eTest(
    private val userRepository: UserRepository,
    private val tokenProvider: TokenProvider,
    private val authProperties: AuthProperties,
) : AbstractE2eTest() {

    @Test
    fun `온보딩 프로필을 제출하고 완료 상태를 조회한다`() {
        val user = userRepository.save(
            User(name = "Onboarding User", email = "onboarding@example.com", emailVerified = true, image = null),
        )
        val accessToken = tokenProvider.issueAccessToken(user.id).token

        RestAssured.given()
            .contentType("application/json")
            .cookie(authProperties.accessToken.cookie.name, accessToken)
            .body(
                """
                {
                  "acquisitionSource": "검색",
                  "userType": "개발자",
                  "primaryUseCase": "API 연동"
                }
                """.trimIndent(),
            )
            .post("/v1/onboarding/profile")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("data.onboardingCompleted", equalTo(true))

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessToken)
            .get("/v1/users/me")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("data.onboardingCompleted", equalTo(true))
    }

    @Test
    fun `빈 답변은 거절한다`() {
        val user = userRepository.save(
            User(name = "Invalid User", email = "invalid-onboarding@example.com", emailVerified = true, image = null),
        )
        val accessToken = tokenProvider.issueAccessToken(user.id).token

        RestAssured.given()
            .contentType("application/json")
            .cookie(authProperties.accessToken.cookie.name, accessToken)
            .body(
                """
                {
                  "acquisitionSource": "   ",
                  "userType": "개발자",
                  "primaryUseCase": "API 연동"
                }
                """.trimIndent(),
            )
            .post("/v1/onboarding/profile")
            .then()
            .statusCode(HttpStatus.BAD_REQUEST.value())
    }

    @Test
    fun `이미 완료한 사용자의 재제출은 거절한다`() {
        val user = userRepository.save(
            User(name = "Duplicate User", email = "duplicate-onboarding@example.com", emailVerified = true, image = null),
        )
        val accessToken = tokenProvider.issueAccessToken(user.id).token
        val body = """
            {
              "acquisitionSource": "검색",
              "userType": "개발자",
              "primaryUseCase": "API 연동"
            }
        """.trimIndent()

        RestAssured.given()
            .contentType("application/json")
            .cookie(authProperties.accessToken.cookie.name, accessToken)
            .body(body)
            .post("/v1/onboarding/profile")
            .then()
            .statusCode(HttpStatus.OK.value())

        RestAssured.given()
            .contentType("application/json")
            .cookie(authProperties.accessToken.cookie.name, accessToken)
            .body(body)
            .post("/v1/onboarding/profile")
            .then()
            .statusCode(HttpStatus.CONFLICT.value())
            .body("error.code", equalTo("ONBOARDING_ALREADY_COMPLETED"))
    }
}
```

- [ ] **Step 2: Run the tests and verify they fail**

Run:

```bash
cd /Users/kms/Desktop/realillust/realillust-server
rtk ./gradlew test --tests '*OnboardingE2eTest'
```

Expected: compilation fails because the controller and service do not exist.

- [ ] **Step 3: Add DTOs and exception**

Create `SubmitOnboardingProfileCommand.kt`:

```kotlin
package com.realillust.onboarding.application.dto

data class SubmitOnboardingProfileCommand(
    val userId: Long,
    val acquisitionSource: String,
    val userType: String,
    val primaryUseCase: String,
)
```

Create `OnboardingCompletionResult.kt`:

```kotlin
package com.realillust.onboarding.application.dto

data class OnboardingCompletionResult(val onboardingCompleted: Boolean)
```

Create `OnboardingAlreadyCompletedException.kt`:

```kotlin
package com.realillust.onboarding.application.exception

import com.realillust.common.domain.BaseException

class OnboardingAlreadyCompletedException : BaseException("Onboarding already completed.")
```

- [ ] **Step 4: Add service**

Create `OnboardingService.kt`:

```kotlin
package com.realillust.onboarding.application

import com.realillust.onboarding.application.dto.OnboardingCompletionResult
import com.realillust.onboarding.application.dto.SubmitOnboardingProfileCommand
import com.realillust.onboarding.application.exception.OnboardingAlreadyCompletedException
import com.realillust.onboarding.domain.OnboardingProfile
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
class OnboardingService(private val onboardingProfileRepository: OnboardingProfileRepository) {

    @Transactional
    fun submitProfile(command: SubmitOnboardingProfileCommand): OnboardingCompletionResult {
        if (onboardingProfileRepository.existsByUserId(command.userId)) {
            throw OnboardingAlreadyCompletedException()
        }

        onboardingProfileRepository.save(
            OnboardingProfile(
                userId = command.userId,
                acquisitionSource = command.acquisitionSource.trim(),
                userType = command.userType.trim(),
                primaryUseCase = command.primaryUseCase.trim(),
                completedAt = Instant.now(),
            ),
        )

        return OnboardingCompletionResult(onboardingCompleted = true)
    }
}
```

- [ ] **Step 5: Add request and response DTOs**

Create `SubmitOnboardingProfileRequest.kt`:

```kotlin
package com.realillust.onboarding.presentation.dto

import com.realillust.onboarding.application.dto.SubmitOnboardingProfileCommand
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

data class SubmitOnboardingProfileRequest(
    @field:NotBlank
    @field:Size(max = 80)
    val acquisitionSource: String,

    @field:NotBlank
    @field:Size(max = 80)
    val userType: String,

    @field:NotBlank
    @field:Size(max = 80)
    val primaryUseCase: String,
) {
    fun toCommand(userId: Long): SubmitOnboardingProfileCommand =
        SubmitOnboardingProfileCommand(
            userId = userId,
            acquisitionSource = acquisitionSource,
            userType = userType,
            primaryUseCase = primaryUseCase,
        )
}
```

Create `OnboardingCompletionResponse.kt`:

```kotlin
package com.realillust.onboarding.presentation.dto

import com.realillust.onboarding.application.dto.OnboardingCompletionResult

data class OnboardingCompletionResponse(val onboardingCompleted: Boolean)

fun OnboardingCompletionResult.toResponse(): OnboardingCompletionResponse =
    OnboardingCompletionResponse(onboardingCompleted = onboardingCompleted)
```

- [ ] **Step 6: Add controller**

Create `OnboardingV1Controller.kt`:

```kotlin
package com.realillust.onboarding.presentation

import com.realillust.common.presentation.response.AppResponse
import com.realillust.common.presentation.security.UserPrincipal
import com.realillust.onboarding.application.OnboardingService
import com.realillust.onboarding.presentation.dto.OnboardingCompletionResponse
import com.realillust.onboarding.presentation.dto.SubmitOnboardingProfileRequest
import com.realillust.onboarding.presentation.dto.toResponse
import jakarta.validation.Valid
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/v1/onboarding")
class OnboardingV1Controller(private val onboardingService: OnboardingService) {

    @PostMapping("/profile")
    fun submitProfile(
        @AuthenticationPrincipal principal: UserPrincipal,
        @Valid @RequestBody request: SubmitOnboardingProfileRequest,
    ): ResponseEntity<AppResponse<OnboardingCompletionResponse>> {
        val result = onboardingService.submitProfile(request.toCommand(principal.userId))
        return ResponseEntity.ok(AppResponse.success(result.toResponse()))
    }
}
```

- [ ] **Step 7: Map onboarding errors**

In `AppErrorType.kt`, add:

```kotlin
// onboarding
ONBOARDING_ALREADY_COMPLETED(HttpStatus.CONFLICT, "이미 온보딩을 완료했습니다."),
ONBOARDING_REQUIRED(HttpStatus.FORBIDDEN, "온보딩을 완료한 뒤 사용할 수 있습니다."),
```

In `GlobalExceptionHandler.kt`, import the exception and add it to the `when`:

```kotlin
is OnboardingAlreadyCompletedException -> AppErrorType.ONBOARDING_ALREADY_COMPLETED
```

Also add a validation handler:

```kotlin
@ExceptionHandler(org.springframework.web.bind.MethodArgumentNotValidException::class)
fun handleMethodArgumentNotValidException(
    e: org.springframework.web.bind.MethodArgumentNotValidException,
): ResponseEntity<AppResponse<Unit>> {
    log.warn("ValidationException: {}", e.message, e)

    val errorType = AppErrorType.BAD_REQUEST
    val response = AppResponse.error(errorType)
    return ResponseEntity(response, errorType.status)
}
```

- [ ] **Step 8: Run the onboarding E2E tests**

Run:

```bash
cd /Users/kms/Desktop/realillust/realillust-server
rtk ./gradlew test --tests '*OnboardingE2eTest'
```

Expected: onboarding E2E tests pass.

- [ ] **Step 9: Commit**

```bash
cd /Users/kms/Desktop/realillust/realillust-server
rtk git add src/main/kotlin/com/realillust/onboarding src/main/kotlin/com/realillust/common src/test/kotlin/com/realillust/onboarding
rtk git commit -m "feat: add profile onboarding submission"
```

---

### Task 5: Enforce Onboarding Before App Feature APIs

**Files:**
- Create: `realillust-server/src/main/kotlin/com/realillust/onboarding/application/exception/OnboardingRequiredException.kt`
- Create: `realillust-server/src/main/kotlin/com/realillust/onboarding/presentation/OnboardingRequiredInterceptor.kt`
- Create: `realillust-server/src/main/kotlin/com/realillust/common/presentation/WebMvcConfig.kt`
- Modify: `realillust-server/src/main/kotlin/com/realillust/common/presentation/GlobalExceptionHandler.kt`
- Create: `realillust-server/src/test/kotlin/com/realillust/onboarding/presentation/OnboardingRequiredInterceptorTest.kt`

- [ ] **Step 1: Write the interceptor E2E test with a test-only app endpoint**

Create `OnboardingRequiredInterceptorTest.kt`:

```kotlin
package com.realillust.onboarding.presentation

import com.realillust.auth.application.AuthProperties
import com.realillust.auth.application.TokenProvider
import com.realillust.onboarding.application.OnboardingProfileRepository
import com.realillust.onboarding.domain.OnboardingProfile
import com.realillust.support.AbstractE2eTest
import com.realillust.user.application.UserRepository
import com.realillust.user.domain.User
import io.restassured.RestAssured
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Instant

class OnboardingRequiredInterceptorTest(
    private val userRepository: UserRepository,
    private val onboardingProfileRepository: OnboardingProfileRepository,
    private val tokenProvider: TokenProvider,
    private val authProperties: AuthProperties,
) : AbstractE2eTest() {

    @Test
    fun `온보딩 미완료 사용자는 앱 기능 API를 사용할 수 없다`() {
        val user = userRepository.save(
            User(name = "Locked User", email = "locked@example.com", emailVerified = true, image = null),
        )
        val accessToken = tokenProvider.issueAccessToken(user.id).token

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessToken)
            .get("/v1/test-app-feature")
            .then()
            .statusCode(HttpStatus.FORBIDDEN.value())
            .body("error.code", equalTo("ONBOARDING_REQUIRED"))
    }

    @Test
    fun `온보딩 완료 사용자는 앱 기능 API를 사용할 수 있다`() {
        val user = userRepository.save(
            User(name = "Unlocked User", email = "unlocked@example.com", emailVerified = true, image = null),
        )
        onboardingProfileRepository.save(
            OnboardingProfile(
                userId = user.id,
                acquisitionSource = "검색",
                userType = "개발자",
                primaryUseCase = "API 연동",
                completedAt = Instant.now(),
            ),
        )
        val accessToken = tokenProvider.issueAccessToken(user.id).token

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessToken)
            .get("/v1/test-app-feature")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("data", equalTo("ok"))
    }

    @TestConfiguration
    class TestControllerConfiguration {
        @Bean
        fun testAppFeatureController(): TestAppFeatureController = TestAppFeatureController()
    }

    @RestController
    @RequestMapping("/v1/test-app-feature")
    class TestAppFeatureController {
        @GetMapping
        fun get(): com.realillust.common.presentation.response.AppResponse<String> =
            com.realillust.common.presentation.response.AppResponse.success("ok")
    }
}
```

- [ ] **Step 2: Run the test and verify it fails**

Run:

```bash
cd /Users/kms/Desktop/realillust/realillust-server
rtk ./gradlew test --tests '*OnboardingRequiredInterceptorTest'
```

Expected: first test returns 200 because no onboarding gate exists.

- [ ] **Step 3: Add required exception and error mapping**

Create `OnboardingRequiredException.kt`:

```kotlin
package com.realillust.onboarding.application.exception

import com.realillust.common.domain.BaseException

class OnboardingRequiredException : BaseException("Onboarding is required.")
```

In `GlobalExceptionHandler.kt`, add:

```kotlin
is OnboardingRequiredException -> AppErrorType.ONBOARDING_REQUIRED
```

- [ ] **Step 4: Add the interceptor**

Create `OnboardingRequiredInterceptor.kt`:

```kotlin
package com.realillust.onboarding.presentation

import com.realillust.common.presentation.security.UserPrincipal
import com.realillust.onboarding.application.OnboardingProfileRepository
import com.realillust.onboarding.application.exception.OnboardingRequiredException
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpMethod
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Component
import org.springframework.web.servlet.HandlerInterceptor

@Component
class OnboardingRequiredInterceptor(
    private val onboardingProfileRepository: OnboardingProfileRepository,
) : HandlerInterceptor {

    override fun preHandle(request: HttpServletRequest, response: HttpServletResponse, handler: Any): Boolean {
        if (!request.requestURI.startsWith("/v1/")) {
            return true
        }

        if (isAllowedBeforeOnboarding(request)) {
            return true
        }

        val principal = SecurityContextHolder.getContext().authentication?.principal
        if (principal !is UserPrincipal) {
            return true
        }

        if (!onboardingProfileRepository.existsCompletedByUserId(principal.userId)) {
            throw OnboardingRequiredException()
        }

        return true
    }

    private fun isAllowedBeforeOnboarding(request: HttpServletRequest): Boolean {
        val uri = request.requestURI
        val method = request.method

        return uri.startsWith("/v1/auth/") ||
            (method == HttpMethod.GET.name() && uri == "/v1/users/me") ||
            (method == HttpMethod.POST.name() && uri == "/v1/onboarding/profile")
    }
}
```

- [ ] **Step 5: Register interceptor**

Create `WebMvcConfig.kt`:

```kotlin
package com.realillust.common.presentation

import com.realillust.onboarding.presentation.OnboardingRequiredInterceptor
import org.springframework.context.annotation.Configuration
import org.springframework.web.servlet.config.annotation.InterceptorRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer

@Configuration
class WebMvcConfig(
    private val onboardingRequiredInterceptor: OnboardingRequiredInterceptor,
) : WebMvcConfigurer {
    override fun addInterceptors(registry: InterceptorRegistry) {
        registry.addInterceptor(onboardingRequiredInterceptor)
    }
}
```

- [ ] **Step 6: Run the interceptor tests and full server tests**

Run:

```bash
cd /Users/kms/Desktop/realillust/realillust-server
rtk ./gradlew test --tests '*OnboardingRequiredInterceptorTest'
rtk ./gradlew test
```

Expected: all server tests pass.

- [ ] **Step 7: Commit**

```bash
cd /Users/kms/Desktop/realillust/realillust-server
rtk git add src/main/kotlin/com/realillust src/test/kotlin/com/realillust/onboarding
rtk git commit -m "feat: require onboarding for app apis"
```

---

### Task 6: Update Frontend API Paths And Auth Types

**Files:**
- Modify: `realillust-web/lib/auth/types.ts`
- Modify: `realillust-web/lib/auth/server.ts`
- Modify: `realillust-web/lib/auth/api.ts`
- Modify: `realillust-web/lib/auth/paths.ts`
- Modify: `realillust-web/lib/api/fetcher.ts`
- Modify: `realillust-web/proxy.ts`

- [ ] **Step 1: Update `AuthUser` type**

In `lib/auth/types.ts`, replace `AuthUser` with:

```ts
export type AuthUser = {
  id: number;
  email: string | null;
  name: string | null;
  image: string | null;
  onboardingCompleted: boolean;
};
```

- [ ] **Step 2: Replace frontend API paths**

Use these replacements:

```ts
"/api/v1/users/me" -> "/v1/users/me"
"/api/v1/auth/refresh" -> "/v1/auth/refresh"
"/api/v1/auth/logout" -> "/v1/auth/logout"
"/api/v1/auth/oauth2/" -> "/v1/auth/oauth2/"
"/api/v1/auth/oauth2/authorize/google" -> "/v1/auth/oauth2/authorize/google"
```

The resulting `refreshAuthOnce` body in `lib/api/fetcher.ts` must be:

```ts
export async function refreshAuthOnce() {
  if (!refreshPromise) {
    refreshPromise = fetch(buildUrl("/v1/auth/refresh"), {
      method: "POST",
      credentials: "include",
    })
      .then((response) => {
        if (!response.ok) {
          throw new Error("Authentication refresh failed.");
        }
      })
      .finally(() => {
        refreshPromise = null;
      });
  }

  return refreshPromise;
}
```

- [ ] **Step 3: Add onboarding-required redirect handling in fetcher**

In `lib/api/fetcher.ts`, add:

```ts
function isOnboardingRequiredError(value: unknown) {
  return (
    typeof value === "object" &&
    value !== null &&
    "error" in value &&
    typeof (value as { error?: { code?: unknown } }).error?.code === "string" &&
    (value as { error: { code: string } }).error.code === "ONBOARDING_REQUIRED"
  );
}
```

Then update `parseResponse`:

```ts
async function parseResponse<T>(response: Response, responseType?: string) {
  const responseData =
    response.status === 204
      ? undefined
      : responseType === "blob"
        ? await response.blob()
        : await response.json();

  if (!response.ok) {
    if (
      typeof window !== "undefined" &&
      response.status === 403 &&
      isOnboardingRequiredError(responseData)
    ) {
      window.location.assign("/onboarding");
    }

    throw responseData;
  }

  return {
    data: responseData as T,
    status: response.status,
    headers: response.headers,
  } as T;
}
```

- [ ] **Step 4: Run frontend lint**

Run:

```bash
cd /Users/kms/Desktop/realillust/realillust-web
rtk pnpm lint
```

Expected: lint passes.

- [ ] **Step 5: Commit**

```bash
cd /Users/kms/Desktop/realillust/realillust-web
rtk git add lib proxy.ts
rtk git commit -m "refactor: use v1 api paths on web"
```

---

### Task 7: Add Frontend Onboarding Route Gates

**Files:**
- Modify: `realillust-web/app/(main)/layout.tsx`
- Create: `realillust-web/app/onboarding/page.tsx`
- Modify: `realillust-web/components/NavbarGate.tsx`
- Modify: `realillust-web/components/FooterGate.tsx`

- [ ] **Step 1: Add protected layout server redirect**

Replace `app/(main)/layout.tsx` with:

```tsx
import { redirect } from "next/navigation";

import { PageTransition } from "@/components/layout/PageTransition";
import { getCurrentUserForSsr } from "@/lib/auth/server";

export default async function MainLayout({
  children,
}: {
  children: React.ReactNode;
}) {
  const user = await getCurrentUserForSsr();

  if (user && !user.onboardingCompleted) {
    redirect("/onboarding");
  }

  return <PageTransition>{children}</PageTransition>;
}
```

- [ ] **Step 2: Add onboarding server route gate**

Create `app/onboarding/page.tsx`:

```tsx
import { redirect } from "next/navigation";

import { getCurrentUserForSsr } from "@/lib/auth/server";
import { OnboardingWizard } from "./onboarding-wizard";

export default async function OnboardingPage() {
  const user = await getCurrentUserForSsr();

  if (!user) {
    redirect("/");
  }

  if (user.onboardingCompleted) {
    redirect("/");
  }

  return <OnboardingWizard />;
}
```

- [ ] **Step 3: Hide navbar and footer on onboarding**

In `NavbarGate.tsx`, replace the early return with:

```tsx
if (pathname === "/auth/callback" || pathname === "/onboarding") return null;
```

In `FooterGate.tsx`, replace the early return with:

```tsx
if (pathname === "/auth/callback" || pathname === "/onboarding") return null;
```

- [ ] **Step 4: Run frontend lint**

Run:

```bash
cd /Users/kms/Desktop/realillust/realillust-web
rtk pnpm lint
```

Expected: lint passes.

- [ ] **Step 5: Commit**

```bash
cd /Users/kms/Desktop/realillust/realillust-web
rtk git add app components
rtk git commit -m "feat: gate onboarding routes"
```

---

### Task 8: Build Korean Onboarding Wizard UI

**Files:**
- Create: `realillust-web/lib/onboarding/types.ts`
- Create: `realillust-web/lib/onboarding/options.ts`
- Create: `realillust-web/lib/onboarding/api.ts`
- Create: `realillust-web/app/onboarding/onboarding-wizard.tsx`

- [ ] **Step 1: Add onboarding types**

Create `lib/onboarding/types.ts`:

```ts
export type OnboardingAnswers = {
  acquisitionSource: string;
  userType: string;
  primaryUseCase: string;
};

export type OnboardingCompletion = {
  onboardingCompleted: boolean;
};
```

- [ ] **Step 2: Add Korean options**

Create `lib/onboarding/options.ts`:

```ts
export type OnboardingStepKey =
  | "acquisitionSource"
  | "userType"
  | "primaryUseCase";

export type OnboardingStep = {
  key: OnboardingStepKey;
  eyebrow: string;
  title: string;
  description: string;
  options: string[];
};

export const ONBOARDING_MAX_LENGTH = 80;

export const ONBOARDING_STEPS: OnboardingStep[] = [
  {
    key: "acquisitionSource",
    eyebrow: "1 / 3",
    title: "어디서 알게 되었나요?",
    description: "Realillust를 처음 접한 경로를 하나 선택해 주세요.",
    options: ["검색", "SNS", "커뮤니티", "지인 추천", "뉴스/블로그"],
  },
  {
    key: "userType",
    eyebrow: "2 / 3",
    title: "어떤 사용자에 가까우신가요?",
    description: "가장 가까운 역할을 하나 선택해 주세요.",
    options: ["개발자", "디자이너", "콘텐츠 제작자", "기업/기관 담당자", "학생/연구자"],
  },
  {
    key: "primaryUseCase",
    eyebrow: "3 / 3",
    title: "어떤 목적으로 사용하려고 하나요?",
    description: "가장 중요한 사용 목적을 하나 선택해 주세요.",
    options: ["API 연동", "이미지 검수 자동화", "콘텐츠 진위 확인", "서비스 도입 검토", "연구/학습"],
  },
];
```

- [ ] **Step 3: Add submit helper**

Create `lib/onboarding/api.ts`:

```ts
import { apiFetch } from "@/lib/api/fetcher";
import type {
  OnboardingAnswers,
  OnboardingCompletion,
} from "@/lib/onboarding/types";

type AppResponse<T> = {
  success: boolean;
  data: T | null;
  error: { code: string; message: string } | null;
};

export async function submitOnboardingProfile(answers: OnboardingAnswers) {
  const response = await apiFetch<AppResponse<OnboardingCompletion>>(
    "/v1/onboarding/profile",
    {
      method: "POST",
      data: answers,
    }
  );

  if (!response.success || !response.data?.onboardingCompleted) {
    throw new Error(response.error?.message ?? "온보딩 저장에 실패했습니다.");
  }

  return response.data;
}
```

- [ ] **Step 4: Add wizard component**

Create `app/onboarding/onboarding-wizard.tsx`:

```tsx
"use client";

import { useMemo, useState, useTransition } from "react";
import { useRouter } from "next/navigation";
import { AnimatePresence, motion } from "motion/react";
import { Check } from "lucide-react";

import {
  ONBOARDING_MAX_LENGTH,
  ONBOARDING_STEPS,
  type OnboardingStepKey,
} from "@/lib/onboarding/options";
import { submitOnboardingProfile } from "@/lib/onboarding/api";
import type { OnboardingAnswers } from "@/lib/onboarding/types";
import { cn } from "@/lib/utils";

const initialAnswers: OnboardingAnswers = {
  acquisitionSource: "",
  userType: "",
  primaryUseCase: "",
};

export function OnboardingWizard() {
  const router = useRouter();
  const [stepIndex, setStepIndex] = useState(0);
  const [direction, setDirection] = useState(1);
  const [answers, setAnswers] = useState<OnboardingAnswers>(initialAnswers);
  const [otherValues, setOtherValues] = useState<Record<OnboardingStepKey, string>>({
    acquisitionSource: "",
    userType: "",
    primaryUseCase: "",
  });
  const [error, setError] = useState<string | null>(null);
  const [isPending, startTransition] = useTransition();

  const step = ONBOARDING_STEPS[stepIndex];
  const currentValue = answers[step.key];
  const otherValue = otherValues[step.key];
  const otherTooLong = otherValue.length > ONBOARDING_MAX_LENGTH;
  const canGoNext = currentValue.trim().length > 0 && !otherTooLong && !isPending;
  const progress = ((stepIndex + 1) / ONBOARDING_STEPS.length) * 100;

  const selectedOption = useMemo(
    () => step.options.find((option) => option === currentValue) ?? null,
    [currentValue, step.options]
  );

  function selectOption(value: string) {
    setError(null);
    setOtherValues((prev) => ({ ...prev, [step.key]: "" }));
    setAnswers((prev) => ({ ...prev, [step.key]: value }));
  }

  function updateOther(value: string) {
    setError(null);
    setOtherValues((prev) => ({ ...prev, [step.key]: value }));
    setAnswers((prev) => ({
      ...prev,
      [step.key]: value.length <= ONBOARDING_MAX_LENGTH ? value : "",
    }));
  }

  function goBack() {
    if (stepIndex === 0) return;
    setDirection(-1);
    setStepIndex((value) => value - 1);
  }

  function goNext() {
    if (!canGoNext) return;

    if (stepIndex < ONBOARDING_STEPS.length - 1) {
      setDirection(1);
      setStepIndex((value) => value + 1);
      return;
    }

    startTransition(async () => {
      try {
        await submitOnboardingProfile({
          acquisitionSource: answers.acquisitionSource.trim(),
          userType: answers.userType.trim(),
          primaryUseCase: answers.primaryUseCase.trim(),
        });
        router.replace("/");
        router.refresh();
      } catch (submitError) {
        setError(
          submitError instanceof Error
            ? submitError.message
            : "온보딩 저장에 실패했습니다."
        );
      }
    });
  }

  return (
    <div className="min-h-screen bg-[var(--cg-cream)] text-[var(--cg-ink)]">
      <div className="h-1 w-full bg-black/10">
        <motion.div
          className="h-full bg-[var(--clay-primary)]"
          animate={{ width: `${progress}%` }}
          transition={{ duration: 0.3, ease: "easeOut" }}
        />
      </div>

      <div className="mx-auto flex min-h-[calc(100vh-4px)] max-w-3xl flex-col px-5">
        <div className="flex flex-1 items-center py-12">
          <AnimatePresence mode="wait" custom={direction}>
            <motion.section
              key={step.key}
              custom={direction}
              initial={{ opacity: 0, x: direction * 48, filter: "blur(6px)" }}
              animate={{ opacity: 1, x: 0, filter: "blur(0px)" }}
              exit={{ opacity: 0, x: direction * -48, filter: "blur(6px)" }}
              transition={{ duration: 0.28, ease: [0.25, 0.46, 0.45, 0.94] }}
              className="w-full"
            >
              <p className="mb-3 text-xs font-bold uppercase tracking-[0.16em] text-[var(--clay-muted)]">
                {step.eyebrow}
              </p>
              <h1 className="text-3xl font-bold leading-tight tracking-[0] sm:text-5xl">
                {step.title}
              </h1>
              <p className="mt-4 text-base leading-7 text-[var(--clay-muted)]">
                {step.description}
              </p>

              <div className="mt-9 grid gap-3 sm:grid-cols-2">
                {step.options.map((option) => {
                  const selected = selectedOption === option;

                  return (
                    <motion.button
                      key={option}
                      type="button"
                      whileHover={{ y: -2 }}
                      whileTap={{ scale: 0.98 }}
                      onClick={() => selectOption(option)}
                      className={cn(
                        "relative flex min-h-14 items-center justify-between rounded-xl border px-4 text-left text-sm font-semibold transition",
                        selected
                          ? "border-[var(--clay-primary)] bg-white shadow-lg shadow-black/5"
                          : "border-[var(--clay-hairline)] bg-white/60 hover:bg-white"
                      )}
                    >
                      <span>{option}</span>
                      {selected ? <Check className="h-4 w-4" /> : null}
                    </motion.button>
                  );
                })}
              </div>

              <div className="mt-4">
                <label className="mb-2 block text-sm font-semibold">기타</label>
                <input
                  value={otherValue}
                  onChange={(event) => updateOther(event.target.value)}
                  maxLength={ONBOARDING_MAX_LENGTH + 20}
                  placeholder="직접 입력해 주세요"
                  className={cn(
                    "h-13 w-full rounded-xl border bg-white px-4 text-sm outline-none transition",
                    otherTooLong
                      ? "border-red-500"
                      : "border-[var(--clay-hairline)] focus:border-[var(--clay-primary)]"
                  )}
                />
                <div className="mt-2 flex items-center justify-between text-xs">
                  <p className={otherTooLong ? "text-red-600" : "text-[var(--clay-muted)]"}>
                    {otherTooLong ? "80자 이내로 입력해 주세요." : "선택지에 없다면 직접 입력할 수 있어요."}
                  </p>
                  <p className={otherTooLong ? "text-red-600" : "text-[var(--clay-muted)]"}>
                    {otherValue.length}/{ONBOARDING_MAX_LENGTH}
                  </p>
                </div>
              </div>
            </motion.section>
          </AnimatePresence>
        </div>

        <div className="sticky bottom-0 border-t border-[var(--clay-hairline)] bg-[var(--cg-cream)]/90 py-4 backdrop-blur-xl">
          {error ? <p className="mb-3 text-sm text-red-600">{error}</p> : null}
          <div className="flex items-center justify-between">
            <button
              type="button"
              onClick={goBack}
              disabled={stepIndex === 0 || isPending}
              className="rounded-full px-5 py-2.5 text-sm font-semibold text-[var(--clay-muted)] transition hover:bg-black/5 disabled:pointer-events-none disabled:opacity-40"
            >
              이전
            </button>
            <button
              type="button"
              onClick={goNext}
              disabled={!canGoNext}
              className="rounded-full bg-[var(--clay-primary)] px-6 py-2.5 text-sm font-bold text-white shadow-md shadow-black/10 transition hover:opacity-90 disabled:pointer-events-none disabled:opacity-40"
            >
              {stepIndex === ONBOARDING_STEPS.length - 1
                ? isPending
                  ? "저장 중"
                  : "완료"
                : "다음"}
            </button>
          </div>
        </div>
      </div>
    </div>
  );
}
```

- [ ] **Step 5: Run frontend lint and build**

Run:

```bash
cd /Users/kms/Desktop/realillust/realillust-web
rtk pnpm lint
rtk pnpm build
```

Expected: lint and build pass.

- [ ] **Step 6: Commit**

```bash
cd /Users/kms/Desktop/realillust/realillust-web
rtk git add app/onboarding lib/onboarding
rtk git commit -m "feat: add onboarding wizard"
```

---

### Task 9: End-To-End Verification

**Files:**
- Verify only unless test failures require scoped fixes.

- [ ] **Step 1: Run all server tests**

Run:

```bash
cd /Users/kms/Desktop/realillust/realillust-server
rtk ./gradlew test
```

Expected: all tests pass.

- [ ] **Step 2: Run all frontend checks**

Run:

```bash
cd /Users/kms/Desktop/realillust/realillust-web
rtk pnpm lint
rtk pnpm build
```

Expected: lint and build pass.

- [ ] **Step 3: Search for stale `/api/v1` references in active code**

Run:

```bash
cd /Users/kms/Desktop/realillust
rtk rg '/api/v1|api/v1' realillust-server/src realillust-web/app realillust-web/components realillust-web/lib realillust-web/proxy.ts
```

Expected: no matches in active source code.

- [ ] **Step 4: Record final status**

Run:

```bash
cd /Users/kms/Desktop/realillust/realillust-server
rtk git status --short
cd /Users/kms/Desktop/realillust/realillust-web
rtk git status --short
```

Expected: both worktrees show no uncommitted implementation changes.

If any verification step fails, stop this task and return to the task that introduced the failure. Fix it there, rerun that task's verification command, commit in that task's repository, then rerun Task 9 from Step 1.
