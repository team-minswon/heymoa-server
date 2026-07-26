# User/Auth Core Regression Tests Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 기존 User/Auth 구현에서 데이터 일관성과 인증 경계를 보호하는 핵심 회귀 테스트만 보강한다.

**Architecture:** Refresh와 Logout의 분기·상태 변경은 Kotest/MockK 단위 테스트로 빠르게 검증한다. User 조회, OAuth 신규 가입 원자성, 인증 쿠키 HTTP 계약은 실제 PostgreSQL과 Spring Security를 사용하는 IT/E2E 테스트로 검증한다. 프레임워크·암호화 라이브러리 자체 동작과 계층별 중복 테스트는 만들지 않는다.

**Tech Stack:** Kotlin 2.3, Java 21, Spring Boot 3.5, Spring Security OAuth2 Resource Server, Spring Data JPA, PostgreSQL Testcontainers, Kotest, MockK, JUnit 5, AssertJ, REST Assured

## Global Constraints

- 이 계획은 `2026-07-13-app-21-project-crud.md` 완료 후 실행한다.
- 기존 테스트가 검증하는 분기는 새 파일로 복제하지 않고 assertion을 필요한 만큼만 보강한다.
- 단순 getter/setter, 단순 save/find, JWT/HMAC 라이브러리 자체 동작은 테스트하지 않는다.
- 단위 테스트는 Kotest `DescribeSpec`/MockK를 사용한다.
- 통합/E2E 테스트는 `AbstractIntegrationTest` 또는 `AbstractE2eTest`를 확장한다.
- 통합 테스트 클래스명은 대상 클래스명에 `IT`, E2E는 대상 Controller명에 `E2eTest`를 붙인다.
- 모든 테스트 메서드와 Kotest 스펙 이름은 한글로 작성한다.
- JUnit 검증은 AssertJ `assertThat` 또는 `assertThatThrownBy`를 사용한다.
- 모든 shell 명령은 `rtk`로 시작하고 raw git은 `rtk proxy git`을 사용한다.

---

### Task 1: RefreshTokensService 핵심 분기

**Files:**
- Create: `src/test/kotlin/com/heymoa/auth/application/RefreshTokensServiceTest.kt`

**Interfaces:**
- Consumes: `RefreshTokensService.invoke(RefreshTokensCommand): RefreshTokensResult`, `SessionRepository`, `TokenProvider`, `RefreshTokenGenerator`, `AuthProperties`
- Produces: 성공 회전과 누락·미존재·폐기·만료 거부에 대한 단위 회귀 테스트

- [ ] **Step 1: 성공 시 Session 회전 테스트 작성**

```kotlin
class RefreshTokensServiceTest :
    DescribeSpec({
        val sessionRepository = mockk<SessionRepository>()
        val tokenProvider = mockk<TokenProvider>()
        val refreshTokenGenerator = mockk<RefreshTokenGenerator>()
        val authProperties = mockk<AuthProperties>()
        val refreshProperties = mockk<AuthProperties.RefreshTokenProperties>()
        val service = RefreshTokensService(
            sessionRepository,
            tokenProvider,
            refreshTokenGenerator,
            authProperties,
        )

        beforeEach {
            clearMocks(sessionRepository, tokenProvider, refreshTokenGenerator)
            every { authProperties.refreshToken } returns refreshProperties
            every { refreshProperties.ttl } returns Duration.ofDays(30)
        }

        describe("유효한 리프레시 토큰을 갱신하면") {
            it("세션 토큰과 접속 정보를 회전하고 새 토큰을 반환한다") {
                val session = Session(
                    userId = "0HZX2K7M9Q4AC",
                    token = "old-hash",
                    expiresAt = Instant.now().plusSeconds(3_600),
                )
                every { refreshTokenGenerator.hash("raw-token") } returns "old-hash"
                every { sessionRepository.findByTokenForUpdate("old-hash") } returns session
                every { refreshTokenGenerator.generate() } returns "next-raw-token"
                every { refreshTokenGenerator.hash("next-raw-token") } returns "next-hash"
                every { tokenProvider.issueAccessToken(session.userId) } returns "next-access-token"

                val result = service(
                    RefreshTokensCommand("raw-token", "127.0.0.1", "test-agent"),
                )

                result.accessToken shouldBe "next-access-token"
                result.refreshToken shouldBe "next-raw-token"
                session.token shouldBe "next-hash"
                session.ipAddress shouldBe "127.0.0.1"
                session.userAgent shouldBe "test-agent"
                session.expiresAt shouldBeAfter Instant.now().plus(Duration.ofDays(29))
                verify(exactly = 1) { sessionRepository.findByTokenForUpdate("old-hash") }
            }
        }
    })
```

- [ ] **Step 2: 토큰 거부 분기 테스트를 같은 DescribeSpec에 추가**

```kotlin
describe("리프레시 토큰을 검증하면") {
    it("쿠키가 없으면 거부한다") {
        shouldThrow<InvalidRefreshTokenException> {
            service(RefreshTokensCommand(null, null, null))
        }
        verify(exactly = 0) { sessionRepository.findByTokenForUpdate(any()) }
    }

    it("세션을 찾을 수 없으면 거부한다") {
        every { refreshTokenGenerator.hash("unknown") } returns "unknown-hash"
        every { sessionRepository.findByTokenForUpdate("unknown-hash") } returns null
        shouldThrow<InvalidRefreshTokenException> {
            service(RefreshTokensCommand("unknown", null, null))
        }
    }

    it("폐기된 세션이면 거부한다") {
        val session = Session(
            "0HZX2K7M9Q4AC",
            "revoked-hash",
            Instant.now().plusSeconds(3_600),
            revokedAt = Instant.now(),
        )
        every { refreshTokenGenerator.hash("revoked") } returns "revoked-hash"
        every { sessionRepository.findByTokenForUpdate("revoked-hash") } returns session
        shouldThrow<InvalidRefreshTokenException> {
            service(RefreshTokensCommand("revoked", null, null))
        }
        verify(exactly = 0) { refreshTokenGenerator.generate() }
    }

    it("만료된 세션이면 거부한다") {
        val session = Session(
            "0HZX2K7M9Q4AC",
            "expired-hash",
            Instant.now().minusSeconds(1),
        )
        every { refreshTokenGenerator.hash("expired") } returns "expired-hash"
        every { sessionRepository.findByTokenForUpdate("expired-hash") } returns session
        shouldThrow<InvalidRefreshTokenException> {
            service(RefreshTokensCommand("expired", null, null))
        }
        verify(exactly = 0) { refreshTokenGenerator.generate() }
    }
}
```

- [ ] **Step 3: Refresh 단위 테스트 실행**

Run: `rtk ./gradlew test --tests 'com.heymoa.auth.application.RefreshTokensServiceTest'`

Expected: PASS. A failure indicates an existing Service branch defect; fix only the smallest production behavior required by the approved design.

- [ ] **Step 4: Task 1 커밋**

```bash
rtk proxy git add src/test/kotlin/com/heymoa/auth/application/RefreshTokensServiceTest.kt
rtk proxy git commit -m "test: refresh token 핵심 분기 보강"
```

---

### Task 2: LogoutService 멱등성과 Session 폐기

**Files:**
- Create: `src/test/kotlin/com/heymoa/auth/application/LogoutServiceTest.kt`

**Interfaces:**
- Consumes: `LogoutService.invoke(LogoutCommand)`, `SessionRepository.findByTokenForUpdate`, `Session.revoke`
- Produces: 존재하는 Session 폐기와 누락·미존재 token 멱등 성공 테스트

- [ ] **Step 1: Logout 핵심 테스트 작성**

```kotlin
class LogoutServiceTest :
    DescribeSpec({
        val sessionRepository = mockk<SessionRepository>()
        val refreshTokenGenerator = mockk<RefreshTokenGenerator>()
        val service = LogoutService(sessionRepository, refreshTokenGenerator)

        beforeEach {
            clearMocks(sessionRepository, refreshTokenGenerator)
        }

        describe("로그아웃하면") {
            it("존재하는 세션을 폐기한다") {
                val session = Session(
                    userId = "0HZX2K7M9Q4AC",
                    token = "token-hash",
                    expiresAt = Instant.now().plusSeconds(3_600),
                )
                every { refreshTokenGenerator.hash("raw-token") } returns "token-hash"
                every { sessionRepository.findByTokenForUpdate("token-hash") } returns session

                service(LogoutCommand("raw-token"))

                session.revokedAt.shouldNotBeNull()
            }

            it("리프레시 쿠키가 없어도 성공한다") {
                service(LogoutCommand(null))
                verify(exactly = 0) { refreshTokenGenerator.hash(any()) }
                verify(exactly = 0) { sessionRepository.findByTokenForUpdate(any()) }
            }

            it("대응하는 세션이 없어도 성공한다") {
                every { refreshTokenGenerator.hash("unknown") } returns "unknown-hash"
                every { sessionRepository.findByTokenForUpdate("unknown-hash") } returns null

                service(LogoutCommand("unknown"))

                verify(exactly = 1) { sessionRepository.findByTokenForUpdate("unknown-hash") }
            }
        }
    })
```

- [ ] **Step 2: Logout 단위 테스트 실행**

Run: `rtk ./gradlew test --tests 'com.heymoa.auth.application.LogoutServiceTest'`

Expected: PASS.

- [ ] **Step 3: Task 2 커밋**

```bash
rtk proxy git add src/test/kotlin/com/heymoa/auth/application/LogoutServiceTest.kt
rtk proxy git commit -m "test: logout 멱등성과 세션 폐기 검증"
```

---

### Task 3: 현재 사용자 조회와 인증 경계

**Files:**
- Create: `src/test/kotlin/com/heymoa/user/infra/persistence/UserDaoIT.kt`
- Create: `src/test/kotlin/com/heymoa/user/presentation/api/UserControllerE2eTest.kt`

**Interfaces:**
- Consumes: `UserDao.findCurrentUserInfo`, `GET /v1/users/me`, `TokenProvider`, access-token cookie
- Produces: 자기 사용자 projection, 미존재 사용자 `404`, 인증 누락 `401` 회귀 테스트

- [ ] **Step 1: UserDao projection 통합 테스트 작성**

```kotlin
class UserDaoIT(
    private val userDao: UserDao,
    private val userJpaRepository: UserJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `사용자 ID로 현재 사용자 정보만 조회한다`() {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val target = userJpaRepository.saveAndFlush(
            User("홍길동", "target@example.com", null, requireNotNull(workspace.id)),
        )
        userJpaRepository.saveAndFlush(
            User("다른 사용자", "other@example.com", null, requireNotNull(workspace.id)),
        )

        val result = userDao.findCurrentUserInfo(requireNotNull(target.id))

        assertThat(result).isNotNull
        assertThat(result?.userId).isEqualTo(target.id)
        assertThat(result?.name).isEqualTo("홍길동")
        assertThat(result?.email).isEqualTo("target@example.com")
    }

    @Test
    fun `존재하지 않는 사용자 ID는 조회되지 않는다`() {
        assertThat(userDao.findCurrentUserInfo("0HZX2K7M9Q4AC")).isNull()
    }
}
```

- [ ] **Step 2: User API E2E 테스트 작성**

```kotlin
class UserControllerE2eTest(
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val tokenProvider: TokenProvider,
    private val authProperties: AuthProperties,
) : AbstractE2eTest() {
    @Test
    fun `인증 사용자는 자신의 정보를 조회한다`() {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val user = userJpaRepository.saveAndFlush(
            User("홍길동", "me@example.com", null, requireNotNull(workspace.id)),
        )

        given()
            .cookie(authProperties.accessToken.cookie.name, tokenProvider.issueAccessToken(requireNotNull(user.id)))
            .get("/v1/users/me")
            .then()
            .statusCode(200)
            .body("data.userId", equalTo(user.id))
            .body("data.name", equalTo("홍길동"))
            .body("data.email", equalTo("me@example.com"))
    }

    @Test
    fun `토큰의 사용자가 존재하지 않으면 찾을 수 없음으로 응답한다`() {
        given()
            .cookie(authProperties.accessToken.cookie.name, tokenProvider.issueAccessToken("0HZX2K7M9Q4AC"))
            .get("/v1/users/me")
            .then()
            .statusCode(404)
            .body("error.code", equalTo("USER_NOT_FOUND"))
    }

    @Test
    fun `인증 쿠키가 없으면 현재 사용자 조회를 거부한다`() {
        given()
            .get("/v1/users/me")
            .then()
            .statusCode(401)
            .body("error.code", equalTo("UNAUTHORIZED"))
    }
}
```

- [ ] **Step 3: User IT/E2E 실행**

Run: `rtk ./gradlew test --tests 'com.heymoa.user.infra.persistence.UserDaoIT' --tests 'com.heymoa.user.presentation.api.UserControllerE2eTest'`

Expected: PASS.

- [ ] **Step 4: Task 3 커밋**

```bash
rtk proxy git add src/test/kotlin/com/heymoa/user
rtk proxy git commit -m "test: 현재 사용자 조회와 인증 경계 보강"
```

---

### Task 4: OAuth 신규 가입 원자성과 기존 계정 중복 방지

**Files:**
- Modify: `src/test/kotlin/com/heymoa/auth/application/OAuth2LoginServiceIT.kt`
- Modify: `src/test/kotlin/com/heymoa/auth/application/OAuth2LoginServiceTest.kt`

**Interfaces:**
- Consumes: 기존 `OAuth2LoginService`, `ProvisionGoogleUserHandler`, User/Workspace/WorkspaceMember/Account repositories
- Produces: 신규 가입 성공 구성, 실패 롤백, 기존 계정에서 신규 구성 생략 및 Session 생성 검증

- [ ] **Step 1: 신규 가입 성공 통합 테스트 추가**

Add `io.mockk.slot` and capture the Session saved by the existing `@MockkBean SessionRepository`:

```kotlin
@Test
fun `신규 Google 로그인은 사용자 계정 워크스페이스 멤버십과 세션을 함께 만든다`() {
    val sessionSlot = slot<Session>()
    every { sessionRepository.save(capture(sessionSlot)) } answers { firstArg() }
    val command = OAuth2LoginCommand(
        provider = AccountProvider.GOOGLE,
        providerAccountId = "new-google-account",
        email = "new@example.com",
        name = "신규 사용자",
        image = null,
        ipAddress = "127.0.0.1",
        userAgent = "test-agent",
    )

    oauth2LoginService(command)

    assertThat(userJpaRepository.count()).isEqualTo(1)
    assertThat(workspaceJpaRepository.count()).isEqualTo(1)
    assertThat(workspaceMemberJpaRepository.count()).isEqualTo(1)
    assertThat(accountJpaRepository.count()).isEqualTo(1)
    val user = userJpaRepository.findAll().single()
    val workspace = workspaceJpaRepository.findAll().single()
    val member = workspaceMemberJpaRepository.findAll().single()
    assertThat(user.defaultWorkspaceId).isEqualTo(workspace.id)
    assertThat(member.workspaceId).isEqualTo(workspace.id)
    assertThat(member.userId).isEqualTo(user.id)
    assertThat(member.role).isEqualTo(WorkspaceMemberRole.ADMIN)
    assertThat(sessionSlot.captured.userId).isEqualTo(user.id)
}
```

Keep the existing rollback test unchanged except for imports or shared command extraction. It already proves all persistent signup data rolls back on Session failure.

- [ ] **Step 2: 기존 계정은 Session만 새로 만드는 단위 assertion 추가**

In the existing `연결된 계정이 있으면` context, add:

```kotlin
it("기존 사용자의 새 세션은 저장한다") {
    service(command)

    verify(exactly = 1) {
        sessionRepository.save(match { it.userId == "01USER0000001" })
    }
    verify(exactly = 0) { provisionGoogleUserHandler(any()) }
    verify(exactly = 0) { accountRepository.save(any()) }
}
```

- [ ] **Step 3: OAuth 테스트 실행**

Run: `rtk ./gradlew test --tests 'com.heymoa.auth.application.OAuth2LoginServiceTest' --tests 'com.heymoa.auth.application.OAuth2LoginServiceIT'`

Expected: PASS; success test persists exactly one User/Workspace/Member/Account, rollback test leaves all counts zero.

- [ ] **Step 4: Task 4 커밋**

```bash
rtk proxy git add src/test/kotlin/com/heymoa/auth/application/OAuth2LoginServiceTest.kt src/test/kotlin/com/heymoa/auth/application/OAuth2LoginServiceIT.kt
rtk proxy git commit -m "test: OAuth 신규 가입 원자성 보강"
```

---

### Task 5: AuthController refresh/logout HTTP 계약

**Files:**
- Create: `src/test/kotlin/com/heymoa/auth/presentation/api/AuthControllerE2eTest.kt`

**Interfaces:**
- Consumes: `POST /v1/auth/refresh`, `POST /v1/auth/logout`, `RefreshTokenGenerator`, `SessionJpaRepository`, auth cookie properties
- Produces: 실제 Session 회전·폐기와 Set-Cookie 계약 E2E 검증

- [ ] **Step 1: 유효한 refresh token E2E 테스트 작성**

```kotlin
class AuthControllerE2eTest(
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val sessionJpaRepository: SessionJpaRepository,
    private val refreshTokenGenerator: RefreshTokenGenerator,
    private val authProperties: AuthProperties,
) : AbstractE2eTest() {
    @Test
    fun `유효한 리프레시 쿠키는 세션을 회전하고 인증 쿠키를 다시 발급한다`() {
        val user = saveUser("refresh@example.com")
        val rawToken = "refresh-raw-token"
        val session = sessionJpaRepository.saveAndFlush(
            Session(
                userId = requireNotNull(user.id),
                token = refreshTokenGenerator.hash(rawToken),
                expiresAt = Instant.now().plusSeconds(3_600),
            ),
        )

        val cookies = given()
            .cookie(authProperties.refreshToken.cookie.name, rawToken)
            .header(HttpHeaders.USER_AGENT, "test-agent")
            .post("/v1/auth/refresh")
            .then()
            .statusCode(200)
            .extract().headers().getValues(HttpHeaders.SET_COOKIE)

        assertThat(cookies).anyMatch { it.startsWith("${authProperties.accessToken.cookie.name}=") }
        assertThat(cookies).anyMatch { it.startsWith("${authProperties.refreshToken.cookie.name}=") }
        val rotated = sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow()
        assertThat(rotated.token).isNotEqualTo(refreshTokenGenerator.hash(rawToken))
        assertThat(rotated.userAgent).isEqualTo("test-agent")
    }

    private fun saveUser(email: String): User {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("인증 테스트"))
        return userJpaRepository.saveAndFlush(User("테스트 사용자", email, null, requireNotNull(workspace.id)))
    }
}
```

- [ ] **Step 2: refresh 거부와 logout E2E 테스트 추가**

```kotlin
@Test
fun `리프레시 쿠키가 없으면 잘못된 요청으로 응답한다`() {
    given()
        .post("/v1/auth/refresh")
        .then()
        .statusCode(400)
        .body("error.code", equalTo("BAD_REQUEST"))
}

@Test
fun `로그아웃은 세션을 폐기하고 인증 쿠키를 만료한다`() {
    val user = saveUser("logout@example.com")
    val rawToken = "logout-raw-token"
    val session = sessionJpaRepository.saveAndFlush(
        Session(
            userId = requireNotNull(user.id),
            token = refreshTokenGenerator.hash(rawToken),
            expiresAt = Instant.now().plusSeconds(3_600),
        ),
    )

    val cookies = given()
        .cookie(authProperties.refreshToken.cookie.name, rawToken)
        .post("/v1/auth/logout")
        .then()
        .statusCode(200)
        .extract().headers().getValues(HttpHeaders.SET_COOKIE)

    assertThat(sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow().revokedAt).isNotNull()
    assertThat(cookies).hasSize(2).allMatch { it.contains("Max-Age=0") }
}

@Test
fun `리프레시 쿠키가 없어도 로그아웃은 멱등 성공한다`() {
    given()
        .post("/v1/auth/logout")
        .then()
        .statusCode(200)
        .body("success", equalTo(true))
}
```

- [ ] **Step 3: AuthController E2E 실행**

Run: `rtk ./gradlew test --tests 'com.heymoa.auth.presentation.api.AuthControllerE2eTest'`

Expected: PASS with Session rotation/revocation persisted and two auth cookies emitted.

- [ ] **Step 4: Task 5 커밋**

```bash
rtk proxy git add src/test/kotlin/com/heymoa/auth/presentation/api/AuthControllerE2eTest.kt
rtk proxy git commit -m "test: auth refresh와 logout API 보강"
```

---

### Task 6: User/Auth 전체 회귀 검증

**Files:**
- Modify only if Tasks 1–5 expose an existing defect in the exact User/Auth behavior covered by the design.

**Interfaces:**
- Consumes: complete User/Auth test suite and the Project CRUD implementation
- Produces: formatting-clean, regression-tested branch

- [ ] **Step 1: User/Auth 테스트 전체 실행**

Run: `rtk ./gradlew test --tests 'com.heymoa.auth.*' --tests 'com.heymoa.user.*'`

Expected: PASS.

- [ ] **Step 2: Project 인증 경계 포함 전체 테스트 실행**

Run: `rtk ./gradlew spotlessCheck test`

Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 3: 깨끗한 전체 빌드 실행**

Run: `rtk ./gradlew clean build`

Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 4: diff 위생 확인**

Run: `rtk proxy git diff --check`

Expected: no output.

- [ ] **Step 5: 검증 중 최소 production 수정이 있었다면 커밋**

```bash
rtk proxy git add src/main src/test
rtk proxy git commit -m "fix: User Auth 핵심 회귀 오류 수정"
```

Skip this commit only when `rtk proxy git status --short` has no implementation changes.
