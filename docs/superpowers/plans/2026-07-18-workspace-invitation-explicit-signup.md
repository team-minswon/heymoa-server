# 워크스페이스 초대와 명시적 신규 가입 구현 계획

> **실행 시 필수:** `superpowers:test-driven-development`로 각 단계의 실패 테스트부터 작성하고, 완료 주장 전 `superpowers:verification-before-completion`을 사용한다. 현재 문서는 계획만 다루며 구현은 별도 승인 후 시작한다.

**목표:** 영속 `WorkspaceInvitation`과 일회성 `SignupTicket`을 도입하고, Google OAuth 성공을 기존 사용자 로그인과 신규 사용자 가입 대기로 분리한다. 신규 사용자는 가입 확인 API를 명시적으로 호출해야 User, Account, 개인 Workspace, OWNER 멤버십, Session이 하나의 트랜잭션으로 생성된다.

**아키텍처:** `com.heymoa.invitation`을 독립 기능 패키지로 두고, SignupTicket과 가입 API는 `auth`가 소유한다. 모든 유스케이스는 단일 목적 `Service`로 구현하며 공통 조율은 `Handler`에 둔다. 호출 방향은 `Service -> Handler -> Repository/Infra`이고 Service 간 호출은 금지한다. 원문 토큰은 응답 또는 HttpOnly 쿠키에만 존재하며 DB에는 각기 다른 비밀키로 계산한 HMAC-SHA-256 digest만 저장한다.

**기술:** Kotlin 2.3, Spring Boot 3.5, Spring Security OAuth2, Spring Data JPA, PostgreSQL, Flyway, Hypersistence TSID, Kotest/MockK, JUnit 5/AssertJ, Testcontainers, Spring REST Docs, `restdocs-api-spec`.

---

## 구현 전에 지킬 경계

- 이 계획에는 초대 생성·목록·Preview·수락·거절·취소·재발송 HTTP API와 실제 멤버십 생성이 포함되지 않는다. 이번 이슈에서는 그 API가 사용할 도메인·저장소·토큰 기반까지만 만든다.
- 이메일 Outbox/Delivery/Worker, Notification, AuditLog, rate limit, 정리 Worker도 후속 이슈다.
- 기존 사용자는 지금처럼 즉시 로그인한다. 신규 사용자는 OAuth 성공만으로 어떠한 가입 데이터도 생성하지 않는다.
- 초대가 연결된 신규 사용자의 가입이 끝나도 초대를 자동 수락하지 않는다. 응답의 `invitationId`로 프론트가 인증된 초대 화면으로 이동한다.
- 모든 외부 ID는 13자리 TSID 문자열이다. 원문 Invitation token과 SignupTicket token은 로그·예외·DTO의 디버그 출력에 넣지 않는다.

## Task 1: V4 스키마와 DB 불변식 구축

**Files**

- Create: `src/main/resources/db/migration/V4__add_workspace_invitations_and_signup_tickets.sql`
- Modify: `src/test/kotlin/com/heymoa/support/InitialSchemaIT.kt`

### 1. 실패하는 스키마 통합 테스트 작성

`InitialSchemaIT`에 다음 검증을 추가한다.

```kotlin
@Test
fun `워크스페이스 초대와 가입 티켓 스키마를 생성한다`() {
    assertThat(tableNames()).contains("workspace_invitations", "signup_tickets")
    assertThat(columnType("workspace_invitations", "id")).isEqualTo("character varying")
    assertThat(columnLength("workspace_invitations", "id")).isEqualTo(13)
    assertThat(columnLength("signup_tickets", "id")).isEqualTo(13)
    assertThat(indexNames("workspace_invitations"))
        .contains("uk_workspace_invitations_pending_workspace_email")
    assertThat(uniqueConstraintNames("signup_tickets"))
        .contains("uk_signup_tickets_provider_account", "uk_signup_tickets_token_digest")
}
```

같은 테스트 클래스의 기존 JDBC helper 스타일을 재사용해 다음 DB 실패도 AssertJ로 확인한다.

```kotlin
@Test
fun `한 워크스페이스와 이메일에는 PENDING 초대가 하나만 존재한다`() {
    insertInvitation(status = "PENDING", email = "invitee@example.com")

    assertThatThrownBy {
        insertInvitation(status = "PENDING", email = "invitee@example.com")
    }.isInstanceOf(DataIntegrityViolationException::class.java)
}

@Test
fun `종료된 초대가 있으면 같은 이메일로 새 PENDING 초대를 만들 수 있다`() {
    insertInvitation(status = "EXPIRED", email = "invitee@example.com")
    insertInvitation(status = "PENDING", email = "invitee@example.com")
}

@Test
fun `초대 역할과 상태 및 토큰 버전 제약을 DB에서도 검증한다`() {
    assertThatThrownBy { insertInvitation(role = "OWNER") }
        .isInstanceOf(DataIntegrityViolationException::class.java)
    assertThatThrownBy { insertInvitation(status = "UNKNOWN") }
        .isInstanceOf(DataIntegrityViolationException::class.java)
    assertThatThrownBy { insertInvitation(tokenVersion = 0) }
        .isInstanceOf(DataIntegrityViolationException::class.java)
}
```

실행하여 V4가 없어서 실패하는지 확인한다.

```bash
./gradlew test --tests com.heymoa.support.InitialSchemaIT
```

### 2. V4 마이그레이션 작성

```sql
CREATE TABLE workspace_invitations
(
  id               VARCHAR(13)  NOT NULL,
  workspace_id     VARCHAR(13)  NOT NULL,
  inviter_user_id  VARCHAR(13)  NOT NULL,
  invitee_email    VARCHAR(320) NOT NULL,
  role             VARCHAR(20)  NOT NULL,
  status           VARCHAR(20)  NOT NULL,
  token_digest     VARCHAR(64)  NOT NULL,
  token_version    INTEGER      NOT NULL,
  expires_at       TIMESTAMPTZ  NOT NULL,
  resolved_at      TIMESTAMPTZ,
  created_at       TIMESTAMPTZ  NOT NULL,
  updated_at       TIMESTAMPTZ  NOT NULL,
  CONSTRAINT pk_workspace_invitations PRIMARY KEY (id),
  CONSTRAINT fk_workspace_invitations_workspace
    FOREIGN KEY (workspace_id) REFERENCES workspaces (id),
  CONSTRAINT fk_workspace_invitations_inviter
    FOREIGN KEY (inviter_user_id) REFERENCES users (id),
  CONSTRAINT uk_workspace_invitations_token_digest UNIQUE (token_digest),
  CONSTRAINT ck_workspace_invitations_role CHECK (role IN ('ADMIN', 'MEMBER')),
  CONSTRAINT ck_workspace_invitations_status
    CHECK (status IN ('PENDING', 'ACCEPTED', 'REJECTED', 'CANCELED', 'EXPIRED')),
  CONSTRAINT ck_workspace_invitations_token_version CHECK (token_version >= 1),
  CONSTRAINT ck_workspace_invitations_resolution
    CHECK ((status = 'PENDING' AND resolved_at IS NULL) OR
           (status <> 'PENDING' AND resolved_at IS NOT NULL))
);

CREATE UNIQUE INDEX uk_workspace_invitations_pending_workspace_email
  ON workspace_invitations (workspace_id, invitee_email)
  WHERE status = 'PENDING';

CREATE INDEX idx_workspace_invitations_workspace_created
  ON workspace_invitations (workspace_id, created_at DESC);

CREATE TABLE signup_tickets
(
  id                   VARCHAR(13)  NOT NULL,
  provider             VARCHAR(20)  NOT NULL,
  provider_account_id  VARCHAR(255) NOT NULL,
  email                VARCHAR(320) NOT NULL,
  name                 VARCHAR(100) NOT NULL,
  image                VARCHAR(2048),
  invitation_id        VARCHAR(13),
  token_digest         VARCHAR(64)  NOT NULL,
  token_version        INTEGER      NOT NULL,
  expires_at           TIMESTAMPTZ  NOT NULL,
  consumed_at          TIMESTAMPTZ,
  created_at           TIMESTAMPTZ  NOT NULL,
  updated_at           TIMESTAMPTZ  NOT NULL,
  CONSTRAINT pk_signup_tickets PRIMARY KEY (id),
  CONSTRAINT fk_signup_tickets_invitation
    FOREIGN KEY (invitation_id) REFERENCES workspace_invitations (id),
  CONSTRAINT uk_signup_tickets_token_digest UNIQUE (token_digest),
  CONSTRAINT uk_signup_tickets_provider_account UNIQUE (provider, provider_account_id),
  CONSTRAINT ck_signup_tickets_provider CHECK (provider IN ('GOOGLE')),
  CONSTRAINT ck_signup_tickets_token_version CHECK (token_version >= 1)
);

-- 이후 비교와 저장이 모두 trim + Locale.ROOT lowercase 규칙을 따르도록
-- 기존 데이터도 정규화하고 DB에서 정규형을 강제한다.
UPDATE users SET email = lower(btrim(email));

ALTER TABLE users
  ADD CONSTRAINT ck_users_email_normalized CHECK (email = lower(btrim(email)));
```

`ON DELETE` 동작은 명시하지 않아 기본 `RESTRICT`를 유지한다. 가입 흐름이 참조하는 Invitation이 임의로 물리 삭제되지 않게 하고, 30일 정리 Worker를 만들 때 SignupTicket 정리 순서를 명시적으로 다루기 위함이다.

마이그레이션 전에 `lower(btrim(email))` 기준 중복이 존재하면 기존 `uk_users_email` 때문에 UPDATE가 실패한다. 이는 서로 다른 계정을 자동 병합하지 않기 위한 의도된 중단이다. 배포 전 다음 진단 쿼리를 실행하고 결과가 있으면 운영자가 계정 연결 정책을 결정해야 하며, 마이그레이션에서 임의 삭제·병합하지 않는다.

```sql
SELECT lower(btrim(email)) AS normalized_email, count(*)
FROM users
GROUP BY lower(btrim(email))
HAVING count(*) > 1;
```

### 3. 스키마 테스트 통과 및 커밋

```bash
./gradlew test --tests com.heymoa.support.InitialSchemaIT
git add src/main/resources/db/migration/V4__add_workspace_invitations_and_signup_tickets.sql src/test/kotlin/com/heymoa/support/InitialSchemaIT.kt
git commit -m "feat: add invitation and signup ticket schema"
```

## Task 2: 이메일 정규화와 불투명 토큰 공통 기반

**Files**

- Create: `src/main/kotlin/com/heymoa/common/application/EmailNormalizer.kt`
- Create: `src/main/kotlin/com/heymoa/common/application/OpaqueTokenCodec.kt`
- Create: `src/main/kotlin/com/heymoa/common/application/IssuedOpaqueToken.kt`
- Create: `src/test/kotlin/com/heymoa/common/application/EmailNormalizerTest.kt`
- Create: `src/test/kotlin/com/heymoa/common/application/OpaqueTokenCodecTest.kt`
- Modify: `src/main/kotlin/com/heymoa/auth/application/RefreshTokenGenerator.kt`

### 1. 실패하는 단위 테스트 작성

```kotlin
class EmailNormalizerTest : DescribeSpec({
    describe("이메일 정규화") {
        it("앞뒤 공백을 제거하고 Locale ROOT 기준 소문자로 바꾼다") {
            EmailNormalizer.normalize("  USER@EXAMPLE.COM  ") shouldBe "user@example.com"
        }
    }
})

class OpaqueTokenCodecTest : DescribeSpec({
    describe("불투명 토큰") {
        it("256비트 원문과 HMAC SHA-256 digest를 만든다") {
            val codec = OpaqueTokenCodec(SecureRandom())
            val issued = codec.issue("test-secret-at-least-32-bytes-long")

            Base64.getUrlDecoder().decode(issued.rawValue).size shouldBe 32
            issued.digest shouldBe codec.digest(issued.rawValue, "test-secret-at-least-32-bytes-long")
            issued.digest shouldHaveSize 64
        }

        it("발급할 때마다 다른 원문을 만든다") {
            val codec = OpaqueTokenCodec(SecureRandom())
            codec.issue("test-secret-at-least-32-bytes-long").rawValue shouldNotBe
                codec.issue("test-secret-at-least-32-bytes-long").rawValue
        }
    }
})
```

```bash
./gradlew test --tests 'com.heymoa.common.application.*'
```

### 2. 최소 구현

```kotlin
data class IssuedOpaqueToken(
    val rawValue: String,
    val digest: String,
)

object EmailNormalizer {
    fun normalize(value: String): String = value.trim().lowercase(Locale.ROOT)
}

@Component
class OpaqueTokenCodec(
    private val secureRandom: SecureRandom = SecureRandom(),
) {
    fun issue(hashSecret: String): IssuedOpaqueToken {
        val bytes = ByteArray(TOKEN_BYTES)
        secureRandom.nextBytes(bytes)
        val rawValue = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        return IssuedOpaqueToken(rawValue, digest(rawValue, hashSecret))
    }

    fun digest(rawValue: String, hashSecret: String): String {
        val mac = Mac.getInstance(HMAC_ALGORITHM)
        mac.init(SecretKeySpec(hashSecret.toByteArray(Charsets.UTF_8), HMAC_ALGORITHM))
        return mac.doFinal(rawValue.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val TOKEN_BYTES = 32
        const val HMAC_ALGORITHM = "HmacSHA256"
    }
}
```

`RefreshTokenGenerator`는 공개 API를 유지하고 내부 중복만 제거한다.

```kotlin
@Component
class RefreshTokenGenerator(
    private val authProperties: AuthProperties,
    private val opaqueTokenCodec: OpaqueTokenCodec,
) {
    fun generate(): String = opaqueTokenCodec.issue(authProperties.refreshToken.hashSecret).rawValue

    fun hash(rawToken: String): String =
        opaqueTokenCodec.digest(rawToken, authProperties.refreshToken.hashSecret)
}
```

### 3. 회귀 테스트 및 커밋

```bash
./gradlew test --tests 'com.heymoa.common.application.*' --tests 'com.heymoa.auth.application.*Refresh*'
git add src/main/kotlin/com/heymoa/common/application src/test/kotlin/com/heymoa/common/application src/main/kotlin/com/heymoa/auth/application/RefreshTokenGenerator.kt
git commit -m "refactor: centralize opaque token security"
```

## Task 3: WorkspaceInvitation 도메인과 저장소

**Files**

- Create: `src/main/kotlin/com/heymoa/invitation/domain/WorkspaceInvitation.kt`
- Create: `src/main/kotlin/com/heymoa/invitation/domain/WorkspaceInvitationRole.kt`
- Create: `src/main/kotlin/com/heymoa/invitation/domain/WorkspaceInvitationStatus.kt`
- Create: `src/main/kotlin/com/heymoa/invitation/application/WorkspaceInvitationRepository.kt`
- Create: `src/main/kotlin/com/heymoa/invitation/application/InvitationTokenHandler.kt`
- Create: `src/main/kotlin/com/heymoa/invitation/infra/InvitationProperties.kt`
- Create: `src/main/kotlin/com/heymoa/invitation/infra/persistence/WorkspaceInvitationJpaRepository.kt`
- Create: `src/main/kotlin/com/heymoa/invitation/infra/persistence/WorkspaceInvitationRepositoryImpl.kt`
- Create: `src/test/kotlin/com/heymoa/invitation/domain/WorkspaceInvitationTest.kt`
- Create: `src/test/kotlin/com/heymoa/invitation/infra/persistence/WorkspaceInvitationRepositoryIT.kt`
- Modify: `src/main/resources/application.yml`
- Modify: `src/main/resources/application-local.yml`
- Modify: `src/main/resources/application-prod.yml`
- Modify: `src/test/resources/application-test.yml`

### 1. 상태 전이 실패 테스트 작성

고정 `Instant`를 직접 전달해 wall clock 의존성을 제거한다.

```kotlin
class WorkspaceInvitationTest : DescribeSpec({
    val now = Instant.parse("2026-07-18T00:00:00Z")

    describe("워크스페이스 초대 생성") {
        it("이메일을 정규화하고 7일 PENDING 초대를 만든다") {
            val invitation = WorkspaceInvitation.create(
                workspaceId = "0HZX8Y7K6M5N4",
                inviterUserId = "0HZX8Y7K6M5N5",
                inviteeEmail = " Invitee@Example.COM ",
                role = WorkspaceInvitationRole.ADMIN,
                tokenDigest = "a".repeat(64),
                now = now,
                ttl = Duration.ofDays(7),
            )

            invitation.inviteeEmail shouldBe "invitee@example.com"
            invitation.status shouldBe WorkspaceInvitationStatus.PENDING
            invitation.tokenVersion shouldBe 1
            invitation.expiresAt shouldBe now.plus(Duration.ofDays(7))
            invitation.resolvedAt shouldBe null
        }

        it("초대 역할은 ADMIN 또는 MEMBER다") {
            WorkspaceInvitationRole.entries shouldContainExactly
                listOf(WorkspaceInvitationRole.ADMIN, WorkspaceInvitationRole.MEMBER)
        }
    }

    describe("상태 전이") {
        it("PENDING 초대를 수락하면 ACCEPTED와 resolvedAt을 기록한다") {
            val invitation = invitation()
            invitation.accept(now.plusSeconds(1))
            invitation.status shouldBe WorkspaceInvitationStatus.ACCEPTED
            invitation.resolvedAt shouldBe now.plusSeconds(1)
        }

        it("만료 시간이 지나면 먼저 EXPIRED로 바꾸고 후속 전이를 막는다") {
            val invitation = invitation(ttl = Duration.ofSeconds(1))
            invitation.expireIfNeeded(now.plusSeconds(2)) shouldBe true
            shouldThrow<IllegalStateException> { invitation.accept(now.plusSeconds(2)) }
        }

        it("재발송은 digest와 만료를 교체하고 버전을 증가시킨다") {
            val invitation = invitation()
            invitation.rotateToken("b".repeat(64), now.plusSeconds(30), Duration.ofDays(7))
            invitation.tokenDigest shouldBe "b".repeat(64)
            invitation.tokenVersion shouldBe 2
            invitation.expiresAt shouldBe now.plusSeconds(30).plus(Duration.ofDays(7))
        }

        it("종료 상태의 재발송을 거부한다") {
            val invitation = invitation().also { it.cancel(now.plusSeconds(1)) }
            shouldThrow<IllegalStateException> {
                invitation.rotateToken("b".repeat(64), now.plusSeconds(2), Duration.ofDays(7))
            }
        }
    }
})
```

### 2. 엔티티와 상태 구현

```kotlin
enum class WorkspaceInvitationRole { ADMIN, MEMBER }
enum class WorkspaceInvitationStatus { PENDING, ACCEPTED, REJECTED, CANCELED, EXPIRED }
```

`WorkspaceInvitation`은 private 주 생성자와 `create` 정적 팩토리를 사용한다. JPA 프로퍼티는 `protected set`으로 제한한다. 다음 공개 도메인 API만 제공한다.

```kotlin
companion object {
    fun create(
        workspaceId: String,
        inviterUserId: String,
        inviteeEmail: String,
        role: WorkspaceInvitationRole,
        tokenDigest: String,
        now: Instant,
        ttl: Duration,
    ): WorkspaceInvitation
}

fun expireIfNeeded(now: Instant): Boolean
fun accept(now: Instant)
fun reject(now: Instant)
fun cancel(now: Instant)
fun rotateToken(newTokenDigest: String, now: Instant, ttl: Duration)
```

모든 명령 메서드의 첫 줄에서 `expireIfNeeded(now)`를 실행하고, 이후에도 PENDING이 아니면 `IllegalStateException`을 던진다. `rotateToken`은 `tokenVersion += 1`, `expiresAt = now.plus(ttl)`만 변경하고 `resolvedAt`은 null로 유지한다.

### 3. 토큰 Handler와 설정 구현

```kotlin
@ConfigurationProperties(prefix = "invitation")
data class InvitationProperties(
    val ttl: Duration,
    val tokenHashSecret: String,
)

@Component
class InvitationTokenHandler(
    private val properties: InvitationProperties,
    private val codec: OpaqueTokenCodec,
) {
    fun issue(): IssuedOpaqueToken = codec.issue(properties.tokenHashSecret)
    fun digest(rawToken: String): String = codec.digest(rawToken, properties.tokenHashSecret)
}
```

설정 키는 다음처럼 고정한다.

```yaml
invitation:
  ttl: 7d
  token-hash-secret: ${INVITATION_TOKEN_HASH_SECRET}
```

local/test에는 개발·테스트 전용 32바이트 이상 값을, prod에는 환경 변수만 둔다.

### 4. Repository port와 잠금 조회 구현

```kotlin
interface WorkspaceInvitationRepository {
    fun save(invitation: WorkspaceInvitation): WorkspaceInvitation
    fun findById(id: String): WorkspaceInvitation?
    fun findByIdForUpdate(id: String): WorkspaceInvitation?
    fun findByTokenDigest(tokenDigest: String): WorkspaceInvitation?
    fun findByTokenDigestForUpdate(tokenDigest: String): WorkspaceInvitation?
    fun findPendingByWorkspaceIdAndInviteeEmailForUpdate(
        workspaceId: String,
        inviteeEmail: String,
    ): WorkspaceInvitation?
}
```

`WorkspaceInvitationJpaRepository`의 세 잠금 메서드에는 `@Lock(LockModeType.PESSIMISTIC_WRITE)`와 명시적 JPQL `@Query`를 사용한다. 공개 Preview가 사용할 digest 조회는 무잠금이다.

### 5. Repository 통합 테스트

```kotlin
@Test
fun `초대를 저장하고 digest로 조회한다`() { /* 모든 필드 round-trip 검증 */ }

@Test
fun `같은 워크스페이스와 정규화 이메일의 PENDING 중복은 DB에서 거부한다`() {
    repository.saveAndFlush(invitation(email = "invitee@example.com"))
    assertThatThrownBy {
        repository.saveAndFlush(invitation(email = "invitee@example.com", digest = "b".repeat(64)))
    }.isInstanceOf(DataIntegrityViolationException::class.java)
}

@Test
fun `토큰 회전 후 이전 digest로 조회되지 않는다`() { /* rotate, flush, clear 후 양쪽 digest 검증 */ }
```

### 6. 테스트 및 커밋

```bash
./gradlew test --tests 'com.heymoa.invitation.*'
git add src/main/kotlin/com/heymoa/invitation src/test/kotlin/com/heymoa/invitation src/main/resources/application.yml src/main/resources/application-local.yml src/main/resources/application-prod.yml src/test/resources/application-test.yml
git commit -m "feat: add workspace invitation domain"
```

## Task 4: SignupTicket 도메인·저장소·발급 조율

**Files**

- Create: `src/main/kotlin/com/heymoa/auth/domain/SignupTicket.kt`
- Create: `src/main/kotlin/com/heymoa/auth/domain/SignupTicketState.kt`
- Create: `src/main/kotlin/com/heymoa/auth/application/SignupTicketRepository.kt`
- Create: `src/main/kotlin/com/heymoa/auth/application/SignupTicketTokenHandler.kt`
- Create: `src/main/kotlin/com/heymoa/auth/application/IssueSignupTicketHandler.kt`
- Create: `src/main/kotlin/com/heymoa/auth/application/dto/IssueSignupTicketCommand.kt`
- Create: `src/main/kotlin/com/heymoa/auth/application/dto/IssuedSignupTicket.kt`
- Create: `src/main/kotlin/com/heymoa/auth/infra/persistence/SignupTicketJpaRepository.kt`
- Create: `src/main/kotlin/com/heymoa/auth/infra/persistence/SignupTicketRepositoryImpl.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/security/AuthProperties.kt`
- Modify: `src/main/resources/application.yml`
- Modify: `src/main/resources/application-local.yml`
- Modify: `src/main/resources/application-prod.yml`
- Modify: `src/test/resources/application-test.yml`
- Create: `src/test/kotlin/com/heymoa/auth/domain/SignupTicketTest.kt`
- Create: `src/test/kotlin/com/heymoa/auth/application/IssueSignupTicketHandlerTest.kt`
- Create: `src/test/kotlin/com/heymoa/auth/infra/persistence/SignupTicketRepositoryIT.kt`

### 1. 도메인과 회전 실패 테스트

```kotlin
class SignupTicketTest : DescribeSpec({
    val now = Instant.parse("2026-07-18T00:00:00Z")

    it("정규화된 Google 정보로 10분 티켓을 만든다") {
        val ticket = SignupTicket.create(
            provider = AccountProvider.GOOGLE,
            providerAccountId = "google-sub",
            email = " USER@EXAMPLE.COM ",
            name = "사용자",
            image = null,
            invitationId = "0HZX8Y7K6M5N4",
            tokenDigest = "a".repeat(64),
            now = now,
            ttl = Duration.ofMinutes(10),
        )
        ticket.email shouldBe "user@example.com"
        ticket.tokenVersion shouldBe 1
        ticket.consumedAt shouldBe null
    }

    it("재인증은 같은 티켓의 profile digest invitation 만료와 버전을 갱신한다") { /* rotate 결과 검증 */ }
    it("만료 티켓 상태를 EXPIRED로 판정한다") { /* stateAt(now + 11m) */ }
    it("소비된 티켓 상태를 CONSUMED로 판정한다") { /* consume 후 stateAt */ }
})
```

도메인 API는 다음으로 제한한다.

```kotlin
companion object {
    fun create(
        provider: AccountProvider,
        providerAccountId: String,
        email: String,
        name: String,
        image: String?,
        invitationId: String?,
        tokenDigest: String,
        now: Instant,
        ttl: Duration,
    ): SignupTicket
}

fun rotate(
    email: String,
    name: String,
    image: String?,
    invitationId: String?,
    newTokenDigest: String,
    now: Instant,
    ttl: Duration,
)
fun stateAt(now: Instant): SignupTicketState
fun consume(now: Instant)
```

```kotlin
enum class SignupTicketState { USABLE, EXPIRED, CONSUMED }
```

`stateAt`은 `consumedAt != null`을 먼저 검사하고, 그다음 `!now.isBefore(expiresAt)`이면 EXPIRED, 아니면 USABLE을 반환한다. `consume`은 USABLE 상태에서만 `consumedAt`을 기록하며, application Service는 상태를 `ExpiredSignupTicketException`과 `ConsumedSignupTicketException`으로 번역한다. 외부 token 값은 예외 메시지에 넣지 않는다.

### 2. 설정과 토큰 Handler

`AuthProperties`에 다음을 추가한다.

```kotlin
val signupTicket: SignupTicketProperties,

data class SignupTicketProperties(
    val ttl: Duration,
    val hashSecret: String,
    val cookie: CookieProperties,
)
```

```yaml
auth:
  signup-ticket:
    ttl: 10m
    hash-secret: ${SIGNUP_TICKET_HASH_SECRET}
    cookie:
      name: signup_ticket
      path: /v1/auth/signup
      domain:
      same-site: Lax
      secure: true
      http-only: true
```

Invitation과 다른 secret 환경 변수를 사용한다.

### 3. Repository와 발급 Handler

```kotlin
interface SignupTicketRepository {
    fun save(ticket: SignupTicket): SignupTicket
    fun findByTokenDigest(tokenDigest: String): SignupTicket?
    fun findByTokenDigestForUpdate(tokenDigest: String): SignupTicket?
    fun findByProviderAndProviderAccountIdForUpdate(
        provider: AccountProvider,
        providerAccountId: String,
    ): SignupTicket?
}
```

```kotlin
data class IssueSignupTicketCommand(
    val provider: AccountProvider,
    val providerAccountId: String,
    val email: String,
    val name: String,
    val image: String?,
    val invitationId: String?,
)

data class IssuedSignupTicket(
    val rawToken: String,
    val ticketId: String,
)
```

`IssueSignupTicketHandler`는 Service가 아니며 호출자의 트랜잭션에 참여한다.

```kotlin
@Component
class IssueSignupTicketHandler(
    private val repository: SignupTicketRepository,
    private val tokenHandler: SignupTicketTokenHandler,
    private val authProperties: AuthProperties,
    private val clock: Clock,
) {
    operator fun invoke(command: IssueSignupTicketCommand): IssuedSignupTicket {
        val now = clock.instant()
        val issued = tokenHandler.issue()
        val existing = repository.findByProviderAndProviderAccountIdForUpdate(
            command.provider,
            command.providerAccountId,
        )
        val ticket = existing?.apply {
            rotate(
                command.email, command.name, command.image, command.invitationId,
                issued.digest, now, authProperties.signupTicket.ttl,
            )
        } ?: SignupTicket.create(
            command.provider, command.providerAccountId, command.email, command.name,
            command.image, command.invitationId, issued.digest, now,
            authProperties.signupTicket.ttl,
        )
        val saved = repository.save(ticket)
        return IssuedSignupTicket(issued.rawValue, requireNotNull(saved.id))
    }
}
```

### 4. 통합 테스트와 커밋

- 같은 provider/account로 두 번 발급하면 row 수는 1, tokenVersion은 2, 이전 digest는 조회 불가여야 한다.
- 만료되거나 소비된 티켓도 재-OAuth 발급 시 같은 행에서 새 10분 티켓으로 회전해야 한다.
- digest 잠금 조회와 provider/account 잠금 조회가 실제 트랜잭션에서 동작해야 한다.

```bash
./gradlew test --tests 'com.heymoa.auth.domain.SignupTicketTest' --tests 'com.heymoa.auth.application.IssueSignupTicketHandlerTest' --tests 'com.heymoa.auth.infra.persistence.SignupTicketRepositoryIT'
git add src/main/kotlin/com/heymoa/auth src/test/kotlin/com/heymoa/auth src/main/kotlin/com/heymoa/common/presentation/api/security/AuthProperties.kt src/main/resources src/test/resources/application-test.yml
git commit -m "feat: add persistent signup ticket"
```

## Task 5: Google OAuth를 기존 로그인과 가입 대기로 분리

**Files**

- Modify: `src/main/kotlin/com/heymoa/auth/application/dto/OAuth2LoginCommand.kt`
- Replace: `src/main/kotlin/com/heymoa/auth/application/dto/OAuth2LoginResult.kt`
- Modify: `src/main/kotlin/com/heymoa/auth/application/OAuth2LoginService.kt`
- Modify: `src/main/kotlin/com/heymoa/auth/application/AccountRepository.kt`
- Modify: `src/main/kotlin/com/heymoa/auth/infra/persistence/AccountJpaRepository.kt`
- Modify: `src/main/kotlin/com/heymoa/auth/infra/persistence/AccountRepositoryImpl.kt`
- Modify: `src/main/kotlin/com/heymoa/user/application/UserRepository.kt`
- Modify: `src/main/kotlin/com/heymoa/user/infra/persistence/UserJpaRepository.kt`
- Modify: `src/main/kotlin/com/heymoa/user/infra/persistence/UserRepositoryImpl.kt`
- Create: `src/main/kotlin/com/heymoa/auth/application/InvitationReturnToParser.kt`
- Create: `src/main/kotlin/com/heymoa/auth/application/exception/GoogleEmailNotVerifiedException.kt`
- Create: `src/main/kotlin/com/heymoa/auth/application/exception/EmailAlreadyRegisteredException.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/security/oauth2/OAuth2AuthenticationSuccessHandler.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/security/oauth2/OAuth2AuthenticationFailureHandler.kt`
- Create: `src/main/kotlin/com/heymoa/common/presentation/api/security/oauth2/OAuth2FailureRedirectHandler.kt`
- Modify: `src/main/kotlin/com/heymoa/auth/presentation/api/AuthCookieWriter.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/response/AppErrorType.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/GlobalExceptionHandler.kt`
- Modify: `src/test/kotlin/com/heymoa/auth/application/OAuth2LoginServiceTest.kt`
- Modify: `src/test/kotlin/com/heymoa/auth/application/OAuth2LoginServiceIT.kt`
- Create: `src/test/kotlin/com/heymoa/auth/application/InvitationReturnToParserTest.kt`
- Create: `src/test/kotlin/com/heymoa/common/presentation/api/security/oauth2/OAuth2AuthenticationSuccessHandlerTest.kt`

### 1. 결과 타입과 command 테스트부터 변경

```kotlin
sealed interface OAuth2LoginResult {
    data class Authenticated(
        val accessToken: String,
        val refreshToken: String,
        val returnTo: String,
    ) : OAuth2LoginResult

    data class SignupRequired(
        val signupTicket: String,
        val redirectPath: String = "/signup/confirm",
    ) : OAuth2LoginResult
}
```

```kotlin
data class OAuth2LoginCommand(
    val provider: AccountProvider,
    val providerAccountId: String,
    val email: String,
    val emailVerified: Boolean,
    val name: String,
    val image: String?,
    val ipAddress: String?,
    val userAgent: String?,
    val returnTo: String,
)
```

다음 분기를 실패 테스트로 고정한다.

```kotlin
it("기존 Account는 Session을 만들고 Authenticated를 반환한다") { /* token과 returnTo 검증 */ }
it("신규 Account는 가입 데이터를 만들지 않고 SignupRequired를 반환한다") { /* ticket handler만 호출 */ }
it("검증되지 않은 Google 이메일은 신규와 기존 모두 거부한다") { /* GOOGLE_EMAIL_NOT_VERIFIED */ }
it("provider account는 없지만 같은 이메일 User가 있으면 자동 연결하지 않는다") { /* EMAIL_ALREADY_REGISTERED */ }
it("신규 사용자 returnTo가 정확한 초대 경로이면 Invitation ID를 티켓에 연결한다") { /* parser 결과 */ }
it("일반 returnTo는 티켓 invitationId를 null로 둔다") { /* signup은 계속 가능 */ }
```

### 2. returnTo parser 구현

```kotlin
@Component
class InvitationReturnToParser {
    fun parseInvitationId(returnTo: String): String? =
        INVITATION_PATH.matchEntire(returnTo)?.groupValues?.get(1)

    private companion object {
        val INVITATION_PATH = Regex("^/invitations/([0-9A-HJKMNP-TV-Z]{13})$")
    }
}
```

정규식은 TSID의 Crockford Base32 문자셋을 정확히 허용한다. 경로가 정확히 일치하지 않으면 예외 대신 null로 처리하여 일반 가입을 막지 않는다.

Repository port에는 경쟁 상태 사전 검사에 필요한 메서드를 추가하고 infra는 Spring Data의 명시적 query로 구현한다.

```kotlin
// UserRepository
fun existsByNormalizedEmail(email: String): Boolean

// AccountRepository
fun existsByProviderIdAndAccountId(provider: AccountProvider, accountId: String): Boolean
```

`existsByNormalizedEmail` JPQL은 `lower(trim(u.email)) = :email`을 사용한다. 저장되는 신규 이메일은 이미 정규형이고 V4 check constraint도 이를 강제하지만, 마이그레이션 전 생성된 데이터와 테스트 fixture에도 비교 규칙을 동일하게 적용하기 위해 메서드 이름만으로 파생하지 않는다.

### 3. OAuth2LoginService 최소 변경

처리 순서를 다음으로 고정한다.

```kotlin
@Transactional
operator fun invoke(command: OAuth2LoginCommand): OAuth2LoginResult {
    if (!command.emailVerified) throw GoogleEmailNotVerifiedException()

    val normalizedEmail = EmailNormalizer.normalize(command.email)
    val account = accountRepository.findByProviderIdAndAccountId(
        command.provider,
        command.providerAccountId,
    )

    if (account == null) {
        if (userRepository.existsByNormalizedEmail(normalizedEmail)) {
            throw EmailAlreadyRegisteredException()
        }
        val ticket = issueSignupTicketHandler(
            IssueSignupTicketCommand(
                command.provider,
                command.providerAccountId,
                normalizedEmail,
                command.name,
                command.image,
                invitationReturnToParser.parseInvitationId(command.returnTo),
            ),
        )
        return OAuth2LoginResult.SignupRequired(ticket.rawToken)
    }

    val user = userRepository.findById(account.userId) ?: throw UserNotFoundException()
    val accessToken = tokenProvider.issueAccessToken(requireNotNull(user.id))
    val refreshToken = refreshTokenGenerator.generate()
    sessionRepository.save(
        Session(
            userId = requireNotNull(user.id),
            token = refreshTokenGenerator.hash(refreshToken),
            expiresAt = clock.instant().plus(authProperties.refreshToken.ttl),
            ipAddress = command.ipAddress,
            userAgent = command.userAgent,
        ),
    )
    return OAuth2LoginResult.Authenticated(accessToken, refreshToken, command.returnTo)
}
```

`ProvisionGoogleUserHandler` 의존성은 `OAuth2LoginService`에서 제거한다. 신규 OAuth 통합 테스트는 User, Account, Workspace, WorkspaceMember, Session 수가 모두 0이고 SignupTicket만 1인지 검증하도록 교체한다.

### 4. OAuth success/failure Handler 분기

Google attribute의 `email_verified`는 Boolean 또는 문자열 공급자 변형을 허용하지 않고 Google OIDC의 Boolean만 받는다. 누락도 false로 취급한다.

```kotlin
emailVerified = oauth2User.attributes["email_verified"] == true,
returnTo = cookieOAuth2AuthorizationRequestRepository.loadReturnTo(request),
```

결과별 presentation 처리는 다음과 같다.

```kotlin
when (val result = oauth2LoginService(command)) {
    is OAuth2LoginResult.Authenticated -> {
        response.addHeader(HttpHeaders.SET_COOKIE, authCookieWriter.createAccessTokenCookie(result.accessToken).toString())
        response.addHeader(HttpHeaders.SET_COOKIE, authCookieWriter.createRefreshTokenCookie(result.refreshToken).toString())
        redirect("${authProperties.google.successRedirectUri}/auth/callback?returnTo=${encoded(result.returnTo)}")
    }
    is OAuth2LoginResult.SignupRequired -> {
        response.addHeader(HttpHeaders.SET_COOKIE, authCookieWriter.createSignupTicketCookie(result.signupTicket).toString())
        redirect(authProperties.google.successRedirectUri + result.redirectPath)
    }
}
```

`UriComponentsBuilder`로 query 값을 인코딩하고 문자열 결합은 실제 구현에서 사용하지 않는다. `AuthCookieWriter`에는 signup 발급/만료 메서드를 추가한다.

```kotlin
fun createSignupTicketCookie(rawToken: String): ResponseCookie =
    createCookie(authProperties.signupTicket.cookie, rawToken, authProperties.signupTicket.ttl)

fun createExpiredSignupTicketCookie(): ResponseCookie =
    createCookie(authProperties.signupTicket.cookie, "", Duration.ZERO)
```

OAuth 실패 redirect는 기존 failure handler 형식을 유지하며 `GOOGLE_EMAIL_NOT_VERIFIED`, `EMAIL_ALREADY_REGISTERED` 코드만 query에 노출한다. 메시지나 이메일은 query에 넣지 않는다. 성공 Handler에서 application 예외가 발생해도 Spring의 인증 실패 Handler가 자동 호출되지는 않으므로 둘이 공유하는 `OAuth2FailureRedirectHandler`를 별도 component로 추출한다. 성공 Handler는 두 예외만 catch해 이 component에 error code를 전달하고 종료하며, 예상하지 못한 예외는 잡지 않는다. 기존 `OAuth2AuthenticationFailureHandler`도 동일 component를 사용한다.

```kotlin
@Component
class OAuth2FailureRedirectHandler(private val authProperties: AuthProperties) {
    fun redirect(
        request: HttpServletRequest,
        response: HttpServletResponse,
        error: AppErrorType,
    ) {
        val uri = UriComponentsBuilder
            .fromUriString(authProperties.google.failureRedirectUri)
            .queryParam("error", error.name)
            .build().encode().toUriString()
        response.sendRedirect(uri)
    }
}
```

### 5. Handler 테스트 및 커밋

- Authenticated: access/refresh 쿠키만 발급, 검증된 returnTo redirect.
- SignupRequired: signup_ticket 쿠키만 발급, `/signup/confirm` redirect, access/refresh 쿠키 없음.
- 쿠키는 HttpOnly, SameSite=Lax, 설정된 Secure, Path `/v1/auth/signup`, Max-Age 600.
- 원문 티켓이 log/redirect query에 없음.

```bash
./gradlew test --tests 'com.heymoa.auth.application.OAuth2LoginService*' --tests 'com.heymoa.auth.application.InvitationReturnToParserTest' --tests 'com.heymoa.common.presentation.api.security.oauth2.OAuth2AuthenticationSuccessHandlerTest'
git add src/main/kotlin src/test/kotlin
git commit -m "feat: split oauth login from explicit signup"
```

## Task 6: 가입 정보 조회 API

**Files**

- Create: `src/main/kotlin/com/heymoa/auth/application/GetSignupContextService.kt`
- Create: `src/main/kotlin/com/heymoa/auth/application/dto/SignupContextResult.kt`
- Create: `src/main/kotlin/com/heymoa/auth/application/exception/SignupTicketRequiredException.kt`
- Create: `src/main/kotlin/com/heymoa/auth/application/exception/InvalidSignupTicketException.kt`
- Create: `src/main/kotlin/com/heymoa/auth/application/exception/ExpiredSignupTicketException.kt`
- Create: `src/main/kotlin/com/heymoa/auth/application/exception/ConsumedSignupTicketException.kt`
- Create: `src/main/kotlin/com/heymoa/auth/presentation/api/AuthSignupController.kt`
- Create: `src/main/kotlin/com/heymoa/auth/presentation/api/dto/SignupContextResponse.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/security/SecurityConfig.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/response/AppErrorType.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/GlobalExceptionHandler.kt`
- Create: `src/test/kotlin/com/heymoa/auth/application/GetSignupContextServiceTest.kt`
- Create: `src/test/kotlin/com/heymoa/auth/presentation/api/AuthSignupControllerE2eTest.kt`

### 1. Service 실패 테스트

```kotlin
it("쿠키가 없으면 SIGNUP_TICKET_REQUIRED를 던진다") { /* null */ }
it("digest에 해당하는 티켓이 없으면 INVALID_SIGNUP_TICKET을 던진다") { /* lookup null */ }
it("만료 티켓은 SIGNUP_TICKET_EXPIRED를 던진다") { /* fixed Clock */ }
it("소비 티켓은 SIGNUP_TICKET_ALREADY_CONSUMED를 던진다") { /* consumedAt */ }
it("사용 가능한 티켓 context에는 원문과 provider account가 노출되지 않는다") {
    result shouldBe SignupContextResult(email, name, image, expiresAt, invitationId)
}
```

```kotlin
data class SignupContextResult(
    val email: String,
    val name: String,
    val image: String?,
    val expiresAt: Instant,
    val invitationId: String?,
)

@Service
class GetSignupContextService(
    private val repository: SignupTicketRepository,
    private val tokenHandler: SignupTicketTokenHandler,
    private val clock: Clock,
) {
    @Transactional(Transactional.TxType.SUPPORTS)
    operator fun invoke(rawToken: String?): SignupContextResult {
        if (rawToken.isNullOrBlank()) throw SignupTicketRequiredException()
        val ticket = repository.findByTokenDigest(tokenHandler.digest(rawToken))
            ?: throw InvalidSignupTicketException()
        when (ticket.stateAt(clock.instant())) {
            SignupTicketState.USABLE -> Unit
            SignupTicketState.EXPIRED -> throw ExpiredSignupTicketException()
            SignupTicketState.CONSUMED -> throw ConsumedSignupTicketException()
        }
        return SignupContextResult(ticket.email, ticket.name, ticket.image, ticket.expiresAt, ticket.invitationId)
    }
}
```

도메인 예외를 API 예외로 중복 번역하지 않고, `GlobalExceptionHandler`에서 정확한 `AppErrorType`으로 매핑한다.

### 2. Controller와 보안

```kotlin
@GetMapping("/v1/auth/signup/context")
fun getContext(
    @CookieValue(name = "\${auth.signup-ticket.cookie.name}", required = false) rawToken: String?,
    response: HttpServletResponse,
): ResponseEntity<AppResponse<SignupContextResponse>>
```

- 성공 응답은 email, name, nullable image, expiresAt, nullable invitationId만 포함한다.
- 응답에 `Cache-Control: no-store`를 설정한다.
- invalid/expired/consumed 오류 때만 signup cookie를 Max-Age=0으로 지워야 하므로 `GlobalExceptionHandler`가 쿠키를 직접 쓰지 않게 한다. 대신 `AuthSignupController` 전용 `@ExceptionHandler` 또는 `ResponseBodyAdvice`가 아니라, `SignupTicketCookieClearingFilter`를 만들지 말고 Controller 내부 try/catch helper로 서비스 예외를 다시 던지기 전에 expired cookie header를 추가한다. 이름 검증 오류와 서버 오류에는 적용하지 않는다.
- `SecurityConfig`에서 `GET /v1/auth/signup/context`와 `POST /v1/auth/signup/confirm`만 permitAll 한다. `/v1/auth/signup/**` 전체 wildcard는 사용하지 않는다.

오류 코드를 다음으로 추가한다.

```kotlin
SIGNUP_TICKET_REQUIRED(HttpStatus.UNAUTHORIZED, "가입 티켓이 필요합니다."),
INVALID_SIGNUP_TICKET(HttpStatus.UNAUTHORIZED, "가입 티켓이 유효하지 않습니다."),
SIGNUP_TICKET_EXPIRED(HttpStatus.GONE, "가입 티켓이 만료되었습니다."),
SIGNUP_TICKET_ALREADY_CONSUMED(HttpStatus.CONFLICT, "이미 사용된 가입 티켓입니다."),
EMAIL_ALREADY_REGISTERED(HttpStatus.CONFLICT, "이미 가입된 이메일입니다."),
GOOGLE_EMAIL_NOT_VERIFIED(HttpStatus.UNAUTHORIZED, "Google 이메일 확인이 필요합니다."),
SIGNUP_CONFLICT(HttpStatus.CONFLICT, "가입 요청이 충돌했습니다."),
```

### 3. E2E 테스트와 커밋

```kotlin
@Test
fun `가입 티켓 쿠키로 가입 정보를 조회한다`() { /* 200, no-store, nullable 필드 */ }
@Test
fun `가입 티켓 쿠키가 없으면 401이고 만료 쿠키를 내려준다`() { /* code + Set-Cookie */ }
@Test
fun `만료 가입 티켓은 410이고 쿠키를 지운다`() { /* code + Max-Age=0 */ }
@Test
fun `인증 쿠키 없이도 가입 정보 API를 호출할 수 있다`() { /* permitAll 확인 */ }
```

```bash
./gradlew test --tests 'com.heymoa.auth.application.GetSignupContextServiceTest' --tests 'com.heymoa.auth.presentation.api.AuthSignupControllerE2eTest'
git add src/main/kotlin src/test/kotlin
git commit -m "feat: expose signup context"
```

## Task 7: 명시적 가입 확정과 원자성·동시성

**Files**

- Create: `src/main/kotlin/com/heymoa/auth/application/ConfirmSignupService.kt`
- Create: `src/main/kotlin/com/heymoa/auth/application/dto/ConfirmSignupCommand.kt`
- Create: `src/main/kotlin/com/heymoa/auth/application/dto/ConfirmSignupResult.kt`
- Create: `src/main/kotlin/com/heymoa/auth/application/dto/ProvisionGoogleUserCommand.kt`
- Modify: `src/main/kotlin/com/heymoa/auth/application/ProvisionGoogleUserHandler.kt`
- Create: `src/main/kotlin/com/heymoa/auth/presentation/api/SignupOriginValidator.kt`
- Create: `src/main/kotlin/com/heymoa/auth/presentation/api/dto/ConfirmSignupRequest.kt`
- Create: `src/main/kotlin/com/heymoa/auth/presentation/api/dto/ConfirmSignupResponse.kt`
- Modify: `src/main/kotlin/com/heymoa/auth/presentation/api/AuthSignupController.kt`
- Create: `src/main/kotlin/com/heymoa/auth/application/exception/SignupConflictException.kt`
- Create: `src/main/kotlin/com/heymoa/auth/presentation/api/exception/InvalidSignupOriginException.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/GlobalExceptionHandler.kt`
- Create: `src/test/kotlin/com/heymoa/auth/application/ConfirmSignupServiceTest.kt`
- Create: `src/test/kotlin/com/heymoa/auth/application/ConfirmSignupServiceIT.kt`
- Modify: `src/test/kotlin/com/heymoa/auth/presentation/api/AuthSignupControllerE2eTest.kt`

### 1. Service 계약과 실패 테스트

```kotlin
data class ConfirmSignupCommand(
    val rawSignupTicket: String?,
    val name: String,
    val ipAddress: String?,
    val userAgent: String?,
)

data class ConfirmSignupResult(
    val userId: String,
    val defaultWorkspaceId: String,
    val invitationId: String?,
    val accessToken: String,
    val refreshToken: String,
)
```

```kotlin
it("티켓을 잠그고 가입 데이터와 세션을 만든 뒤 소비한다") { /* 호출 순서와 결과 */ }
it("이름은 trim 후 1자 이상 100자 이하만 허용한다") { /* BAD_REQUEST */ }
it("요청 이름 외 이메일과 이미지는 티켓 값을 사용한다") { /* 변조 불가 */ }
it("Account나 User 이메일이 경쟁 요청으로 먼저 생겼으면 SIGNUP_CONFLICT다") { /* repository exists */ }
it("초대가 만료됐어도 가입 결과에 invitationId를 유지한다") { /* invitation 조회 자체를 하지 않음 */ }
```

`ProvisionGoogleUserHandler`는 OAuth DTO 의존을 끊는다.

```kotlin
data class ProvisionGoogleUserCommand(
    val email: String,
    val name: String,
    val image: String?,
)

data class ProvisionedGoogleUser(
    val user: User,
    val defaultWorkspaceId: String,
)
```

Handler는 Workspace 생성 → User 생성 → OWNER WorkspaceMember 저장만 담당한다. Account와 Session 및 ticket consume은 `ConfirmSignupService`가 같은 트랜잭션에서 조율한다.

### 2. ConfirmSignupService 구현 순서

```kotlin
@Service
class ConfirmSignupService(/* repositories, handlers, tokens, Clock */) {
    @Transactional
    operator fun invoke(command: ConfirmSignupCommand): ConfirmSignupResult {
        val raw = command.rawSignupTicket?.takeIf { it.isNotBlank() }
            ?: throw SignupTicketRequiredException()
        val ticket = signupTicketRepository.findByTokenDigestForUpdate(
            signupTicketTokenHandler.digest(raw),
        ) ?: throw InvalidSignupTicketException()
        val now = clock.instant()
        when (ticket.stateAt(now)) {
            SignupTicketState.USABLE -> Unit
            SignupTicketState.EXPIRED -> throw ExpiredSignupTicketException()
            SignupTicketState.CONSUMED -> throw ConsumedSignupTicketException()
        }

        if (accountRepository.existsByProviderIdAndAccountId(ticket.provider, ticket.providerAccountId) ||
            userRepository.existsByNormalizedEmail(ticket.email)
        ) throw SignupConflictException()

        val normalizedName = normalizeSignupName(command.name)
        val provisioned = provisionGoogleUserHandler(
            ProvisionGoogleUserCommand(ticket.email, normalizedName, ticket.image),
        )
        val userId = requireNotNull(provisioned.user.id)
        accountRepository.save(Account(userId, ticket.provider, ticket.providerAccountId))

        val accessToken = tokenProvider.issueAccessToken(userId)
        val refreshToken = refreshTokenGenerator.generate()
        sessionRepository.save(
            Session(
                userId = userId,
                token = refreshTokenGenerator.hash(refreshToken),
                expiresAt = now.plus(authProperties.refreshToken.ttl),
                ipAddress = command.ipAddress,
                userAgent = command.userAgent,
            ),
        )
        ticket.consume(now)

        return ConfirmSignupResult(
            userId, provisioned.defaultWorkspaceId, ticket.invitationId,
            accessToken, refreshToken,
        )
    }
}
```

DB unique violation은 무조건 `SIGNUP_CONFLICT`로 바꾸지 않는다. `ConfirmSignupService`의 Account/User 유일성 저장에서 발생한 `DataIntegrityViolationException`만 트랜잭션 바깥의 presentation exception translator에서 `SignupConflictException`으로 변환한다. 다른 제약 오류는 500으로 남겨 원인을 숨기지 않는다.

### 3. Origin 검증과 Controller

```kotlin
@Component
class SignupOriginValidator(private val authProperties: AuthProperties) {
    fun validate(origin: String?) {
        if (origin == null || origin !in authProperties.cors.allowedOrigins) {
            throw InvalidSignupOriginException()
        }
    }
}
```

```kotlin
data class ConfirmSignupRequest(
    @field:NotBlank
    @field:Size(max = 100)
    val name: String,
)

@PostMapping("/v1/auth/signup/confirm", consumes = [MediaType.APPLICATION_JSON_VALUE])
fun confirm(
    @RequestHeader(HttpHeaders.ORIGIN, required = false) origin: String?,
    @RequestHeader(HttpHeaders.USER_AGENT, required = false) userAgent: String?,
    @CookieValue(name = "\${auth.signup-ticket.cookie.name}", required = false) rawToken: String?,
    @Valid @RequestBody request: ConfirmSignupRequest,
    httpRequest: HttpServletRequest,
    servletResponse: HttpServletResponse,
): ResponseEntity<AppResponse<ConfirmSignupResponse>>
```

Controller는 Origin을 가장 먼저 검사하고 Service 성공 후에만 access/refresh 쿠키를 쓴다. 성공 시 signup_ticket 쿠키를 만료한다. 실패 시 다음 정책을 적용한다.

- required/invalid/expired/consumed: signup cookie 삭제.
- name validation, invalid Origin, DB 일시 오류: signup cookie 유지.
- 성공: access/refresh 발급 + signup cookie 삭제.
- 응답 DTO: userId, defaultWorkspaceId, nullable invitationId. token은 body에 없음.

### 4. 트랜잭션 통합 테스트

`ConfirmSignupServiceIT`에서 실제 PostgreSQL과 실제 repositories를 사용하고, 외부 토큰 발급만 결정적으로 대체한다.

```kotlin
@Test
fun `가입 확정은 사용자 계정 기본 워크스페이스 OWNER 멤버십 세션을 원자적으로 만든다`() {
    /* 모든 row 1개, OWNER, defaultWorkspaceId, ticket.consumedAt 검증 */
}

@Test
fun `세션 저장 실패 시 가입 데이터와 티켓 소비가 모두 롤백되어 재시도할 수 있다`() {
    /* SessionRepository MockkBean 실패 후 users/accounts/workspaces/members 0, consumedAt null */
}

@Test
fun `같은 티켓의 동시 가입 확정은 정확히 한 번만 성공한다`() {
    val start = CyclicBarrier(2)
    val results = Executors.newFixedThreadPool(2).use { executor ->
        (1..2).map {
            executor.submit<Throwable?> {
                start.await()
                runCatching { confirmInNewTransaction() }.exceptionOrNull()
            }
        }.map { it.get(10, TimeUnit.SECONDS) }
    }

    assertThat(results.count { it == null }).isEqualTo(1)
    assertThat(results.filterNotNull()).single()
        .isInstanceOf(ConsumedSignupTicketException::class.java)
    assertThat(userJpaRepository.count()).isEqualTo(1)
    assertThat(accountJpaRepository.count()).isEqualTo(1)
    assertThat(workspaceJpaRepository.count()).isEqualTo(1)
    assertThat(workspaceMemberJpaRepository.count()).isEqualTo(1)
    assertThat(sessionJpaRepository.count()).isEqualTo(1)
}
```

테스트의 두 호출은 테스트 메서드 트랜잭션을 공유하지 않도록 별도 `REQUIRES_NEW` helper bean을 사용한다. 비관적 잠금 대기 timeout을 명시해 hang을 테스트 실패로 바꾼다.

### 5. API E2E 테스트와 커밋

- 정확한 Origin + JSON + ticket cookie → 200, 세 종류 Set-Cookie, body TSID 문자열.
- Origin 누락/불일치 → 403 FORBIDDEN, service 미호출, cookie 유지.
- form body 또는 content-type 누락 → 415/400의 현재 Spring 계약을 확인하고 실제 발생 응답만 문서화 대상에 포함.
- 이름 blank/101자 → 400 BAD_REQUEST, ticket 유지.
- consumed → 409, expired → 410, missing → 401.

```bash
./gradlew test --tests 'com.heymoa.auth.application.ConfirmSignupService*' --tests 'com.heymoa.auth.presentation.api.AuthSignupControllerE2eTest'
git add src/main/kotlin src/test/kotlin
git commit -m "feat: confirm signup atomically"
```

## Task 8: REST Docs·OpenAPI 계약 및 전체 회귀 검증

**Files**

- Create: `src/test/kotlin/com/heymoa/auth/presentation/api/AuthSignupControllerDocsTest.kt`
- Modify: `src/test/kotlin/com/heymoa/support/docs/DocsFixtures.kt` only for non-secret example TSIDs/profile values
- Do not commit: `build/api-spec/openapi3.yml`

### 1. 문서화 테스트 작성

`src/test/kotlin/com/heymoa/support/docs/AGENTS.md` 규칙에 따라 `@WebMvcTest(AuthSignupController::class)` 하나만 포함한다. `GetSignupContextService`, `ConfirmSignupService`는 `@MockkBean`으로 선언하고 `@Import(AuthCookieWriter::class, SignupOriginValidator::class)`를 지정한다.

문서화할 동작은 실제 핵심 계약만 선택한다.

```text
getSignupContext_Success
getSignupContext_SignupTicketRequiredException
getSignupContext_ExpiredSignupTicketException
confirmSignup_Success
confirmSignup_BadRequest
confirmSignup_Unauthorized
confirmSignup_InvalidSignupOriginException
confirmSignup_ConsumedSignupTicketException
confirmSignup_SignupConflictException
```

`confirmSignup_Unauthorized`는 누락과 invalid가 동일 401 계약일 때 대표 하나만 문서화하고, 구분된 error code가 프론트 분기에 필요하면 각각 예외명 operation으로 분리한다. 가상 500은 문서화하지 않는다.

성공 계약의 핵심 descriptor는 다음과 같다.

```kotlin
responseFields(
    *AppResponseDocumentation.successResponseFields(
        fieldWithPath("data.email").description("Google에서 확인된 수정 불가 이메일")
            .docsField(JsonFieldType.STRING, format = "email", example = "invitee@example.com"),
        fieldWithPath("data.name").description("가입 확인 화면의 초기 이름")
            .docsField(JsonFieldType.STRING, example = "홍길동", minLength = 1, maxLength = 100),
        fieldWithPath("data.image").description("Google 프로필 이미지 URL")
            .optional().docsField(JsonFieldType.STRING, nullable = true, format = "uri"),
        fieldWithPath("data.expiresAt").description("가입 티켓 만료 시각")
            .docsField(JsonFieldType.STRING, format = "date-time", example = "2026-07-18T00:10:00Z"),
        fieldWithPath("data.invitationId").description("연결된 초대 TSID")
            .optional().docsField(
                JsonFieldType.STRING,
                nullable = true,
                pattern = "^[0-9A-HJKMNP-TV-Z]{13}$",
            ),
    ).toTypedArray(),
)
```

가입 확정 요청은 name required, 1~100자를 기록한다. 쿠키는 request header, Origin은 required header, 성공 Set-Cookie와 Cache-Control을 response header로 문서화한다. 원문 티켓과 access/refresh token의 example은 문서 산출물에 넣지 않는다.

### 2. 문서 테스트와 OpenAPI 생성

```bash
./gradlew test --tests com.heymoa.auth.presentation.api.AuthSignupControllerDocsTest
./gradlew openapi3
```

생성된 `build/api-spec/openapi3.yml`에서 다음을 확인한다.

- `GET /v1/auth/signup/context`, `POST /v1/auth/signup/confirm`이 존재한다.
- 모든 ID가 string이며 13자리 pattern을 가진다.
- nullable image/invitationId와 required name이 구분된다.
- cookie와 Origin 요구사항, 401/403/409/410 응답이 실제 구현과 일치한다.
- token 값이 response schema에 없다.

### 3. 전체 검증

```bash
./gradlew test spotlessCheck openapi3
git status --short
```

실패하면 가장 먼저 실패한 테스트의 원인을 수정한 뒤 전체 명령을 처음부터 다시 실행한다. `build/` 산출물은 stage하지 않는다. 기존 사용자 변경인 `.gitattributes`와 `docs/superpowers/plans/2026-07-17-workspace-owner-role.md`도 stage하지 않는다.

### 4. 계획 범위 최종 점검

다음 검색으로 민감 토큰과 범위 누수를 확인한다.

```bash
rg -n "rawToken|signupTicket|tokenDigest" src/main/kotlin
rg -n "InvitationController|acceptInvitation|send.*mail|Outbox|Notification|AuditLog" src/main/kotlin
git diff --check
```

- 첫 검색 결과에서 logger, exception message, response DTO에 원문이 없는지 사람이 확인한다.
- 두 번째 검색 결과에 후속 이슈 구현이 섞이지 않았는지 확인한다.
- `git diff --check`가 깨끗해야 한다.

### 5. 계약 커밋

```bash
git add src/test/kotlin/com/heymoa/auth/presentation/api/AuthSignupControllerDocsTest.kt src/test/kotlin/com/heymoa/support/docs/DocsFixtures.kt
git commit -m "test: document explicit signup contract"
```

## 완료 기준

- 신규 Google OAuth 성공만으로 User/Account/Workspace/Member/Session이 생성되지 않는다.
- 기존 Account 사용자는 access/refresh cookie와 기존 returnTo를 받는다.
- 신규 사용자는 10분 HttpOnly signup_ticket cookie와 가입 확인 경로만 받는다.
- 가입 확인은 이름만 변경 가능하고 이메일·이미지는 검증된 티켓 값을 사용한다.
- 가입 확정 데이터와 ticket consume이 하나의 트랜잭션이며 실패하면 전부 롤백된다.
- 같은 ticket 동시 확정은 한 번만 성공한다.
- Invitation은 ADMIN/MEMBER, 7일, 다섯 상태, PENDING 부분 unique, digest/version 불변식을 가진다.
- Invitation과 SignupTicket raw token은 DB·로그·응답 body에 저장 또는 노출되지 않는다.
- `./gradlew test spotlessCheck openapi3`가 통과한다.
