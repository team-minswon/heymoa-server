# Common Idempotency Layer Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the analysis-specific idempotency gate with a shared PostgreSQL-backed HTTP idempotency layer that stores and replays the first request's status, body, and content type.

**Architecture:** Add `com.realillust.idempotency` as an independent package with domain, application, persistence, and presentation layers. `IdempotencyFilter` runs after API key authentication for `POST /v1/analyses`, claims a scoped idempotency key, captures the downstream HTTP response, stores it as `COMPLETED`, and replays it for later same-fingerprint requests. `analysis` no longer depends on idempotency classes.

**Tech Stack:** Kotlin, Spring Boot Web MVC/Security, Spring Data JPA, PostgreSQL/Flyway, RestAssured, JUnit 5, AssertJ.

---

## File Structure

Create:

- `src/main/resources/db/migration/V8__create_idempotency_keys.sql`
  - Creates the common `idempotency_keys` table.
- `src/main/kotlin/com/realillust/idempotency/domain/IdempotencyKey.kt`
  - JPA entity for claimed/completed idempotency records.
- `src/main/kotlin/com/realillust/idempotency/domain/IdempotencyKeyStatus.kt`
  - `PROCESSING`, `COMPLETED`.
- `src/main/kotlin/com/realillust/idempotency/application/IdempotencyClaimResult.kt`
  - Sealed result for `Claimed`, `Replay`, `Conflict`, `InProgress`.
- `src/main/kotlin/com/realillust/idempotency/application/IdempotencyRequestContext.kt`
  - Application input for key claim.
- `src/main/kotlin/com/realillust/idempotency/application/IdempotencyKeyRepository.kt`
  - Repository port.
- `src/main/kotlin/com/realillust/idempotency/application/IdempotencyCoordinator.kt`
  - Transactional claim/complete logic.
- `src/main/kotlin/com/realillust/idempotency/application/IdempotencyFingerprint.kt`
  - SHA-256 fingerprint builder.
- `src/main/kotlin/com/realillust/idempotency/application/exception/IdempotencyConflictException.kt`
- `src/main/kotlin/com/realillust/idempotency/application/exception/IdempotencyInProgressException.kt`
- `src/main/kotlin/com/realillust/idempotency/application/exception/IdempotencyInvalidKeyException.kt`
- `src/main/kotlin/com/realillust/idempotency/infra/persistence/IdempotencyKeyJpaRepository.kt`
- `src/main/kotlin/com/realillust/idempotency/infra/persistence/IdempotencyKeyRepositoryImpl.kt`
- `src/main/kotlin/com/realillust/idempotency/presentation/CachedBodyHttpServletRequest.kt`
- `src/main/kotlin/com/realillust/idempotency/presentation/IdempotencyFilter.kt`
- `src/main/kotlin/com/realillust/idempotency/presentation/IdempotencyRoutePolicy.kt`
- `src/main/kotlin/com/realillust/idempotency/presentation/IdempotencyRequestAttributes.kt`
- `src/test/kotlin/com/realillust/idempotency/application/IdempotencyCoordinatorTest.kt`
- `src/test/kotlin/com/realillust/idempotency/application/IdempotencyFingerprintTest.kt`
- `src/test/kotlin/com/realillust/idempotency/presentation/IdempotencyFilterE2eTest.kt`

Modify:

- `src/main/kotlin/com/realillust/common/presentation/api/security/SecurityConfig.kt`
  - Add `IdempotencyFilter` after `ApiKeyAuthenticationFilter`.
- `src/main/kotlin/com/realillust/common/presentation/api/GlobalExceptionHandler.kt`
  - Move idempotency exception imports to common package, map invalid key, and mark binding/body parsing errors as skip-persist.
- `src/main/kotlin/com/realillust/common/presentation/api/response/AppErrorType.kt`
  - Add `IDEMPOTENCY_INVALID_KEY`.
- `src/main/kotlin/com/realillust/analysis/presentation/api/AnalysisV1Controller.kt`
  - Remove `Idempotency-Key` header parameter.
- `src/main/kotlin/com/realillust/analysis/application/dto/CreateAnalysisReceiptCommand.kt`
  - Remove `idempotencyKey`.
- `src/main/kotlin/com/realillust/analysis/application/dto/AnalysisAdmissionContext.kt`
  - Remove `idempotencyKey`.
- `src/main/kotlin/com/realillust/analysis/application/AnalysisReceiptService.kt`
  - Remove `IdempotencyGate` dependency and idempotency branches.
- Delete analysis-specific idempotency classes and tests after common tests cover the behavior.

Delete:

- `src/main/kotlin/com/realillust/analysis/application/IdempotencyGate.kt`
- `src/main/kotlin/com/realillust/analysis/application/IdempotencyResult.kt`
- `src/main/kotlin/com/realillust/analysis/application/PersistentIdempotencyGate.kt`
- `src/main/kotlin/com/realillust/analysis/application/IdempotencyHasher.kt`
- `src/main/kotlin/com/realillust/analysis/application/AnalysisIdempotencyKeyRepository.kt`
- `src/main/kotlin/com/realillust/analysis/application/exception/IdempotencyConflictException.kt`
- `src/main/kotlin/com/realillust/analysis/application/exception/IdempotencyInProgressException.kt`
- `src/main/kotlin/com/realillust/analysis/domain/AnalysisIdempotencyKey.kt`
- `src/main/kotlin/com/realillust/analysis/domain/AnalysisIdempotencyKeyStatus.kt`
- `src/main/kotlin/com/realillust/analysis/infra/persistence/AnalysisIdempotencyKeyJpaRepository.kt`
- `src/main/kotlin/com/realillust/analysis/infra/persistence/AnalysisIdempotencyKeyRepositoryImpl.kt`
- `src/test/kotlin/com/realillust/analysis/application/IdempotencyHasherTest.kt`
- `src/test/kotlin/com/realillust/analysis/infra/persistence/AnalysisIdempotencyKeyRepositoryTest.kt`

Keep or rewrite:

- `src/test/kotlin/com/realillust/analysis/presentation/AnalysisIdempotencyE2eTest.kt`
  - Prefer replacing with `idempotency/presentation/IdempotencyFilterE2eTest.kt` so the test ownership follows the new package.

---

### Task 1: Add Common Idempotency Persistence Model

**Files:**

- Create: `src/main/resources/db/migration/V8__create_idempotency_keys.sql`
- Create: `src/main/kotlin/com/realillust/idempotency/domain/IdempotencyKey.kt`
- Create: `src/main/kotlin/com/realillust/idempotency/domain/IdempotencyKeyStatus.kt`
- Create: `src/main/kotlin/com/realillust/idempotency/application/IdempotencyKeyRepository.kt`
- Create: `src/main/kotlin/com/realillust/idempotency/infra/persistence/IdempotencyKeyJpaRepository.kt`
- Create: `src/main/kotlin/com/realillust/idempotency/infra/persistence/IdempotencyKeyRepositoryImpl.kt`
- Test: `src/test/kotlin/com/realillust/idempotency/infra/persistence/IdempotencyKeyRepositoryTest.kt`

- [ ] **Step 1: Write the failing repository test**

Create `src/test/kotlin/com/realillust/idempotency/infra/persistence/IdempotencyKeyRepositoryTest.kt`:

```kotlin
package com.realillust.idempotency.infra.persistence

import com.realillust.apikey.application.ApiKeyRepository
import com.realillust.apikey.application.ApiKeyService
import com.realillust.idempotency.application.IdempotencyKeyRepository
import com.realillust.idempotency.domain.IdempotencyKey
import com.realillust.idempotency.domain.IdempotencyKeyStatus
import com.realillust.organization.application.OrganizationEntitlementRepository
import com.realillust.organization.application.OrganizationMemberRepository
import com.realillust.organization.application.OrganizationRepository
import com.realillust.organization.domain.Organization
import com.realillust.organization.domain.OrganizationEntitlement
import com.realillust.organization.domain.OrganizationMember
import com.realillust.organization.domain.OrganizationRole
import com.realillust.organization.domain.PlanCode
import com.realillust.support.AbstractIntegrationTest
import com.realillust.user.application.UserRepository
import com.realillust.user.domain.User
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime

class IdempotencyKeyRepositoryTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val apiKeyService: ApiKeyService,
    private val idempotencyKeyRepository: IdempotencyKeyRepository,
) : AbstractIntegrationTest() {

    @Test
    fun `idempotency key can be saved and found by scoped key`() {
        val owner = createUser("idempotency-repo@example.com")
        val organization = createOrganization(owner, "org_common_idempotency")
        val apiKey = apiKeyService.createApiKey(owner.id, organization.publicId, "Idempotency key")
        val apiKeyEntity = requireNotNull(apiKeyRepository.findByKeyId(apiKey.id))
        val now = OffsetDateTime.now()

        val saved = idempotencyKeyRepository.save(
            IdempotencyKey(
                organizationId = organization.id,
                apiKeyId = apiKeyEntity.id,
                idempotencyKey = "test-key-123",
                requestFingerprint = "a".repeat(64),
                status = IdempotencyKeyStatus.PROCESSING,
                lockedUntil = now.plusMinutes(5),
                expiresAt = now.plusHours(24),
            ),
        )

        val found = idempotencyKeyRepository.findByScopedKey(
            organizationId = organization.id,
            apiKeyId = apiKeyEntity.id,
            idempotencyKey = "test-key-123",
        )

        assertThat(saved.id).isGreaterThan(0)
        assertThat(found).isNotNull
        assertThat(found?.requestFingerprint).isEqualTo("a".repeat(64))
        assertThat(found?.status).isEqualTo(IdempotencyKeyStatus.PROCESSING)
    }

    private fun createUser(email: String): User = userRepository.save(
        User(name = "Idempotency Repo User", email = email, emailVerified = true, image = null),
    )

    private fun createOrganization(user: User, publicId: String): Organization {
        val organization = organizationRepository.save(
            Organization(publicId = publicId, name = "$publicId organization"),
        )
        organizationMemberRepository.save(
            OrganizationMember(organizationId = organization.id, userId = user.id, role = OrganizationRole.OWNER),
        )
        organizationEntitlementRepository.save(
            OrganizationEntitlement(organizationId = organization.id, planCode = PlanCode.FREE),
        )
        return organization
    }
}
```

- [ ] **Step 2: Run the repository test to verify it fails**

Run:

```bash
rtk ./gradlew test --tests com.realillust.idempotency.infra.persistence.IdempotencyKeyRepositoryTest
```

Expected: FAIL because `IdempotencyKeyRepository` and related classes do not exist.

- [ ] **Step 3: Add Flyway migration**

Create `src/main/resources/db/migration/V8__create_idempotency_keys.sql`:

```sql
create table idempotency_keys (
    id bigserial primary key,
    organization_id bigint not null references organizations(id) on delete cascade,
    api_key_id bigint not null references api_keys(id),
    idempotency_key varchar(255) not null,
    request_fingerprint varchar(64) not null,
    status varchar(32) not null,
    response_status_code integer,
    response_body text,
    response_content_type varchar(255),
    locked_until timestamp with time zone,
    completed_at timestamp with time zone,
    expires_at timestamp with time zone not null,
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null,
    constraint uk_idempotency_keys_scoped_key
        unique (organization_id, api_key_id, idempotency_key)
);

create index idx_idempotency_keys_lookup
    on idempotency_keys (organization_id, api_key_id, idempotency_key);

create index idx_idempotency_keys_expires_at
    on idempotency_keys (expires_at);
```

- [ ] **Step 4: Add domain status**

Create `src/main/kotlin/com/realillust/idempotency/domain/IdempotencyKeyStatus.kt`:

```kotlin
package com.realillust.idempotency.domain

enum class IdempotencyKeyStatus {
    PROCESSING,
    COMPLETED,
}
```

- [ ] **Step 5: Add domain entity**

Create `src/main/kotlin/com/realillust/idempotency/domain/IdempotencyKey.kt`:

```kotlin
package com.realillust.idempotency.domain

import com.realillust.common.infra.persistence.AuditableEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.OffsetDateTime

@Entity
@Table(name = "idempotency_keys")
class IdempotencyKey(
    @Column(name = "organization_id", nullable = false)
    val organizationId: Long,

    @Column(name = "api_key_id", nullable = false)
    val apiKeyId: Long,

    @Column(name = "idempotency_key", nullable = false, length = 255)
    val idempotencyKey: String,

    @Column(name = "request_fingerprint", nullable = false, length = 64)
    val requestFingerprint: String,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    var status: IdempotencyKeyStatus,

    @Column(name = "response_status_code")
    var responseStatusCode: Int? = null,

    @Column(name = "response_body", columnDefinition = "text")
    var responseBody: String? = null,

    @Column(name = "response_content_type", length = 255)
    var responseContentType: String? = null,

    @Column(name = "locked_until")
    var lockedUntil: OffsetDateTime? = null,

    @Column(name = "completed_at")
    var completedAt: OffsetDateTime? = null,

    @Column(name = "expires_at", nullable = false)
    var expiresAt: OffsetDateTime,
) : AuditableEntity() {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0L

    fun isProcessing(now: OffsetDateTime): Boolean =
        status == IdempotencyKeyStatus.PROCESSING && lockedUntil?.isAfter(now) == true

    fun isStaleProcessing(now: OffsetDateTime): Boolean =
        status == IdempotencyKeyStatus.PROCESSING && lockedUntil?.isAfter(now) != true

    fun reclaim(lockedUntil: OffsetDateTime, expiresAt: OffsetDateTime) {
        this.status = IdempotencyKeyStatus.PROCESSING
        this.lockedUntil = lockedUntil
        this.expiresAt = expiresAt
    }

    fun complete(statusCode: Int, body: String, contentType: String?, completedAt: OffsetDateTime) {
        this.status = IdempotencyKeyStatus.COMPLETED
        this.responseStatusCode = statusCode
        this.responseBody = body
        this.responseContentType = contentType
        this.completedAt = completedAt
        this.lockedUntil = null
    }
}
```

- [ ] **Step 6: Add repository port and adapter**

Create `src/main/kotlin/com/realillust/idempotency/application/IdempotencyKeyRepository.kt`:

```kotlin
package com.realillust.idempotency.application

import com.realillust.idempotency.domain.IdempotencyKey

interface IdempotencyKeyRepository {
    fun save(key: IdempotencyKey): IdempotencyKey

    fun findByScopedKey(
        organizationId: Long,
        apiKeyId: Long,
        idempotencyKey: String,
    ): IdempotencyKey?
}
```

Create `src/main/kotlin/com/realillust/idempotency/infra/persistence/IdempotencyKeyJpaRepository.kt`:

```kotlin
package com.realillust.idempotency.infra.persistence

import com.realillust.idempotency.domain.IdempotencyKey
import org.springframework.data.jpa.repository.JpaRepository

interface IdempotencyKeyJpaRepository : JpaRepository<IdempotencyKey, Long> {
    fun findByOrganizationIdAndApiKeyIdAndIdempotencyKey(
        organizationId: Long,
        apiKeyId: Long,
        idempotencyKey: String,
    ): IdempotencyKey?
}
```

Create `src/main/kotlin/com/realillust/idempotency/infra/persistence/IdempotencyKeyRepositoryImpl.kt`:

```kotlin
package com.realillust.idempotency.infra.persistence

import com.realillust.idempotency.application.IdempotencyKeyRepository
import com.realillust.idempotency.domain.IdempotencyKey
import org.springframework.stereotype.Repository

@Repository
class IdempotencyKeyRepositoryImpl(
    private val jpaRepository: IdempotencyKeyJpaRepository,
) : IdempotencyKeyRepository {
    override fun save(key: IdempotencyKey): IdempotencyKey = jpaRepository.save(key)

    override fun findByScopedKey(
        organizationId: Long,
        apiKeyId: Long,
        idempotencyKey: String,
    ): IdempotencyKey? = jpaRepository.findByOrganizationIdAndApiKeyIdAndIdempotencyKey(
        organizationId = organizationId,
        apiKeyId = apiKeyId,
        idempotencyKey = idempotencyKey,
    )
}
```

- [ ] **Step 7: Run the repository test**

Run:

```bash
rtk ./gradlew test --tests com.realillust.idempotency.infra.persistence.IdempotencyKeyRepositoryTest
```

Expected: PASS.

- [ ] **Step 8: Commit**

Run:

```bash
rtk git add src/main/resources/db/migration/V8__create_idempotency_keys.sql src/main/kotlin/com/realillust/idempotency src/test/kotlin/com/realillust/idempotency
rtk git commit -m "feat: add common idempotency persistence"
```

---

### Task 2: Add Fingerprint And Coordinator

**Files:**

- Create: `src/main/kotlin/com/realillust/idempotency/application/IdempotencyFingerprint.kt`
- Create: `src/main/kotlin/com/realillust/idempotency/application/IdempotencyRequestContext.kt`
- Create: `src/main/kotlin/com/realillust/idempotency/application/IdempotencyClaimResult.kt`
- Create: `src/main/kotlin/com/realillust/idempotency/application/IdempotencyCoordinator.kt`
- Create: `src/main/kotlin/com/realillust/idempotency/application/exception/IdempotencyConflictException.kt`
- Create: `src/main/kotlin/com/realillust/idempotency/application/exception/IdempotencyInProgressException.kt`
- Create: `src/main/kotlin/com/realillust/idempotency/application/exception/IdempotencyInvalidKeyException.kt`
- Test: `src/test/kotlin/com/realillust/idempotency/application/IdempotencyFingerprintTest.kt`
- Test: `src/test/kotlin/com/realillust/idempotency/application/IdempotencyCoordinatorTest.kt`

- [ ] **Step 1: Write fingerprint tests**

Create `src/test/kotlin/com/realillust/idempotency/application/IdempotencyFingerprintTest.kt`:

```kotlin
package com.realillust.idempotency.application

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class IdempotencyFingerprintTest {

    @Test
    fun `same method route and body produce same fingerprint`() {
        val first = IdempotencyFingerprint.create(
            method = "POST",
            routeId = "POST /v1/analyses",
            body = """{"input":{"kind":"test"}}""".toByteArray(),
        )
        val second = IdempotencyFingerprint.create(
            method = "post",
            routeId = "POST /v1/analyses",
            body = """{"input":{"kind":"test"}}""".toByteArray(),
        )

        assertThat(first).isEqualTo(second)
        assertThat(first).hasSize(64)
    }

    @Test
    fun `different raw body produces different fingerprint`() {
        val first = IdempotencyFingerprint.create(
            method = "POST",
            routeId = "POST /v1/analyses",
            body = """{"input":{"kind":"a"}}""".toByteArray(),
        )
        val second = IdempotencyFingerprint.create(
            method = "POST",
            routeId = "POST /v1/analyses",
            body = """{"input":{"kind":"b"}}""".toByteArray(),
        )

        assertThat(first).isNotEqualTo(second)
    }
}
```

- [ ] **Step 2: Write coordinator tests**

Create `src/test/kotlin/com/realillust/idempotency/application/IdempotencyCoordinatorTest.kt`:

```kotlin
package com.realillust.idempotency.application

import com.realillust.apikey.application.ApiKeyRepository
import com.realillust.apikey.application.ApiKeyService
import com.realillust.idempotency.domain.IdempotencyKey
import com.realillust.idempotency.domain.IdempotencyKeyStatus
import com.realillust.organization.application.OrganizationEntitlementRepository
import com.realillust.organization.application.OrganizationMemberRepository
import com.realillust.organization.application.OrganizationRepository
import com.realillust.organization.domain.Organization
import com.realillust.organization.domain.OrganizationEntitlement
import com.realillust.organization.domain.OrganizationMember
import com.realillust.organization.domain.OrganizationRole
import com.realillust.organization.domain.PlanCode
import com.realillust.support.AbstractIntegrationTest
import com.realillust.user.application.UserRepository
import com.realillust.user.domain.User
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime

class IdempotencyCoordinatorTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val apiKeyService: ApiKeyService,
    private val idempotencyKeyRepository: IdempotencyKeyRepository,
    private val idempotencyCoordinator: IdempotencyCoordinator,
) : AbstractIntegrationTest() {

    @Test
    fun `new key is claimed as processing`() {
        val fixture = createFixture("claim-new@example.com", "org_claim_new")
        val context = fixture.context("claim-key", "f".repeat(64))

        val result = idempotencyCoordinator.claim(context)

        assertThat(result).isInstanceOf(IdempotencyClaimResult.Claimed::class.java)
        val stored = idempotencyKeyRepository.findByScopedKey(
            organizationId = fixture.organization.id,
            apiKeyId = fixture.apiKeyId,
            idempotencyKey = "claim-key",
        )
        assertThat(stored?.status).isEqualTo(IdempotencyKeyStatus.PROCESSING)
    }

    @Test
    fun `completed same fingerprint returns replay`() {
        val fixture = createFixture("replay@example.com", "org_replay")
        val context = fixture.context("replay-key", "a".repeat(64))
        idempotencyCoordinator.claim(context)
        idempotencyCoordinator.complete(
            context = context,
            statusCode = 202,
            responseBody = """{"success":true}""",
            contentType = "application/json",
        )

        val result = idempotencyCoordinator.claim(context)

        assertThat(result).isEqualTo(
            IdempotencyClaimResult.Replay(
                statusCode = 202,
                responseBody = """{"success":true}""",
                contentType = "application/json",
            ),
        )
    }

    @Test
    fun `same key with different fingerprint returns conflict`() {
        val fixture = createFixture("conflict@example.com", "org_conflict")
        idempotencyCoordinator.claim(fixture.context("conflict-key", "a".repeat(64)))

        val result = idempotencyCoordinator.claim(fixture.context("conflict-key", "b".repeat(64)))

        assertThat(result).isEqualTo(IdempotencyClaimResult.Conflict)
    }

    @Test
    fun `active processing same fingerprint returns in progress`() {
        val fixture = createFixture("progress@example.com", "org_progress")
        val context = fixture.context("progress-key", "c".repeat(64))
        idempotencyCoordinator.claim(context)

        val result = idempotencyCoordinator.claim(context)

        assertThat(result).isEqualTo(IdempotencyClaimResult.InProgress)
    }

    @Test
    fun `stale processing same fingerprint can be reclaimed`() {
        val fixture = createFixture("stale@example.com", "org_stale")
        val past = OffsetDateTime.now().minusMinutes(1)
        idempotencyKeyRepository.save(
            IdempotencyKey(
                organizationId = fixture.organization.id,
                apiKeyId = fixture.apiKeyId,
                idempotencyKey = "stale-key",
                requestFingerprint = "d".repeat(64),
                status = IdempotencyKeyStatus.PROCESSING,
                lockedUntil = past,
                expiresAt = past.plusHours(24),
            ),
        )

        val result = idempotencyCoordinator.claim(fixture.context("stale-key", "d".repeat(64)))

        assertThat(result).isInstanceOf(IdempotencyClaimResult.Claimed::class.java)
    }

    private fun createFixture(email: String, organizationPublicId: String): Fixture {
        val owner = userRepository.save(User(name = "Idempotency User", email = email, emailVerified = true, image = null))
        val organization = organizationRepository.save(Organization(publicId = organizationPublicId, name = organizationPublicId))
        organizationMemberRepository.save(
            OrganizationMember(organizationId = organization.id, userId = owner.id, role = OrganizationRole.OWNER),
        )
        organizationEntitlementRepository.save(
            OrganizationEntitlement(organizationId = organization.id, planCode = PlanCode.FREE),
        )
        val createdKey = apiKeyService.createApiKey(owner.id, organization.publicId, "idempotency")
        val apiKey = requireNotNull(apiKeyRepository.findByKeyId(createdKey.id))
        return Fixture(organization = organization, apiKeyId = apiKey.id)
    }

    private data class Fixture(val organization: Organization, val apiKeyId: Long) {
        fun context(idempotencyKey: String, fingerprint: String): IdempotencyRequestContext =
            IdempotencyRequestContext(
                organizationId = organization.id,
                apiKeyId = apiKeyId,
                idempotencyKey = idempotencyKey,
                requestFingerprint = fingerprint,
            )
    }
}
```

- [ ] **Step 3: Run tests to verify they fail**

Run:

```bash
rtk ./gradlew test --tests com.realillust.idempotency.application.IdempotencyFingerprintTest --tests com.realillust.idempotency.application.IdempotencyCoordinatorTest
```

Expected: FAIL because application classes do not exist.

- [ ] **Step 4: Add fingerprint builder**

Create `src/main/kotlin/com/realillust/idempotency/application/IdempotencyFingerprint.kt`:

```kotlin
package com.realillust.idempotency.application

import java.security.MessageDigest

object IdempotencyFingerprint {
    fun create(method: String, routeId: String, body: ByteArray): String {
        val bodyHash = sha256Hex(body)
        val source = "${method.uppercase()}\n$routeId\n$bodyHash"
        return sha256Hex(source.toByteArray(Charsets.UTF_8))
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }
}
```

- [ ] **Step 5: Add claim result and request context**

Create `src/main/kotlin/com/realillust/idempotency/application/IdempotencyRequestContext.kt`:

```kotlin
package com.realillust.idempotency.application

data class IdempotencyRequestContext(
    val organizationId: Long,
    val apiKeyId: Long,
    val idempotencyKey: String,
    val requestFingerprint: String,
)
```

Create `src/main/kotlin/com/realillust/idempotency/application/IdempotencyClaimResult.kt`:

```kotlin
package com.realillust.idempotency.application

sealed interface IdempotencyClaimResult {
    data object Claimed : IdempotencyClaimResult
    data object Conflict : IdempotencyClaimResult
    data object InProgress : IdempotencyClaimResult

    data class Replay(
        val statusCode: Int,
        val responseBody: String,
        val contentType: String?,
    ) : IdempotencyClaimResult
}
```

- [ ] **Step 6: Add idempotency exceptions**

Create `src/main/kotlin/com/realillust/idempotency/application/exception/IdempotencyConflictException.kt`:

```kotlin
package com.realillust.idempotency.application.exception

import com.realillust.common.domain.BaseException

class IdempotencyConflictException(message: String = "Idempotency key conflict") : BaseException(message)
```

Create `src/main/kotlin/com/realillust/idempotency/application/exception/IdempotencyInProgressException.kt`:

```kotlin
package com.realillust.idempotency.application.exception

import com.realillust.common.domain.BaseException

class IdempotencyInProgressException(message: String = "Idempotency request is already in progress") :
    BaseException(message)
```

Create `src/main/kotlin/com/realillust/idempotency/application/exception/IdempotencyInvalidKeyException.kt`:

```kotlin
package com.realillust.idempotency.application.exception

import com.realillust.common.domain.BaseException

class IdempotencyInvalidKeyException(message: String = "Idempotency key is invalid") : BaseException(message)
```

- [ ] **Step 7: Add coordinator**

Create `src/main/kotlin/com/realillust/idempotency/application/IdempotencyCoordinator.kt`:

```kotlin
package com.realillust.idempotency.application

import com.realillust.idempotency.domain.IdempotencyKey
import com.realillust.idempotency.domain.IdempotencyKeyStatus
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

@Component
class IdempotencyCoordinator(
    private val repository: IdempotencyKeyRepository,
) {
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun claim(context: IdempotencyRequestContext): IdempotencyClaimResult {
        val now = OffsetDateTime.now()
        val existing = repository.findByScopedKey(
            organizationId = context.organizationId,
            apiKeyId = context.apiKeyId,
            idempotencyKey = context.idempotencyKey,
        )

        if (existing != null) {
            return resolveExisting(existing = existing, context = context, now = now)
        }

        return try {
            repository.save(
                IdempotencyKey(
                    organizationId = context.organizationId,
                    apiKeyId = context.apiKeyId,
                    idempotencyKey = context.idempotencyKey,
                    requestFingerprint = context.requestFingerprint,
                    status = IdempotencyKeyStatus.PROCESSING,
                    lockedUntil = now.plusMinutes(PROCESSING_LOCK_MINUTES),
                    expiresAt = now.plusHours(RETENTION_HOURS),
                ),
            )
            IdempotencyClaimResult.Claimed
        } catch (e: DataIntegrityViolationException) {
            IdempotencyClaimResult.InProgress
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun complete(
        context: IdempotencyRequestContext,
        statusCode: Int,
        responseBody: String,
        contentType: String?,
    ) {
        val key = repository.findByScopedKey(
            organizationId = context.organizationId,
            apiKeyId = context.apiKeyId,
            idempotencyKey = context.idempotencyKey,
        ) ?: return

        if (key.requestFingerprint != context.requestFingerprint || key.status == IdempotencyKeyStatus.COMPLETED) {
            return
        }

        key.complete(
            statusCode = statusCode,
            body = responseBody,
            contentType = contentType,
            completedAt = OffsetDateTime.now(),
        )
        repository.save(key)
    }

    private fun resolveExisting(
        existing: IdempotencyKey,
        context: IdempotencyRequestContext,
        now: OffsetDateTime,
    ): IdempotencyClaimResult {
        if (existing.requestFingerprint != context.requestFingerprint) {
            return IdempotencyClaimResult.Conflict
        }

        return when (existing.status) {
            IdempotencyKeyStatus.COMPLETED -> IdempotencyClaimResult.Replay(
                statusCode = requireNotNull(existing.responseStatusCode),
                responseBody = existing.responseBody.orEmpty(),
                contentType = existing.responseContentType,
            )

            IdempotencyKeyStatus.PROCESSING -> {
                if (existing.isProcessing(now)) {
                    IdempotencyClaimResult.InProgress
                } else {
                    existing.reclaim(
                        lockedUntil = now.plusMinutes(PROCESSING_LOCK_MINUTES),
                        expiresAt = now.plusHours(RETENTION_HOURS),
                    )
                    repository.save(existing)
                    IdempotencyClaimResult.Claimed
                }
            }
        }
    }

    companion object {
        private const val PROCESSING_LOCK_MINUTES = 5L
        private const val RETENTION_HOURS = 24L
    }
}
```

- [ ] **Step 8: Run application tests**

Run:

```bash
rtk ./gradlew test --tests com.realillust.idempotency.application.IdempotencyFingerprintTest --tests com.realillust.idempotency.application.IdempotencyCoordinatorTest
```

Expected: PASS.

- [ ] **Step 9: Commit**

Run:

```bash
rtk git add src/main/kotlin/com/realillust/idempotency src/test/kotlin/com/realillust/idempotency
rtk git commit -m "feat: add idempotency coordinator"
```

---

### Task 3: Add Presentation Filter, Route Policy, And Error Mapping

**Files:**

- Create: `src/main/kotlin/com/realillust/idempotency/presentation/CachedBodyHttpServletRequest.kt`
- Create: `src/main/kotlin/com/realillust/idempotency/presentation/IdempotencyFilter.kt`
- Create: `src/main/kotlin/com/realillust/idempotency/presentation/IdempotencyRoutePolicy.kt`
- Create: `src/main/kotlin/com/realillust/idempotency/presentation/IdempotencyRequestAttributes.kt`
- Modify: `src/main/kotlin/com/realillust/common/presentation/api/GlobalExceptionHandler.kt`
- Modify: `src/main/kotlin/com/realillust/common/presentation/api/response/AppErrorType.kt`
- Modify: `src/main/kotlin/com/realillust/common/presentation/api/security/SecurityConfig.kt`

- [ ] **Step 1: Add invalid key error type**

Modify `AppErrorType.kt` idempotency section to include:

```kotlin
IDEMPOTENCY_CONFLICT(HttpStatus.CONFLICT, "동일한 멱등성 키로 다른 요청이 이미 처리되었습니다."),
IDEMPOTENCY_IN_PROGRESS(HttpStatus.CONFLICT, "동일한 멱등성 키의 요청이 현재 처리 중입니다."),
IDEMPOTENCY_INVALID_KEY(HttpStatus.BAD_REQUEST, "멱등성 키가 올바르지 않습니다."),
```

- [ ] **Step 2: Move idempotency exception imports and add skip-persist attributes**

Modify `GlobalExceptionHandler.kt` imports:

```kotlin
import com.realillust.idempotency.application.exception.IdempotencyConflictException
import com.realillust.idempotency.application.exception.IdempotencyInProgressException
import com.realillust.idempotency.application.exception.IdempotencyInvalidKeyException
import com.realillust.idempotency.presentation.IdempotencyRequestAttributes
import jakarta.servlet.http.HttpServletRequest
```

Modify `handleBaseException` mapping:

```kotlin
is IdempotencyConflictException -> AppErrorType.IDEMPOTENCY_CONFLICT

is IdempotencyInProgressException -> AppErrorType.IDEMPOTENCY_IN_PROGRESS

is IdempotencyInvalidKeyException -> AppErrorType.IDEMPOTENCY_INVALID_KEY
```

Change the method signatures for Spring pre-endpoint errors:

```kotlin
@ExceptionHandler(MethodArgumentNotValidException::class)
fun handleMethodArgumentNotValidException(
    e: MethodArgumentNotValidException,
    request: HttpServletRequest,
): ResponseEntity<AppResponse<Unit>> {
    request.setAttribute(IdempotencyRequestAttributes.SKIP_PERSIST, true)
    log.warn("ValidationException: {}", e.message, e)

    val errorType = AppErrorType.BAD_REQUEST
    val response = AppResponse.error(errorType)
    return ResponseEntity(response, errorType.status)
}

@ExceptionHandler(HttpMessageNotReadableException::class)
fun handleHttpMessageNotReadableException(
    e: HttpMessageNotReadableException,
    request: HttpServletRequest,
): ResponseEntity<AppResponse<Unit>> {
    request.setAttribute(IdempotencyRequestAttributes.SKIP_PERSIST, true)
    log.warn("HttpMessageNotReadableException: {}", e.message, e)

    val errorType = AppErrorType.BAD_REQUEST
    val response = AppResponse.error(errorType)
    return ResponseEntity(response, errorType.status)
}
```

- [ ] **Step 3: Add request attribute constants**

Create `src/main/kotlin/com/realillust/idempotency/presentation/IdempotencyRequestAttributes.kt`:

```kotlin
package com.realillust.idempotency.presentation

object IdempotencyRequestAttributes {
    const val SKIP_PERSIST = "idempotency.skipPersist"
}
```

- [ ] **Step 4: Add route policy**

Create `src/main/kotlin/com/realillust/idempotency/presentation/IdempotencyRoutePolicy.kt`:

```kotlin
package com.realillust.idempotency.presentation

import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpMethod
import org.springframework.stereotype.Component

@Component
class IdempotencyRoutePolicy {
    fun resolveRouteId(request: HttpServletRequest): String? {
        if (!request.method.equals(HttpMethod.POST.name(), ignoreCase = true)) {
            return null
        }

        val path = request.servletPath
        return if (path == ANALYSES_PATH) {
            "POST $ANALYSES_PATH"
        } else {
            null
        }
    }

    companion object {
        private const val ANALYSES_PATH = "/v1/analyses"
    }
}
```

- [ ] **Step 5: Add cached request wrapper**

Create `src/main/kotlin/com/realillust/idempotency/presentation/CachedBodyHttpServletRequest.kt`:

```kotlin
package com.realillust.idempotency.presentation

import jakarta.servlet.ReadListener
import jakarta.servlet.ServletInputStream
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletRequestWrapper
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.InputStreamReader

class CachedBodyHttpServletRequest(request: HttpServletRequest) : HttpServletRequestWrapper(request) {
    val cachedBody: ByteArray = request.inputStream.readAllBytes()

    override fun getInputStream(): ServletInputStream {
        val input = ByteArrayInputStream(cachedBody)
        return object : ServletInputStream() {
            override fun read(): Int = input.read()
            override fun isFinished(): Boolean = input.available() == 0
            override fun isReady(): Boolean = true
            override fun setReadListener(readListener: ReadListener?) = Unit
        }
    }

    override fun getReader(): BufferedReader =
        BufferedReader(InputStreamReader(inputStream, characterEncoding ?: Charsets.UTF_8.name()))
}
```

- [ ] **Step 6: Add idempotency filter**

Create `src/main/kotlin/com/realillust/idempotency/presentation/IdempotencyFilter.kt`:

```kotlin
package com.realillust.idempotency.presentation

import com.realillust.common.presentation.api.response.AppErrorType
import com.realillust.common.presentation.api.response.AppResponse
import com.realillust.common.presentation.api.security.ApiKeyPrincipal
import com.realillust.idempotency.application.IdempotencyClaimResult
import com.realillust.idempotency.application.IdempotencyCoordinator
import com.realillust.idempotency.application.IdempotencyFingerprint
import com.realillust.idempotency.application.IdempotencyRequestContext
import com.realillust.idempotency.application.exception.IdempotencyInvalidKeyException
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.MediaType
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import org.springframework.web.util.ContentCachingResponseWrapper
import tools.jackson.databind.ObjectMapper

@Component
class IdempotencyFilter(
    private val routePolicy: IdempotencyRoutePolicy,
    private val coordinator: IdempotencyCoordinator,
    private val objectMapper: ObjectMapper,
) : OncePerRequestFilter() {

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        val routeId = routePolicy.resolveRouteId(request)
        val key = request.getHeader(IDEMPOTENCY_KEY_HEADER)?.trim()

        if (routeId == null || key.isNullOrBlank()) {
            filterChain.doFilter(request, response)
            return
        }

        if (key.length > MAX_KEY_LENGTH) {
            throw IdempotencyInvalidKeyException()
        }

        val principal = SecurityContextHolder.getContext().authentication?.principal as? ApiKeyPrincipal
        if (principal == null) {
            filterChain.doFilter(request, response)
            return
        }

        val cachedRequest = CachedBodyHttpServletRequest(request)
        val requestFingerprint = IdempotencyFingerprint.create(
            method = cachedRequest.method,
            routeId = routeId,
            body = cachedRequest.cachedBody,
        )
        val context = IdempotencyRequestContext(
            organizationId = principal.organizationId,
            apiKeyId = principal.apiKeyId,
            idempotencyKey = key,
            requestFingerprint = requestFingerprint,
        )

        when (val claim = coordinator.claim(context)) {
            is IdempotencyClaimResult.Replay -> writeReplay(response, claim)
            IdempotencyClaimResult.Conflict -> writeError(response, AppErrorType.IDEMPOTENCY_CONFLICT)
            IdempotencyClaimResult.InProgress -> writeError(response, AppErrorType.IDEMPOTENCY_IN_PROGRESS)
            IdempotencyClaimResult.Claimed -> executeAndPersist(cachedRequest, response, filterChain, context)
        }
    }

    private fun executeAndPersist(
        request: CachedBodyHttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
        context: IdempotencyRequestContext,
    ) {
        val wrappedResponse = ContentCachingResponseWrapper(response)
        filterChain.doFilter(request, wrappedResponse)

        if (request.getAttribute(IdempotencyRequestAttributes.SKIP_PERSIST) != true) {
            coordinator.complete(
                context = context,
                statusCode = wrappedResponse.status,
                responseBody = String(wrappedResponse.contentAsByteArray, response.characterEncoding?.let(Charsets::forName) ?: Charsets.UTF_8),
                contentType = wrappedResponse.contentType,
            )
        }

        wrappedResponse.copyBodyToResponse()
    }

    private fun writeReplay(response: HttpServletResponse, replay: IdempotencyClaimResult.Replay) {
        response.status = replay.statusCode
        response.contentType = replay.contentType ?: MediaType.APPLICATION_JSON_VALUE
        response.writer.write(replay.responseBody)
    }

    private fun writeError(response: HttpServletResponse, errorType: AppErrorType) {
        response.status = errorType.status.value()
        response.contentType = MediaType.APPLICATION_JSON_VALUE
        response.writer.write(objectMapper.writeValueAsString(AppResponse.error(errorType)))
    }

    companion object {
        private const val IDEMPOTENCY_KEY_HEADER = "Idempotency-Key"
        private const val MAX_KEY_LENGTH = 255
    }
}
```

- [ ] **Step 7: Register filter after API key authentication**

Modify `SecurityConfig.kt` constructor:

```kotlin
private val apiKeyAuthenticationFilter: ApiKeyAuthenticationFilter,
private val idempotencyFilter: IdempotencyFilter,
```

Add import:

```kotlin
import com.realillust.idempotency.presentation.IdempotencyFilter
```

Modify `apiKeySecurityFilterChain`:

```kotlin
http.addFilterBefore(apiKeyAuthenticationFilter, UsernamePasswordAuthenticationFilter::class.java)
http.addFilterAfter(idempotencyFilter, ApiKeyAuthenticationFilter::class.java)
return http.build()
```

- [ ] **Step 8: Run compile-focused tests**

Run:

```bash
rtk ./gradlew test --tests com.realillust.idempotency.application.IdempotencyCoordinatorTest
```

Expected: PASS.

- [ ] **Step 9: Commit**

Run:

```bash
rtk git add src/main/kotlin/com/realillust/idempotency src/main/kotlin/com/realillust/common/presentation/api src/main/kotlin/com/realillust/common/presentation/api/security/SecurityConfig.kt
rtk git commit -m "feat: add idempotency http filter"
```

---

### Task 4: Remove Analysis-Owned Idempotency

**Files:**

- Modify: `src/main/kotlin/com/realillust/analysis/presentation/api/AnalysisV1Controller.kt`
- Modify: `src/main/kotlin/com/realillust/analysis/application/dto/CreateAnalysisReceiptCommand.kt`
- Modify: `src/main/kotlin/com/realillust/analysis/application/dto/AnalysisAdmissionContext.kt`
- Modify: `src/main/kotlin/com/realillust/analysis/application/AnalysisReceiptService.kt`
- Delete analysis idempotency classes listed in file structure.

- [ ] **Step 1: Remove idempotency header from controller**

Modify `AnalysisV1Controller.createAnalysis` to:

```kotlin
@PostMapping
fun createAnalysis(
    @AuthenticationPrincipal principal: ApiKeyPrincipal,
    @RequestBody requestPayload: ObjectNode,
): ResponseEntity<AppResponse<AnalysisReceiptResult>> {
    val command = CreateAnalysisReceiptCommand(
        organizationId = principal.organizationId,
        apiKeyId = principal.apiKeyId,
        requestPayload = requestPayload,
    )
    val result = analysisReceiptService.createAnalysisReceipt(command = command)

    return ResponseEntity
        .status(HttpStatus.ACCEPTED)
        .body(AppResponse.success(result))
}
```

Remove the unused `RequestHeader` import.

- [ ] **Step 2: Remove command idempotency field**

Modify `CreateAnalysisReceiptCommand.kt`:

```kotlin
package com.realillust.analysis.application.dto

import tools.jackson.databind.node.ObjectNode

data class CreateAnalysisReceiptCommand(
    val organizationId: Long,
    val apiKeyId: Long,
    val requestPayload: ObjectNode,
)
```

- [ ] **Step 3: Remove admission context idempotency field**

Modify `AnalysisAdmissionContext.kt`:

```kotlin
package com.realillust.analysis.application.dto

import tools.jackson.databind.node.ObjectNode

data class AnalysisAdmissionContext(
    val organizationId: Long,
    val apiKeyId: Long,
    val requestPayload: ObjectNode,
)
```

- [ ] **Step 4: Simplify receipt service**

Modify `AnalysisReceiptService.kt` constructor and `createAnalysisReceipt`:

```kotlin
@Service
class AnalysisReceiptService(
    private val analysisRepository: AnalysisRepository,
    private val analysisPublicIdGenerator: AnalysisPublicIdGenerator,
    private val analysisAdmissionPipeline: AnalysisAdmissionPipeline,
    private val analysisUsageHandler: AnalysisUsageHandler,
    private val analysisJobHandler: AnalysisJobHandler,
) {
    @Transactional
    fun createAnalysisReceipt(command: CreateAnalysisReceiptCommand): AnalysisReceiptResult {
        val context = AnalysisAdmissionContext(
            organizationId = command.organizationId,
            apiKeyId = command.apiKeyId,
            requestPayload = command.requestPayload,
        )

        val usageReservationGrant = analysisAdmissionPipeline.admit(context)

        val saved = analysisRepository.save(
            Analysis(
                publicId = analysisPublicIdGenerator.generate(),
                organizationId = command.organizationId,
                apiKeyId = command.apiKeyId,
                source = AnalysisSource.API,
                status = AnalysisStatus.RECEIVED,
                requestPayload = command.requestPayload,
            ),
        )
        analysisUsageHandler.createReservation(usageReservationGrant, saved.id)
        analysisJobHandler.create(saved.id)

        return AnalysisReceiptResult(
            analysisId = saved.publicId.toString(),
            status = saved.status.name,
        )
    }
}
```

Remove imports:

```kotlin
import com.realillust.analysis.application.exception.IdempotencyInProgressException
import org.springframework.dao.DataIntegrityViolationException
```

- [ ] **Step 5: Delete analysis idempotency classes**

Run:

```bash
rtk rm src/main/kotlin/com/realillust/analysis/application/IdempotencyGate.kt
rtk rm src/main/kotlin/com/realillust/analysis/application/IdempotencyResult.kt
rtk rm src/main/kotlin/com/realillust/analysis/application/PersistentIdempotencyGate.kt
rtk rm src/main/kotlin/com/realillust/analysis/application/IdempotencyHasher.kt
rtk rm src/main/kotlin/com/realillust/analysis/application/AnalysisIdempotencyKeyRepository.kt
rtk rm src/main/kotlin/com/realillust/analysis/application/exception/IdempotencyConflictException.kt
rtk rm src/main/kotlin/com/realillust/analysis/application/exception/IdempotencyInProgressException.kt
rtk rm src/main/kotlin/com/realillust/analysis/domain/AnalysisIdempotencyKey.kt
rtk rm src/main/kotlin/com/realillust/analysis/domain/AnalysisIdempotencyKeyStatus.kt
rtk rm src/main/kotlin/com/realillust/analysis/infra/persistence/AnalysisIdempotencyKeyJpaRepository.kt
rtk rm src/main/kotlin/com/realillust/analysis/infra/persistence/AnalysisIdempotencyKeyRepositoryImpl.kt
rtk rm src/test/kotlin/com/realillust/analysis/application/IdempotencyHasherTest.kt
rtk rm src/test/kotlin/com/realillust/analysis/infra/persistence/AnalysisIdempotencyKeyRepositoryTest.kt
```

- [ ] **Step 6: Find and fix stale references**

Run:

```bash
rtk rg -n "AnalysisIdempotency|IdempotencyGate|IdempotencyResult|PersistentIdempotencyGate|IdempotencyHasher|analysis\\.application\\.exception\\.Idempotency|idempotencyKey" src/main/kotlin src/test/kotlin
```

Expected: no output from `src/main/kotlin/com/realillust/analysis` or `src/test/kotlin/com/realillust/analysis`.

- [ ] **Step 7: Remove obsolete analysis service idempotency tests**

Modify `AnalysisReceiptServiceTest.kt`:

- Remove imports:

```kotlin
import com.realillust.analysis.application.exception.IdempotencyConflictException
import com.realillust.analysis.application.exception.IdempotencyInProgressException
import com.realillust.analysis.domain.AnalysisIdempotencyKey
import com.realillust.analysis.domain.AnalysisIdempotencyKeyStatus
import org.assertj.core.api.Assertions.assertThatThrownBy
```

- Remove constructor dependency:

```kotlin
private val idempotencyKeyRepository: AnalysisIdempotencyKeyRepository,
```

- Delete these test methods completely:

```text
멱등성 키가 지정된 최초 요청 시 RECEIVED 응답을 반환하고 완료 시 COMPLETED 상태로 저장한다
멱등성 키가 지정된 두 번째 요청(이미 완료됨)인 경우 기존 분석 결과를 재현하고 새로운 분석을 생성하지 않는다
동일한 Idempotency-Key지만 다른 바디로 요청을 보내면 IdempotencyConflictException 에러를 던진다
처리 중인 동일 멱등키 요청인 경우 IdempotencyInProgressException 에러를 던진다
```

Keep the existing test:

```text
API key context와 JSON payload로 analysis receipt를 생성한다
```

- [ ] **Step 8: Run analysis service tests**

Run:

```bash
rtk ./gradlew test --tests com.realillust.analysis.application.AnalysisReceiptServiceTest
```

Expected: PASS.

- [ ] **Step 9: Commit**

Run:

```bash
rtk git add src/main/kotlin/com/realillust/analysis src/test/kotlin/com/realillust/analysis
rtk git commit -m "refactor: remove analysis idempotency coupling"
```

---

### Task 5: Add Common Idempotency E2E Coverage

**Files:**

- Create: `src/test/kotlin/com/realillust/idempotency/presentation/IdempotencyFilterE2eTest.kt`
- Modify/Delete: `src/test/kotlin/com/realillust/analysis/presentation/AnalysisIdempotencyE2eTest.kt`

- [ ] **Step 1: Replace analysis-owned E2E with common E2E**

Delete `src/test/kotlin/com/realillust/analysis/presentation/AnalysisIdempotencyE2eTest.kt`.

Create `src/test/kotlin/com/realillust/idempotency/presentation/IdempotencyFilterE2eTest.kt`:

```kotlin
package com.realillust.idempotency.presentation

import com.realillust.analysis.application.AnalysisRepository
import com.realillust.apikey.application.ApiKeyRepository
import com.realillust.apikey.application.ApiKeyService
import com.realillust.idempotency.application.IdempotencyKeyRepository
import com.realillust.organization.application.OrganizationEntitlementRepository
import com.realillust.organization.application.OrganizationMemberRepository
import com.realillust.organization.application.OrganizationRepository
import com.realillust.organization.domain.Organization
import com.realillust.organization.domain.OrganizationEntitlement
import com.realillust.organization.domain.OrganizationMember
import com.realillust.organization.domain.OrganizationRole
import com.realillust.organization.domain.PlanCode
import com.realillust.support.AbstractE2eTest
import com.realillust.user.application.UserRepository
import com.realillust.user.domain.User
import io.restassured.RestAssured
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors

class IdempotencyFilterE2eTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val apiKeyService: ApiKeyService,
    private val idempotencyKeyRepository: IdempotencyKeyRepository,
    private val analysisRepository: AnalysisRepository,
) : AbstractE2eTest() {

    private lateinit var secretKey: String
    private lateinit var organization: Organization
    private var apiKeyId: Long = 0L

    @BeforeEach
    fun setUpFixture() {
        val owner = createUser("common-idempotency@example.com")
        organization = createOrganization(owner, "org_common_idempotency_e2e")
        val createdKey = apiKeyService.createApiKey(owner.id, organization.publicId, "test-key")
        val apiKey = requireNotNull(apiKeyRepository.findByKeyId(createdKey.id))
        secretKey = createdKey.secretKey
        apiKeyId = apiKey.id
    }

    @Test
    fun `without Idempotency-Key each request creates a new analysis`() {
        val payload = """{"input":{"kind":"no_key"}}"""

        val firstId = postAnalysis(payload = payload, idempotencyKey = null)
            .then()
            .statusCode(HttpStatus.ACCEPTED.value())
            .extract()
            .path<String>("data.analysisId")
        val secondId = postAnalysis(payload = payload, idempotencyKey = null)
            .then()
            .statusCode(HttpStatus.ACCEPTED.value())
            .extract()
            .path<String>("data.analysisId")

        assertThat(firstId).isNotEqualTo(secondId)
    }

    @Test
    fun `same key and same body replays stored response without creating duplicate side effects`() {
        val payload = """{"input":{"kind":"replay"}}"""
        val key = "idem-replay-key"

        val firstId = postAnalysis(payload = payload, idempotencyKey = key)
            .then()
            .statusCode(HttpStatus.ACCEPTED.value())
            .body("success", equalTo(true))
            .extract()
            .path<String>("data.analysisId")

        val secondId = postAnalysis(payload = payload, idempotencyKey = key)
            .then()
            .statusCode(HttpStatus.ACCEPTED.value())
            .body("success", equalTo(true))
            .body("data.analysisId", equalTo(firstId))
            .extract()
            .path<String>("data.analysisId")

        assertThat(secondId).isEqualTo(firstId)
        assertThat(analysisRepository.findByPublicId(java.util.UUID.fromString(firstId))).isNotNull
        assertThat(
            idempotencyKeyRepository.findByScopedKey(
                organizationId = organization.id,
                apiKeyId = apiKeyId,
                idempotencyKey = key,
            ),
        ).isNotNull
    }

    @Test
    fun `same key and different body returns conflict`() {
        val key = "idem-conflict-key"

        postAnalysis(payload = """{"input":{"kind":"first"}}""", idempotencyKey = key)
            .then()
            .statusCode(HttpStatus.ACCEPTED.value())

        postAnalysis(payload = """{"input":{"kind":"second"}}""", idempotencyKey = key)
            .then()
            .statusCode(HttpStatus.CONFLICT.value())
            .body("success", equalTo(false))
            .body("error.code", equalTo("IDEMPOTENCY_CONFLICT"))
    }

    @Test
    fun `concurrent same key accepts one request and rejects active duplicates`() {
        val payload = """{"input":{"kind":"concurrent"}}"""
        val key = "idem-concurrent-key"
        val executor = Executors.newFixedThreadPool(4)

        val futures = (1..4).map {
            CompletableFuture.supplyAsync({
                postAnalysis(payload = payload, idempotencyKey = key)
            }, executor)
        }

        CompletableFuture.allOf(*futures.toTypedArray()).join()
        val responses = futures.map { it.get() }

        assertThat(responses.count { it.statusCode == HttpStatus.ACCEPTED.value() }).isEqualTo(1)
        assertThat(responses.count { it.statusCode == HttpStatus.CONFLICT.value() }).isEqualTo(3)
        responses.filter { it.statusCode == HttpStatus.CONFLICT.value() }.forEach {
            it.then().body("error.code", equalTo("IDEMPOTENCY_IN_PROGRESS"))
        }
        executor.shutdown()
    }

    @Test
    fun `invalid key length returns bad request without storing a row`() {
        val key = "x".repeat(256)

        postAnalysis(payload = """{"input":{"kind":"invalid_key"}}""", idempotencyKey = key)
            .then()
            .statusCode(HttpStatus.BAD_REQUEST.value())
            .body("error.code", equalTo("IDEMPOTENCY_INVALID_KEY"))
    }

    @Test
    fun `authentication failure does not create idempotency row`() {
        RestAssured.given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer invalid")
            .header("Idempotency-Key", "auth-failure-key")
            .body("""{"input":{"kind":"auth_failure"}}""")
            .post("/v1/analyses")
            .then()
            .statusCode(HttpStatus.UNAUTHORIZED.value())

        val stored = idempotencyKeyRepository.findByScopedKey(
            organizationId = organization.id,
            apiKeyId = apiKeyId,
            idempotencyKey = "auth-failure-key",
        )
        assertThat(stored).isNull()
    }

    private fun postAnalysis(payload: String, idempotencyKey: String?) =
        RestAssured.given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer $secretKey")
            .apply {
                if (idempotencyKey != null) {
                    header("Idempotency-Key", idempotencyKey)
                }
            }
            .body(payload)
            .post("/v1/analyses")

    private fun createUser(email: String): User = userRepository.save(
        User(name = "Idempotency E2E User", email = email, emailVerified = true, image = null),
    )

    private fun createOrganization(user: User, publicId: String): Organization {
        val org = organizationRepository.save(Organization(publicId = publicId, name = "$publicId organization"))
        organizationMemberRepository.save(
            OrganizationMember(organizationId = org.id, userId = user.id, role = OrganizationRole.OWNER),
        )
        organizationEntitlementRepository.save(
            OrganizationEntitlement(organizationId = org.id, planCode = PlanCode.FREE),
        )
        return org
    }
}
```

- [ ] **Step 2: Run E2E test**

Run:

```bash
rtk ./gradlew test --tests com.realillust.idempotency.presentation.IdempotencyFilterE2eTest
```

Expected: PASS.

- [ ] **Step 3: Search for old analysis idempotency tests**

Run:

```bash
rtk rg -n "AnalysisIdempotency|IdempotencyHasher|PersistentIdempotencyGate|analysis_idempotency_keys" src/test/kotlin src/main/kotlin src/main/resources/db/migration
```

Expected: only `src/main/resources/db/migration/V6__create_analysis_idempotency_keys.sql` appears. No Kotlin references appear.

- [ ] **Step 4: Commit**

Run:

```bash
rtk git add src/test/kotlin/com/realillust/idempotency src/test/kotlin/com/realillust/analysis
rtk git commit -m "test: cover common idempotency filter"
```

---

### Task 6: Final Formatting And Verification

**Files:**

- All changed files.

- [ ] **Step 1: Run Spotless**

Run:

```bash
rtk ./gradlew spotlessApply
```

Expected: formatting completes successfully.

- [ ] **Step 2: Run targeted idempotency tests**

Run:

```bash
rtk ./gradlew test --tests 'com.realillust.idempotency.*'
```

Expected: PASS.

- [ ] **Step 3: Run full test suite**

Run:

```bash
rtk ./gradlew test
```

Expected: PASS.

- [ ] **Step 4: Verify no analysis idempotency coupling remains**

Run:

```bash
rtk rg -n "IdempotencyGate|PersistentIdempotencyGate|AnalysisIdempotency|analysis\\.application\\.exception\\.Idempotency|idempotencyKey" src/main/kotlin/com/realillust/analysis src/test/kotlin/com/realillust/analysis
```

Expected: no output.

- [ ] **Step 5: Verify common package ownership**

Run:

```bash
rtk find src/main/kotlin/com/realillust/idempotency -type f | sort
```

Expected: files exist under `application`, `domain`, `infra/persistence`, and `presentation`.

- [ ] **Step 6: Commit formatting changes when present**

Run:

```bash
rtk git add src/main/kotlin src/test/kotlin src/main/resources/db/migration
rtk git diff --cached --quiet || rtk git commit -m "chore: verify common idempotency layer"
```

---

## Self-Review Checklist

- Spec coverage:
  - Common `com.realillust.idempotency` package: Tasks 1-3.
  - PostgreSQL `idempotency_keys`: Task 1.
  - HTTP response replay: Task 3 and Task 5.
  - API key authentication before idempotency: Task 3.
  - Analysis dependency removal: Task 4.
  - Conflict, in-progress, invalid key, stale processing: Tasks 2, 3, 5.
  - Final verification: Task 6.
- No implementation step should touch final analysis request/response schema.
- No idempotency key is required for clients.
- No GET/DELETE behavior is changed.
