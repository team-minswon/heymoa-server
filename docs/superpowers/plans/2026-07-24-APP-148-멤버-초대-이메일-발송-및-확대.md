# APP-148 멤버 초대 이메일 발송 및 미가입자 확대 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 초대 이메일을 AWS SES로 발송하고, 미가입자도 이메일 링크로 초대받아 가입 후 합류할 수 있게 한다.

**Architecture:** `workspace_invitations`를 이메일 기준으로 확장(V20)하고 토큰 digest·1일 만료를 추가한다. 생성 서비스가 커밋 후 이벤트로 SES 발송을 트리거하고, 신규 토큰 수락 API가 이메일 일치를 강제한다. 웹은 `/invite` 랜딩 페이지가 토큰을 들고 자동 수락한다.

**Tech Stack:** Kotlin/Spring Boot, JPA + Querydsl, Flyway, AWS SDK v2 `sesv2`, REST Docs(restdocs-api-spec) — Next.js 16, TanStack Query, Orval, MSW, vitest.

**Spec:** `docs/superpowers/specs/2026-07-24-app-148-invitation-email-design.md` — 확정 규칙(자동 수락·이메일 일치 강제·1일 만료·병행 발송)은 스펙이 단일 출처.

## Global Constraints

- 서버: `AGENTS.md` 아키텍처 규칙 전부 — 단일 유스케이스 Service, `Service → Handler → Repository` 단방향, 조회는 QueryDao + `@QueryProjection`, 외부 식별자 13자 TSID, 엔티티는 private 생성자 + 정적 팩토리 + `protected set`.
- 마이그레이션 번호는 **작성 직전에 dev 최신을 확인**해 빈 번호를 쓴다 (이 계획 기준 V20 — dev가 선점했으면 다음 번호로 밀고 계획 내 표기를 치환).
- 초대 이메일은 항상 trim + 소문자 정규화 후 저장·비교한다.
- 토큰 원본은 이메일 링크에만 싣는다 — **DB·로그·이벤트 로그에 원본을 남기지 않는다.**
- 만료 상수는 1일(`Duration.ofDays(1)`). 시간은 주입된 `java.time.Clock`으로만 읽는다.
- SES 발송은 `invitation.email.enabled=false`(로컬·테스트 기본)면 no-op 로거로 대체된다. 테스트에서 실제 AWS 호출은 절대 없다.
- 401 반복 DocsTest 금지, 공개 enum은 `ExposedEnumContractTest`에 고정 (docs AGENTS.md ④).
- 커밋 메시지는 기존 스타일(한글, `feat:`/`fix:`/`docs:`), Co-Authored-By 트레일러 금지. 푸시·PR은 사용자 확인 후.
- 웹: API 호출은 orval 생성 훅만, MSW 목은 `success: true` 명시적 override, 커밋 전 `pnpm test:run && pnpm lint && pnpm build`.
- 브랜치: 통합 `feature/app-148-멤버-초대-이메일-발송-및-확대`(서버·웹 동일 이름) 아래 서브이슈 브랜치 → 서브 PR(base=통합) → 전부 머지 후 dev PR.
- 웹 저장소는 시작 전 `git stash`(로컬 AGENTS.md 수정 주의) 없이 — 사용자에게 확인 후 dev pull → 통합 브랜치 생성.

---

### Task 1: V20 마이그레이션 + 도메인 확장 + 토큰 코덱 (서브이슈 ①)

**Files:**
- Create: `src/main/resources/db/migration/V21__invitation_email_token.sql`
- Modify: `src/main/kotlin/com/heymoa/workspace/domain/WorkspaceInvitation.kt`
- Modify: `src/main/kotlin/com/heymoa/workspace/domain/WorkspaceInvitationStatus.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/application/InvitationTokenCodec.kt`
- Modify: `src/main/kotlin/com/heymoa/workspace/application/WorkspaceInvitationRepository.kt`
- Modify: `src/main/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceInvitationJpaRepository.kt`
- Modify: `src/main/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceInvitationRepositoryImpl.kt`
- Test: `src/test/kotlin/com/heymoa/workspace/domain/WorkspaceInvitationTest.kt`(추가), `src/test/kotlin/com/heymoa/workspace/application/InvitationTokenCodecTest.kt`

**Interfaces (Produces):**
- `WorkspaceInvitation.create(workspaceId, inviterUserId, inviteeUserId: String?, inviteeEmail: String, tokenDigest: String, expiresAt: Instant, role)` — 이후 모든 태스크가 사용
- `invitation.expire()` / `invitation.isExpired(now: Instant): Boolean` / `invitation.assignInvitee(userId: String)`
- `InvitationTokenCodec.issue(): InvitationToken(token, digest)` / `digest(token: String): String`
- `WorkspaceInvitationRepository.findPendingForUpdate(workspaceId, inviteeEmail): WorkspaceInvitation?` (기존 `existsPending` 대체)
- `WorkspaceInvitationRepository.findByTokenDigestForUpdate(tokenDigest): WorkspaceInvitation?`

- [ ] **Step 1: 실패하는 도메인 테스트 추가** — 기존 `WorkspaceInvitationTest.kt`에:

```kotlin
describe("만료") {
    it("expiresAt이 지나면 만료로 판정한다") {
        val invitation = fixtureInvitation(expiresAt = NOW)
        invitation.isExpired(NOW.plusSeconds(1)) shouldBe true
        invitation.isExpired(NOW.minusSeconds(1)) shouldBe false
    }
    it("PENDING 초대만 EXPIRED로 전이할 수 있다") {
        val invitation = fixtureInvitation()
        invitation.expire()
        invitation.status shouldBe WorkspaceInvitationStatus.EXPIRED
        shouldThrow<IllegalStateException> { invitation.expire() }
    }
}
describe("assignInvitee") {
    it("미가입자 초대(user 없음)에 유저를 연결한다") {
        val invitation = fixtureInvitation(inviteeUserId = null)
        invitation.assignInvitee("USER0000000002")
        invitation.inviteeUserId shouldBe "USER0000000002"
    }
    it("이미 유저가 연결된 초대에는 재연결할 수 없다") {
        val invitation = fixtureInvitation(inviteeUserId = "USER0000000002")
        shouldThrow<IllegalStateException> { invitation.assignInvitee("USER0000000003") }
    }
}
```

기존 테스트의 `WorkspaceInvitation.create(...)` 호출부는 새 시그니처로 함께 갱신한다. 공용 픽스처:

```kotlin
private val NOW: Instant = Instant.parse("2026-07-24T00:00:00Z")
private fun fixtureInvitation(
    inviteeUserId: String? = "USER0000000002",
    expiresAt: Instant = NOW.plus(Duration.ofDays(1)),
) = WorkspaceInvitation.create(
    workspaceId = "WORKSPACE00001",
    inviterUserId = "USER0000000001",
    inviteeUserId = inviteeUserId,
    inviteeEmail = "invitee@heymoa.app",
    tokenDigest = "d".repeat(64),
    expiresAt = expiresAt,
    role = WorkspaceMemberRole.MEMBER,
)
```

- [ ] **Step 2: 실패 확인** — `./gradlew test --tests 'com.heymoa.workspace.domain.WorkspaceInvitationTest'` → 컴파일 실패(새 시그니처 없음)

- [ ] **Step 3: 도메인 구현**

```kotlin
// WorkspaceInvitationStatus.kt — EXPIRED 추가 (선언 순서가 계약 나열 순서다: 마지막에 붙인다)
enum class WorkspaceInvitationStatus { PENDING, ACCEPTED, DECLINED, CANCELED, EXPIRED }
```

```kotlin
// WorkspaceInvitation.kt 전문
@Entity
@Table(name = "workspace_invitations")
class WorkspaceInvitation private constructor(
    @Column(length = 13, nullable = false, updatable = false)
    val workspaceId: String,
    @Column(length = 13, nullable = false, updatable = false)
    val inviterUserId: String,
    inviteeUserId: String?,
    @Column(length = 255, nullable = false, updatable = false)
    val inviteeEmail: String,
    @Column(length = 64, nullable = false, updatable = false)
    val tokenDigest: String,
    @Column(nullable = false, updatable = false)
    val expiresAt: Instant,
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false, updatable = false)
    val role: WorkspaceMemberRole,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    // 미가입자 초대는 null로 시작해 토큰 수락 시점에 연결된다
    @Column(length = 13)
    var inviteeUserId: String? = inviteeUserId
        protected set

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    var status: WorkspaceInvitationStatus = WorkspaceInvitationStatus.PENDING
        protected set

    fun accept() = transitionTo(WorkspaceInvitationStatus.ACCEPTED)

    fun decline() = transitionTo(WorkspaceInvitationStatus.DECLINED)

    fun cancel() = transitionTo(WorkspaceInvitationStatus.CANCELED)

    fun expire() = transitionTo(WorkspaceInvitationStatus.EXPIRED)

    fun isExpired(now: Instant): Boolean = now.isAfter(expiresAt)

    fun assignInvitee(userId: String) {
        check(status == WorkspaceInvitationStatus.PENDING) { "PENDING 상태의 초대만 처리할 수 있습니다." }
        check(inviteeUserId == null) { "이미 초대 대상 사용자가 연결되어 있습니다." }
        inviteeUserId = userId
    }

    private fun transitionTo(next: WorkspaceInvitationStatus) {
        check(status == WorkspaceInvitationStatus.PENDING) { "PENDING 상태의 초대만 처리할 수 있습니다." }
        status = next
    }

    companion object {
        fun create(
            workspaceId: String,
            inviterUserId: String,
            inviteeUserId: String?,
            inviteeEmail: String,
            tokenDigest: String,
            expiresAt: Instant,
            role: WorkspaceMemberRole,
        ): WorkspaceInvitation {
            require(inviterUserId != inviteeUserId) { "자기 자신을 초대할 수 없습니다." }
            return WorkspaceInvitation(
                workspaceId, inviterUserId, inviteeUserId, inviteeEmail, tokenDigest, expiresAt, role,
            )
        }
    }
}
```

- [ ] **Step 4: 도메인 테스트 통과 확인** — 같은 명령, PASS

- [ ] **Step 5: 토큰 코덱 — 실패하는 테스트**

```kotlin
// src/test/kotlin/com/heymoa/workspace/application/InvitationTokenCodecTest.kt
class InvitationTokenCodecTest : DescribeSpec({
    val codec = InvitationTokenCodec()

    describe("issue") {
        it("토큰은 base64url 43자, digest는 hex 64자다") {
            val issued = codec.issue()
            issued.token shouldHaveLength 43
            issued.digest shouldHaveLength 64
            issued.digest shouldBe codec.digest(issued.token)
        }
        it("매번 다른 토큰을 발급한다") {
            codec.issue().token shouldNotBe codec.issue().token
        }
    }
})
```

- [ ] **Step 6: 코덱 구현**

```kotlin
// src/main/kotlin/com/heymoa/workspace/application/InvitationTokenCodec.kt
package com.heymoa.workspace.application

import org.springframework.stereotype.Component
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

data class InvitationToken(val token: String, val digest: String)

@Component
class InvitationTokenCodec {
    private val random = SecureRandom()

    fun issue(): InvitationToken {
        val bytes = ByteArray(32).also(random::nextBytes)
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        return InvitationToken(token = token, digest = digest(token))
    }

    fun digest(token: String): String = MessageDigest.getInstance("SHA-256")
        .digest(token.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}
```

- [ ] **Step 7: 코덱 테스트 통과 확인**

- [ ] **Step 8: V20 마이그레이션 작성** — 번호는 dev 최신 확인 후 확정

```sql
-- V21__invitation_email_token.sql
-- 미가입자 초대: invitee_user_id를 nullable로 풀고 이메일을 초대의 1차 식별자로 만든다
ALTER TABLE workspace_invitations ALTER COLUMN invitee_user_id DROP NOT NULL;

ALTER TABLE workspace_invitations ADD COLUMN invitee_email VARCHAR(255);
ALTER TABLE workspace_invitations ADD COLUMN token_digest VARCHAR(64);
ALTER TABLE workspace_invitations ADD COLUMN expires_at TIMESTAMP(6) WITH TIME ZONE;

-- 기존 행 백필: 이메일은 users에서, 토큰은 매칭 불가능한 랜덤 digest, 만료는 백필 시점 + 1일
UPDATE workspace_invitations i
SET invitee_email = lower(u.email),
    token_digest  = encode(sha256((gen_random_uuid()::text || i.id)::bytea), 'hex'),
    expires_at    = now() + interval '1 day'
FROM users u
WHERE u.id = i.invitee_user_id;

ALTER TABLE workspace_invitations ALTER COLUMN invitee_email SET NOT NULL;
ALTER TABLE workspace_invitations ALTER COLUMN token_digest SET NOT NULL;
ALTER TABLE workspace_invitations ALTER COLUMN expires_at SET NOT NULL;

ALTER TABLE workspace_invitations DROP CONSTRAINT ck_workspace_invitations_status;
ALTER TABLE workspace_invitations
  ADD CONSTRAINT ck_workspace_invitations_status
  CHECK (status IN ('PENDING', 'ACCEPTED', 'DECLINED', 'CANCELED', 'EXPIRED'));

CREATE UNIQUE INDEX uk_workspace_invitations_token_digest
  ON workspace_invitations (token_digest);

-- 중복 PENDING 차단 기준을 user에서 email로 교체 (미가입자 포함)
DROP INDEX uk_workspace_invitations_pending;
CREATE UNIQUE INDEX uk_workspace_invitations_pending
  ON workspace_invitations (workspace_id, invitee_email)
  WHERE status = 'PENDING';
```

- [ ] **Step 9: 리포지토리 3파일 갱신**

```kotlin
// WorkspaceInvitationRepository.kt
interface WorkspaceInvitationRepository {
    fun save(invitation: WorkspaceInvitation): WorkspaceInvitation
    fun findById(id: String): WorkspaceInvitation?
    fun findByIdForUpdate(id: String): WorkspaceInvitation?
    fun findByTokenDigestForUpdate(tokenDigest: String): WorkspaceInvitation?
    fun findPendingForUpdate(workspaceId: String, inviteeEmail: String): WorkspaceInvitation?
}
```

```kotlin
// WorkspaceInvitationJpaRepository.kt — existsBy...는 삭제하고 아래로 대체
@Lock(LockModeType.PESSIMISTIC_WRITE)
@Query("select i from WorkspaceInvitation i where i.tokenDigest = :tokenDigest")
fun findByTokenDigestForUpdate(@Param("tokenDigest") tokenDigest: String): WorkspaceInvitation?

@Lock(LockModeType.PESSIMISTIC_WRITE)
@Query(
    "select i from WorkspaceInvitation i " +
        "where i.workspaceId = :workspaceId and i.inviteeEmail = :inviteeEmail and i.status = :status",
)
fun findByWorkspaceIdAndInviteeEmailAndStatusForUpdate(
    @Param("workspaceId") workspaceId: String,
    @Param("inviteeEmail") inviteeEmail: String,
    @Param("status") status: WorkspaceInvitationStatus,
): WorkspaceInvitation?
```

```kotlin
// WorkspaceInvitationRepositoryImpl.kt — existsPending 구현을 교체
override fun findByTokenDigestForUpdate(tokenDigest: String): WorkspaceInvitation? =
    workspaceInvitationJpaRepository.findByTokenDigestForUpdate(tokenDigest)

override fun findPendingForUpdate(workspaceId: String, inviteeEmail: String): WorkspaceInvitation? =
    workspaceInvitationJpaRepository.findByWorkspaceIdAndInviteeEmailAndStatusForUpdate(
        workspaceId, inviteeEmail, WorkspaceInvitationStatus.PENDING,
    )
```

이 시점에 `CreateWorkspaceInvitationService`가 컴파일 깨진다(`existsPending`·구 `create` 시그니처) — **Task 2에서 개편하므로 여기서는 최소 수정으로 컴파일만 살린다**: `existsPending(...)` 호출을 `findPendingForUpdate(...) != null`로, `create(...)` 호출에 `inviteeUserId = inviteeId, inviteeEmail = 정규화 이메일, tokenDigest = invitationTokenCodec.issue().digest, expiresAt = clock.instant().plus(Duration.ofDays(1))`을 임시 전달(코덱·Clock 주입 추가). `WorkspaceInvitationResult.inviteeUserId`는 `String?`로 바꾸고 `requireNotNull` 제거. QueryDaoImpl은 아직 그대로(컬럼 추가만으로는 안 깨짐).

- [ ] **Step 10: 마이그레이션 검증 + 전체 컴파일** — `./gradlew test --tests '*InitialSchemaIT' --tests 'com.heymoa.workspace.*'` PASS (기존 초대 IT가 깨지면 새 시그니처 반영으로 고친다 — 동작 의미는 불변)

- [ ] **Step 11: spotless + 커밋** — `./gradlew spotlessApply spotlessCheck` 후

```bash
git add -A && git commit -m "feat: 초대 이메일·토큰·만료 스키마와 도메인 확장 (V20)"
```

---

### Task 2: 초대 생성 서비스 개편 + SES 발송 (서브이슈 ②)

**Files:**
- Modify: `src/main/kotlin/com/heymoa/workspace/application/CreateWorkspaceInvitationService.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/application/dto/WorkspaceInvitationCreatedEvent.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/application/SendInvitationEmailHandler.kt` (인터페이스 + `InvitationEmail` DTO)
- Create: `src/main/kotlin/com/heymoa/workspace/application/InvitationEmailListener.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/infra/email/InvitationEmailProperties.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/infra/email/SesInvitationEmailSender.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/infra/email/LoggingInvitationEmailSender.kt`
- Modify: `build.gradle.kts`, `src/main/resources/application.yml`, `src/test/resources/application-test.yml`
- Delete: `src/main/kotlin/com/heymoa/workspace/application/exception/InviteeNotFoundException.kt` (+ `AppErrorType.INVITEE_NOT_FOUND`, `GlobalExceptionHandler` 매핑, import)
- Test: `src/test/kotlin/com/heymoa/workspace/application/CreateWorkspaceInvitationServiceIT.kt`(개편)

**Interfaces:**
- Consumes: Task 1의 `create`/`findPendingForUpdate`/`InvitationTokenCodec`
- Produces: `WorkspaceInvitationCreatedEvent(invitationId, inviteeEmail, workspaceName, inviterName, token, expiresAt)`, `SendInvitationEmailHandler.send(email: InvitationEmail)`, 설정 키 `invitation.email.{enabled,from,region}`

- [ ] **Step 1: 실패하는 IT 케이스 추가/개편** — 기존 파일에서 `미가입 이메일이면 404` 케이스를 삭제하고 추가:

```kotlin
@Test
fun `미가입 이메일이면 유저 연결·알림 없이 초대를 저장한다`() {
    val f = fixture()
    val result = createWorkspaceInvitationService(command(f, email = "stranger@heymoa.app"))

    val invitation = requireNotNull(workspaceInvitationRepository.findById(result.invitationId))
    assertThat(invitation.inviteeUserId).isNull()
    assertThat(invitation.inviteeEmail).isEqualTo("stranger@heymoa.app")
    assertThat(notificationJpaRepository.findAll()).isEmpty()
}

@Test
fun `이메일은 trim·소문자로 정규화해 저장한다`() {
    val f = fixture()
    val result = createWorkspaceInvitationService(command(f, email = "  Stranger@HeyMoa.App "))
    val invitation = requireNotNull(workspaceInvitationRepository.findById(result.invitationId))
    assertThat(invitation.inviteeEmail).isEqualTo("stranger@heymoa.app")
}

@Test
fun `만료된 PENDING 초대는 EXPIRED로 밀어내고 재초대한다`() {
    val f = fixture()
    val first = createWorkspaceInvitationService(command(f))
    forceExpire(first.invitationId) // 네이티브 UPDATE로 expires_at을 과거로

    val second = createWorkspaceInvitationService(command(f))

    assertThat(requireNotNull(workspaceInvitationRepository.findById(first.invitationId)).status)
        .isEqualTo(WorkspaceInvitationStatus.EXPIRED)
    assertThat(requireNotNull(workspaceInvitationRepository.findById(second.invitationId)).status)
        .isEqualTo(WorkspaceInvitationStatus.PENDING)
}

@Test
fun `초대를 저장하면 커밋 후 이메일 발송 이벤트가 발행된다`() {
    // @RecordApplicationEvents 로 검증하거나, RecordingInvitationEmailSender(@TestConfiguration)가
    // 커밋 후 send()로 받은 acceptUrl에 토큰이 실려 있는지 확인한다
    val f = fixture()
    createWorkspaceInvitationService(command(f, email = "stranger@heymoa.app"))
    assertThat(recordingSender.lastEmail).isNotNull()
    assertThat(recordingSender.lastEmail!!.to).isEqualTo("stranger@heymoa.app")
    assertThat(recordingSender.lastEmail!!.acceptUrl).contains("/invite?token=")
}
```

`forceExpire`는 `entityManager.createNativeQuery("update workspace_invitations set expires_at = now() - interval '1 hour' where id = :id")`. `RecordingInvitationEmailSender`는 `@TestConfiguration` + `@Primary`로 `SendInvitationEmailHandler`를 대체하고 `var lastEmail: InvitationEmail?`에 기록 — **E2E(Task 4)도 같은 빈으로 토큰을 획득하므로 `src/test/kotlin/com/heymoa/support/RecordingInvitationEmailSender.kt`에 둔다.**

- [ ] **Step 2: 실패 확인** — `./gradlew test --tests '*CreateWorkspaceInvitationServiceIT'` FAIL

- [ ] **Step 3: 이벤트·핸들러·발송 구현**

```kotlin
// application/dto/WorkspaceInvitationCreatedEvent.kt — token은 로그에 찍지 않는다 (toString 제외)
data class WorkspaceInvitationCreatedEvent(
    val invitationId: String,
    val inviteeEmail: String,
    val workspaceName: String,
    val inviterName: String,
    val token: String,
    val expiresAt: Instant,
) {
    override fun toString() = "WorkspaceInvitationCreatedEvent(invitationId=$invitationId)"
}
```

```kotlin
// application/SendInvitationEmailHandler.kt
data class InvitationEmail(
    val to: String,
    val workspaceName: String,
    val inviterName: String,
    val acceptUrl: String,
    val expiresAt: Instant,
)

interface SendInvitationEmailHandler {
    fun send(email: InvitationEmail)
}
```

```kotlin
// application/InvitationEmailListener.kt — 커밋 후 실행. 실패해도 초대는 이미 저장됐다.
@Component
class InvitationEmailListener(
    private val sendInvitationEmailHandler: SendInvitationEmailHandler,
    @Value("\${app.web.base-url}") private val webBaseUrl: String,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun on(event: WorkspaceInvitationCreatedEvent) {
        try {
            sendInvitationEmailHandler.send(
                InvitationEmail(
                    to = event.inviteeEmail,
                    workspaceName = event.workspaceName,
                    inviterName = event.inviterName,
                    acceptUrl = "$webBaseUrl/invite?token=${event.token}",
                    expiresAt = event.expiresAt,
                ),
            )
        } catch (e: Exception) {
            // ponytail: 재시도 없음 — 가입자는 인앱 알림이 남고, 미가입자는 만료 후 재초대가 복구 경로
            log.warn("초대 이메일 발송 실패: invitationId={}", event.invitationId, e)
        }
    }
}
```

```kotlin
// infra/email/InvitationEmailProperties.kt
@ConfigurationProperties(prefix = "invitation.email")
data class InvitationEmailProperties(
    val enabled: Boolean = false,
    val from: String = "no-reply@heymoa.app",
    val region: String = "ap-northeast-2",
)
```

```kotlin
// infra/email/SesInvitationEmailSender.kt
@Component
@ConditionalOnProperty("invitation.email.enabled", havingValue = "true")
class SesInvitationEmailSender(private val properties: InvitationEmailProperties) : SendInvitationEmailHandler {
    private val client: SesV2Client = SesV2Client.builder()
        .region(Region.of(properties.region))
        .build()

    override fun send(email: InvitationEmail) {
        val subject = "${email.inviterName}님이 ${email.workspaceName} 워크스페이스에 초대했습니다"
        val html = """
            <div style="font-family:sans-serif;max-width:480px;margin:0 auto;padding:32px 16px">
              <h2 style="font-weight:500">${email.workspaceName} 워크스페이스 초대</h2>
              <p>${email.inviterName}님이 회원님을 HeyMoa의 <b>${email.workspaceName}</b> 워크스페이스에 초대했습니다.</p>
              <p style="margin:28px 0">
                <a href="${email.acceptUrl}"
                   style="background:#0c0a09;color:#fff;text-decoration:none;padding:12px 24px;border-radius:9999px">
                  초대 수락하기</a>
              </p>
              <p style="color:#78716c;font-size:13px">이 링크는 1일 후 만료됩니다. 본인이 요청하지 않았다면 무시하세요.</p>
            </div>
        """.trimIndent()
        client.sendEmail { req ->
            req.fromEmailAddress(properties.from)
                .destination { it.toAddresses(email.to) }
                .content { content ->
                    content.simple { simple ->
                        simple.subject { it.data(subject).charset("UTF-8") }
                            .body { body -> body.html { it.data(html).charset("UTF-8") } }
                    }
                }
        }
    }
}
```

```kotlin
// infra/email/LoggingInvitationEmailSender.kt — 로컬·테스트 기본값
@Component
@ConditionalOnProperty("invitation.email.enabled", havingValue = "false", matchIfMissing = true)
class LoggingInvitationEmailSender : SendInvitationEmailHandler {
    private val log = LoggerFactory.getLogger(javaClass)
    override fun send(email: InvitationEmail) {
        log.info("초대 이메일(발송 비활성): to={}, workspace={}", email.to, email.workspaceName)
    }
}
```

`build.gradle.kts`: `implementation(platform("software.amazon.awssdk:bom:2.31.24"))` + `implementation("software.amazon.awssdk:sesv2")`. `application.yml`에 `invitation.email.enabled: ${INVITATION_EMAIL_ENABLED:false}` / `from: no-reply@heymoa.app` / `region: ap-northeast-2`, `application-test.yml`에 `invitation.email.enabled: false`. `@ConfigurationProperties` 등록은 기존 프로퍼티 클래스 패턴(`@EnableConfigurationProperties` 위치)을 따른다.

- [ ] **Step 4: 생성 서비스 개편**

```kotlin
@Service
class CreateWorkspaceInvitationService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val userRepository: UserRepository,
    private val workspaceRepository: WorkspaceRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
    private val appendNotificationHandler: AppendNotificationHandler,
    private val invitationTokenCodec: InvitationTokenCodec,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: CreateWorkspaceInvitationCommand): WorkspaceInvitationResult {
        workspaceAccessHandler.requireAdmin(command.workspaceId, command.inviterUserId)

        val email = command.email.trim().lowercase()
        val invitee = userRepository.findByEmail(email)
        if (invitee != null &&
            workspaceMemberRepository.findByWorkspaceIdAndUserId(command.workspaceId, requireNotNull(invitee.id)) != null
        ) {
            throw AlreadyWorkspaceMemberException()
        }

        val existing = workspaceInvitationRepository.findPendingForUpdate(command.workspaceId, email)
        if (existing != null) {
            // 만료된 PENDING을 밀어내지 않으면 부분 유니크 인덱스가 재초대를 영구히 막는다
            if (existing.isExpired(clock.instant())) existing.expire() else throw DuplicatePendingInvitationException()
        }

        val issued = invitationTokenCodec.issue()
        val expiresAt = clock.instant().plus(EXPIRY)
        val invitation = try {
            workspaceInvitationRepository.save(
                WorkspaceInvitation.create(
                    workspaceId = command.workspaceId,
                    inviterUserId = command.inviterUserId,
                    inviteeUserId = invitee?.id,
                    inviteeEmail = email,
                    tokenDigest = issued.digest,
                    expiresAt = expiresAt,
                    role = command.role,
                ),
            )
        } catch (e: DataIntegrityViolationException) {
            throw DuplicatePendingInvitationException(cause = e)
        }
        val invitationId = requireNotNull(invitation.id) { "저장된 초대 ID가 없습니다." }
        if (invitee != null) {
            appendNotificationHandler.appendWorkspaceInvitation(requireNotNull(invitee.id), invitationId)
        }

        val workspace = requireNotNull(workspaceRepository.findById(command.workspaceId)) { "워크스페이스가 없습니다." }
        val inviter = requireNotNull(userRepository.findById(command.inviterUserId)) { "초대자 정보가 없습니다." }
        eventPublisher.publishEvent(
            WorkspaceInvitationCreatedEvent(
                invitationId = invitationId,
                inviteeEmail = email,
                workspaceName = workspace.name,
                inviterName = inviter.name,
                token = issued.token,
                expiresAt = expiresAt,
            ),
        )

        log.info("워크스페이스 초대 생성: workspaceId={}, invitationId={}", command.workspaceId, invitationId)
        return WorkspaceInvitationResult.from(invitation)
    }

    companion object {
        private val EXPIRY: Duration = Duration.ofDays(1)
    }
}
```

`InviteeNotFoundException`·`AppErrorType.INVITEE_NOT_FOUND`·핸들러 매핑·관련 DocsTest 케이스(`createWorkspaceInvitation_InviteeNotFoundException`)를 삭제한다.

- [ ] **Step 5: IT 통과 확인** — `./gradlew test --tests '*CreateWorkspaceInvitationServiceIT'` PASS
- [ ] **Step 6: 전체 테스트** — `./gradlew test` (지워진 404 계약을 참조하는 DocsTest·E2E가 깨지면 이 태스크에서 함께 수정)
- [ ] **Step 7: spotless + 커밋** — `feat: 초대 생성 개편 — 미가입자 허용·만료 밀어내기·SES 발송 이벤트`

---

### Task 3: 토큰 수락 API + 기존 처리 API 만료 검사 (서브이슈 ③)

**Files:**
- Create: `src/main/kotlin/com/heymoa/workspace/application/AcceptWorkspaceInvitationByTokenService.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/application/exception/InvitationExpiredException.kt`, `InvitationEmailMismatchException.kt`
- Modify: `AcceptWorkspaceInvitationService.kt`, `DeclineWorkspaceInvitationService.kt`, `CancelWorkspaceInvitationService.kt` (만료 검사)
- Modify: `AppErrorType.kt`, `GlobalExceptionHandler.kt`
- Test: `src/test/kotlin/com/heymoa/workspace/application/AcceptWorkspaceInvitationByTokenServiceIT.kt`, 기존 `AcceptWorkspaceInvitationServiceIT.kt`(만료 케이스 추가)

**Interfaces:**
- Consumes: Task 1 `findByTokenDigestForUpdate`/`assignInvitee`/`isExpired`/`expire`, Task 2 `RecordingInvitationEmailSender`
- Produces: `AcceptWorkspaceInvitationByTokenService.invoke(token: String, userId: String): WorkspaceInvitationResult`, `AppErrorType.INVITATION_EXPIRED`(409)·`INVITATION_EMAIL_MISMATCH`(403)

- [ ] **Step 1: 실패하는 IT 작성** — 케이스: ① 가입자 초대 토큰 수락 성공(멤버 추가 + ACCEPTED) ② 미가입자 초대를 새 유저가 수락하면 inviteeUserId가 연결된다 ③ 없는 토큰 404 ④ 만료된 초대 409 + **DB 상태가 EXPIRED로 남는다**(noRollbackFor 검증) ⑤ 초대 이메일과 다른 계정 403 ⑥ 이미 멤버 409 ⑦ 토큰 수락과 인앱 수락 경합 시 성공 1·`InvitationNotPendingException` 1 (APP-63의 `runConcurrently` 패턴 재사용). 토큰 원본은 `RecordingInvitationEmailSender.lastEmail.acceptUrl`에서 추출한다.

```kotlin
@Test
fun `만료된 초대는 409를 반환하고 EXPIRED로 전이가 남는다`() {
    val f = fixture()
    val token = tokenOf(f) // recordingSender.lastEmail.acceptUrl에서 token= 뒤를 파싱
    forceExpire(f.invitationId)

    assertThatThrownBy { acceptWorkspaceInvitationByTokenService(token, f.inviteeId) }
        .isInstanceOf(InvitationExpiredException::class.java)
    assertThat(requireNotNull(workspaceInvitationRepository.findById(f.invitationId)).status)
        .isEqualTo(WorkspaceInvitationStatus.EXPIRED)
}
```

- [ ] **Step 2: 실패 확인**
- [ ] **Step 3: 구현**

```kotlin
// 예외 2종 — 기존 예외와 같은 BaseException 상속 패턴
class InvitationExpiredException(message: String = "만료된 초대입니다.") : BaseException(message)
class InvitationEmailMismatchException(message: String = "초대 대상 이메일이 아닙니다.") : BaseException(message)

// AppErrorType 추가
INVITATION_EXPIRED(HttpStatus.CONFLICT, "만료된 초대입니다."),
INVITATION_EMAIL_MISMATCH(HttpStatus.FORBIDDEN, "초대 대상 이메일이 아닙니다."),
```

```kotlin
@Service
class AcceptWorkspaceInvitationByTokenService(
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
    private val userRepository: UserRepository,
    private val invitationTokenCodec: InvitationTokenCodec,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    // EXPIRED 전이를 커밋하면서 409를 던지기 위해 noRollbackFor
    @Transactional(noRollbackFor = [InvitationExpiredException::class])
    operator fun invoke(token: String, userId: String): WorkspaceInvitationResult {
        val invitation = workspaceInvitationRepository.findByTokenDigestForUpdate(invitationTokenCodec.digest(token))
            ?: throw InvitationNotFoundException()
        expireIfNeeded(invitation)
        if (invitation.status != WorkspaceInvitationStatus.PENDING) {
            throw InvitationNotPendingException()
        }
        val user = userRepository.findById(userId) ?: throw UserNotFoundException()
        if (user.email.trim().lowercase() != invitation.inviteeEmail) {
            throw InvitationEmailMismatchException()
        }
        if (workspaceMemberRepository.findByWorkspaceIdAndUserId(invitation.workspaceId, userId) != null) {
            throw AlreadyWorkspaceMemberException()
        }
        if (invitation.inviteeUserId == null) {
            invitation.assignInvitee(userId)
        }
        workspaceMemberRepository.save(
            WorkspaceMember(workspaceId = invitation.workspaceId, userId = userId, role = invitation.role),
        )
        invitation.accept()

        log.info("토큰으로 초대 수락: invitationId={}, userId={}", invitation.id, userId)
        return WorkspaceInvitationResult.from(invitation)
    }

    private fun expireIfNeeded(invitation: WorkspaceInvitation) {
        if (invitation.status == WorkspaceInvitationStatus.PENDING && invitation.isExpired(clock.instant())) {
            invitation.expire()
            throw InvitationExpiredException()
        }
    }
}
```

기존 `Accept`/`Decline`/`Cancel` 서비스: `@Transactional(noRollbackFor = [InvitationExpiredException::class])`로 바꾸고, 접근 검사 다음·PENDING 검사 앞에 동일한 `expireIfNeeded` 로직(각 서비스에 private 메서드로 3줄 — 세 서비스가 공유하는 Handler로 뽑지 않는다, 3줄 중복이 더 싸다)을 넣는다. `Clock` 주입 추가. `GlobalExceptionHandler`의 `when`에 두 예외 매핑 추가.

- [ ] **Step 4: IT 통과 + 기존 초대 IT 만료 케이스 추가 통과**
- [ ] **Step 5: 전체 테스트** — `./gradlew test`
- [ ] **Step 6: spotless + 커밋** — `feat: 토큰 초대 수락 API — 이메일 일치 강제·1일 만료`

---

### Task 4: 컨트롤러·계약·목록 반영 + E2E (서브이슈 ④)

**Files:**
- Modify: `WorkspaceInvitationController.kt` (accept-by-token 엔드포인트)
- Create: `presentation/api/dto/AcceptInvitationByTokenRequest.kt`
- Modify: `WorkspaceInvitationResponse.kt`·`WorkspaceInvitationResult.kt`·`WorkspaceInvitationProjection.kt`·`WorkspaceInvitationQueryDaoImpl.kt` (미가입자 leftJoin + expiresAt)
- Modify: `NotificationProjection.kt`·`NotificationQueryDaoImpl.kt`·`NotificationResponse.kt` (expiresAt)
- Modify: `ExposedEnumContractTest.kt` (EXPIRED), `DocsFixtures.kt`, `WorkspaceInvitationControllerDocsTest.kt`, `NotificationControllerDocsTest.kt`
- Test: `WorkspaceInvitationControllerE2eTest.kt` (토큰 수락 시나리오 추가)

**Interfaces:**
- Consumes: Task 3 서비스·예외
- Produces: `POST /v1/invitations/accept-by-token` (operationId `acceptInvitationByToken`) — 웹 Task 5가 이 operationId로 생성된 훅 `useAcceptInvitationByToken`을 사용. 응답 필드 `expiresAt`(ISO-8601), `inviteeName` nullable

- [ ] **Step 1: 실패하는 DocsTest 추가**
  - `acceptInvitationByToken_Success` / `_InvitationNotFoundException`(404) / `_InvitationExpiredException`(409) / `_InvitationEmailMismatchException`(403). 401 반복 문서화는 만들지 않는다.
  - 초대 목록·알림 응답에 `expiresAt`(`format = "date-time"`), `inviteeName` optional/nullable 반영. `DocsFixtures`에 `INVITATION_EXPIRES_AT` 추가.

```kotlin
// 요청 DTO — 토큰은 base64url 43자
data class AcceptInvitationByTokenRequest(
    @field:NotBlank @field:Size(max = 64)
    val token: String,
)
```

```kotlin
// 컨트롤러 추가 엔드포인트
@PostMapping("/v1/invitations/accept-by-token")
fun acceptInvitationByToken(
    @AuthenticationPrincipal principal: UserPrincipal,
    @Valid @RequestBody request: AcceptInvitationByTokenRequest,
): ResponseEntity<AppResponse<WorkspaceInvitationActionResponse>> {
    val result = acceptWorkspaceInvitationByTokenService(request.token, principal.userId)
    return ResponseEntity.ok(AppResponse.success(WorkspaceInvitationActionResponse.from(result)))
}
```

- [ ] **Step 2: 목록·알림 반영 구현**

```kotlin
// WorkspaceInvitationProjection — 미가입자는 이름·이미지가 없다. 이메일은 초대 행이 원본.
data class WorkspaceInvitationProjection @QueryProjection constructor(
    val invitationId: String,
    val inviteeName: String?,
    val inviteeEmail: String,
    val inviteeImage: String?,
    val role: WorkspaceMemberRole,
    val inviterName: String,
    val createdAt: Instant,
    val expiresAt: Instant,
)
```

```kotlin
// WorkspaceInvitationQueryDaoImpl — invitee를 leftJoin으로, email은 invitation 컬럼에서
.select(
    QWorkspaceInvitationProjection(
        workspaceInvitation.id,
        invitee.name,
        workspaceInvitation.inviteeEmail,
        invitee.image,
        workspaceInvitation.role,
        inviter.name,
        workspaceInvitation.createdAt,
        workspaceInvitation.expiresAt,
    ),
)
.from(workspaceInvitation)
.leftJoin(invitee).on(invitee.id.eq(workspaceInvitation.inviteeUserId))
.join(inviter).on(inviter.id.eq(workspaceInvitation.inviterUserId))
```

`NotificationProjection`에 `val expiresAt: Instant` 추가(조인은 기존 invitations 조인에서 컬럼만 추가), `NotificationResponse`·`WorkspaceInvitationResponse`에 `expiresAt` 노출, `WorkspaceInvitationResult`에 `inviteeEmail`·`expiresAt` 추가. `ExposedEnumContractTest`의 `WorkspaceInvitationStatus` 라인을 `containsExactly("PENDING", "ACCEPTED", "DECLINED", "CANCELED", "EXPIRED")`로.

- [ ] **Step 3: DocsTest·QueryDao IT 통과 확인**
- [ ] **Step 4: E2E 시나리오 추가** — 관리자 초대 생성(미가입 이메일) → `RecordingInvitationEmailSender`에서 acceptUrl의 토큰 추출 → 새 유저를 리포지토리로 직접 생성(가입 대체, 초대 이메일과 동일 주소) → 그 유저 JWT 쿠키로 `POST /v1/invitations/accept-by-token` → 200 + 멤버 목록에 등장 → 같은 토큰 재수락 409
- [ ] **Step 5: 전체 빌드 + 계약 산출** — `rm -rf build/generated-snippets build/api-spec && ./gradlew spotlessCheck build openapi3` → `build/api-spec/openapi3.yml`에 `acceptInvitationByToken`·`expiresAt` 존재 확인 (산출물은 커밋 금지)
- [ ] **Step 6: 커밋** — `feat: 토큰 수락 엔드포인트·미가입자 목록·expiresAt 계약 반영`

---

### Task 5: 웹 — 계약 갱신 + `/invite` 랜딩 페이지 (서브이슈 ⑤, heymoa-web)

**사전 준비 (사용자 확인 후):** heymoa-web 로컬 dev의 `AGENTS.md` 수정분 처리 확인 → `git pull origin dev` → `feature/app-148-멤버-초대-이메일-발송-및-확대` 브랜치 생성. 서버 통합 브랜치에서 `./gradlew openapi3` 산출물을 웹 루트 `openapi3.yml`로 복사.

**Files:**
- Modify: `openapi3.yml`(복사), `lib/mocks/handlers.ts`, `lib/auth/paths.ts`
- Create: `app/invite/page.tsx`, `components/workspace/invite-landing.tsx`
- Test: `components/workspace/invite-landing.test.tsx`, `lib/auth/paths.test.ts`(케이스 추가)

**Interfaces:**
- Consumes: orval 재생성 훅 `useAcceptInvitationByToken` (`lib/api/generated/workspace-invitations/workspace-invitations`), 기존 `useAuth`(`components/auth/auth-provider`), `buildGoogleOAuthUrl`(`lib/auth/paths`)
- Produces: `/invite?token=...` 라우트

- [ ] **Step 1: 계약 갱신** — `pnpm orval` → `useAcceptInvitationByToken` 생성 확인. `lib/mocks/handlers.ts`에 명시적 목 추가(`success: true`, `workspaceId` 포함). 기존 초대·알림 목의 응답에 `expiresAt`(미래 ISO 문자열) 필드 추가.
- [ ] **Step 2: `paths.ts` returnTo 허용** — `allowedReturnPaths`에 `"/invite"` 추가 + `paths.test.ts`에 `normalizeReturnTo("/invite?token=abc") === "/invite?token=abc"` 케이스.
- [ ] **Step 3: 실패하는 컴포넌트 테스트 작성** — 케이스: 토큰 없음 → "유효하지 않은 초대 링크" / 미로그인 → 구글 로그인 버튼(href에 returnTo=/invite?token=...) / 로그인 → mutation 자동 호출 → 성공 시 `/w/{workspaceId}` replace / 에러 코드별 문구(`INVITATION_EXPIRED`·`INVITATION_EMAIL_MISMATCH`·`INVITATION_NOT_FOUND`·`ALREADY_WORKSPACE_MEMBER`).
- [ ] **Step 4: 구현**

```tsx
// app/invite/page.tsx — Server Component는 파라미터 전달만
import { InviteLanding } from "@/components/workspace/invite-landing";

export default async function InvitePage({
  searchParams,
}: {
  searchParams: Promise<Record<string, string | string[] | undefined>>;
}) {
  const query = await searchParams;
  const token = Array.isArray(query.token) ? query.token[0] : query.token;
  return <InviteLanding token={token ?? null} />;
}
```

```tsx
// components/workspace/invite-landing.tsx — 핵심 로직 (스타일은 기존 카드·CTA 규칙)
"use client";
// useAuth로 로그인 판별 → 미로그인이면 buildGoogleOAuthUrl(`/invite?token=${token}`) 링크 버튼.
// 로그인 상태면 useEffect에서 acceptByToken.mutate({ data: { token } }) 1회 호출(가드 ref).
// onSuccess: router.replace(`/w/${workspaceId}`) — workspaceId는 응답 data에서.
// onError: errorCodeOf(error)로 분기:
//   INVITATION_EXPIRED → "초대가 만료되었습니다. 관리자에게 다시 초대를 요청해 주세요."
//   INVITATION_EMAIL_MISMATCH → "이 초대는 다른 이메일 계정용입니다. 초대받은 계정으로 로그인해 주세요."
//   INVITATION_NOT_FOUND(또는 토큰 없음) → "유효하지 않은 초대 링크입니다."
//   ALREADY_WORKSPACE_MEMBER → 이미 멤버 안내 후 홈("/") 이동 버튼
// 로딩 동안은 카드 스켈레톤 — 페이지 전체 스피너 금지 (AGENTS.md 로딩 규칙)
```

- [ ] **Step 5: 테스트 통과 + 검증** — `pnpm test:run && pnpm lint && pnpm build`
- [ ] **Step 6: 커밋** — `feat: 초대 이메일 랜딩 /invite — 토큰 자동 수락`

---

### Task 6: 웹 — 멤버 탭·알림 벨 만료 반영 (서브이슈 ⑥, heymoa-web)

**Files:**
- Modify: `components/settings/members-settings.tsx`, `components/notification/notification-bell.tsx`
- Test: 기존 `members-settings.test.tsx`, `notification-bell.test.tsx`에 케이스 추가

**Interfaces:**
- Consumes: Task 5에서 재생성된 모델(`expiresAt`, `inviteeName` nullable, `EXPIRED` status)

- [ ] **Step 1: 실패하는 테스트 추가**
  - members: 미가입자 초대 행은 이름 없이 이메일만 표시 / `expiresAt`이 과거면 "만료됨" 배지 표시(취소 버튼은 유지)
  - bell: `invitation.expiresAt`이 과거인 PENDING 초대는 수락/거절 버튼 대신 "만료됨" 라벨 / `EXPIRED` 상태 라벨 "만료됨"
- [ ] **Step 2: 구현**
  - `members-settings.tsx` 대기 초대 행: `invitation.inviteeName ?? invitation.inviteeEmail`을 주 텍스트로, 이름이 있으면 이메일을 보조 텍스트로(기존 348·351행 구조 유지). `new Date(invitation.expiresAt) < new Date()`면 `<Badge variant="outline">만료됨</Badge>` 추가 — 시간 비교는 렌더 시점 1회, hydration 불일치 방지를 위해 `useState(() => Date.now())` 초기값 사용
  - `notification-bell.tsx`: `STATUS_LABEL`에 `EXPIRED: "만료됨"` 추가. PENDING이면서 `expiresAt` 과거면 수락/거절 대신 라벨 렌더
- [ ] **Step 3: 통과 + 검증** — `pnpm test:run && pnpm lint && pnpm build`
- [ ] **Step 4: 커밋** — `feat: 멤버 탭·알림 벨 초대 만료·미가입자 표시`

---

## Self-Review 결과

- 스펙 커버리지: §3→Task 1, §4·6→Task 2, §5→Task 3, §5 기존 API·계약→Task 4, §7→Task 5·6, §8→각 태스크 테스트 단계, §9→운영 체크리스트(코드 외, 사용자 담당). 누락 없음.
- EXPIRED 전이의 트랜잭션 롤백 문제는 `noRollbackFor`로 해결 — 409를 던지면서 전이는 커밋된다 (Task 3 Step 1 ④가 이를 명시적으로 검증).
- E2E의 토큰 획득은 `RecordingInvitationEmailSender`(@TestConfiguration) 경유 — Task 2에서 만들고 Task 4가 재사용.
- 타입 일관성: `create(...)` 시그니처·`findPendingForUpdate`·`InvitationToken`·operationId `acceptInvitationByToken` 명칭이 태스크 간 동일함을 확인.
