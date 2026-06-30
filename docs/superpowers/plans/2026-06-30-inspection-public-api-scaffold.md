# Inspection Public API Scaffold Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build the minimum API key authenticated `POST /v1/inspections` scaffold that creates a thin `RECEIVED` inspection receipt.

**Architecture:** Add an `inspections` table and a small `inspection` domain/application/persistence slice. Protect `/v1/inspections` with an API key specific Spring Security chain that produces `ApiKeyPrincipal`, then route the request through no-op admission ports before saving the receipt.

**Tech Stack:** Kotlin 2.3, Spring Boot 4.1, Spring Security, Spring WebMVC, Spring Data JPA, Hibernate JSON mapping, PostgreSQL/Flyway, RestAssured, JUnit 5, AssertJ.

---

## Issue and PR Flow

```mermaid
flowchart TD
    Dev["dev<br/>integration branch"] --> Branch["feat/24/inspection-public-api-scaffold<br/>feature branch"]
    Issue["GitHub Issue #24<br/>feat: scaffold inspection public API"] --> Branch
    Branch --> Spec["Spec commits<br/>design + naming refinements"]
    Spec --> Plan["Plan commits<br/>implementation plan + request handling refinements"]
    Plan --> Impl["Implementation commits<br/>Tasks 1-6"]
    Impl --> Verify["Verification<br/>spotlessCheck + build"]
    Verify --> PR["Draft PR<br/>feat: scaffold inspection public API (#24)"]
    PR --> Review["Review + CI"]
    Review --> Merge["Squash merge to dev<br/>Closes #24"]
```

PR target must be `dev`. The PR body must include `Closes #24`.

## File Structure

Create or modify these files.

### Database

- Create `src/main/resources/db/migration/V5__create_inspections.sql`
  - Adds the `inspections` table with owner fields, receipt status, and `jsonb` request payload.

### Security

- Create `src/main/kotlin/com/realillust/common/presentation/security/ApiKeyPrincipal.kt`
  - Holds `organizationId`, `apiKeyId`, and public `keyId`.
- Create `src/main/kotlin/com/realillust/common/presentation/security/ApiKeyAuthenticationToken.kt`
  - Spring `Authentication` for API key requests.
- Create `src/main/kotlin/com/realillust/common/presentation/security/ApiKeyAuthenticationFilter.kt`
  - Reads Bearer secret, calls `ApiKeyAuthenticator`, and writes `API_KEY_AUTHENTICATION_FAILED` on failure.
- Modify `src/main/kotlin/com/realillust/common/presentation/security/SecurityConfig.kt`
  - Adds a `/v1/inspections/**` filter chain before the existing JWT browser chain.

### Inspection Domain/Application

- Create `src/main/kotlin/com/realillust/inspection/domain/InspectionSource.kt`
- Create `src/main/kotlin/com/realillust/inspection/domain/InspectionStatus.kt`
- Create `src/main/kotlin/com/realillust/inspection/domain/Inspection.kt`
- Create `src/main/kotlin/com/realillust/inspection/domain/InspectionPublicIdGenerator.kt`
- Create `src/main/kotlin/com/realillust/inspection/application/InspectionRepository.kt`
- Create `src/main/kotlin/com/realillust/inspection/application/dto/InspectionAdmissionContext.kt`
- Create `src/main/kotlin/com/realillust/inspection/application/dto/CreateInspectionReceiptCommand.kt`
- Create `src/main/kotlin/com/realillust/inspection/application/dto/InspectionReceiptResult.kt`
- Create `src/main/kotlin/com/realillust/inspection/application/IdempotencyGate.kt`
- Create `src/main/kotlin/com/realillust/inspection/application/RateLimitGate.kt`
- Create `src/main/kotlin/com/realillust/inspection/application/QuotaGate.kt`
- Create `src/main/kotlin/com/realillust/inspection/application/NoopIdempotencyGate.kt`
- Create `src/main/kotlin/com/realillust/inspection/application/NoopRateLimitGate.kt`
- Create `src/main/kotlin/com/realillust/inspection/application/NoopQuotaGate.kt`
- Create `src/main/kotlin/com/realillust/inspection/application/InspectionAdmissionPipeline.kt`
- Create `src/main/kotlin/com/realillust/inspection/application/InspectionReceiptService.kt`

### Inspection Persistence/Presentation

- Create `src/main/kotlin/com/realillust/inspection/infra/persistence/InspectionJpaRepository.kt`
- Create `src/main/kotlin/com/realillust/inspection/infra/persistence/InspectionRepositoryImpl.kt`
- Modify `src/main/kotlin/com/realillust/inspection/presentation/InspectionV1Controller.kt`
- Create `src/main/kotlin/com/realillust/inspection/presentation/dto/InspectionReceiptResponse.kt`

### Tests

- Create `src/test/kotlin/com/realillust/inspection/domain/InspectionPublicIdGeneratorTest.kt`
- Create `src/test/kotlin/com/realillust/inspection/application/InspectionReceiptServiceTest.kt`
- Create `src/test/kotlin/com/realillust/inspection/infra/persistence/InspectionRepositoryTest.kt`
- Create `src/test/kotlin/com/realillust/inspection/presentation/InspectionE2eTest.kt`

---

## Task 1: Database and Inspection Domain

**Files:**
- Create: `src/main/resources/db/migration/V5__create_inspections.sql`
- Create: `src/main/kotlin/com/realillust/inspection/domain/InspectionSource.kt`
- Create: `src/main/kotlin/com/realillust/inspection/domain/InspectionStatus.kt`
- Create: `src/main/kotlin/com/realillust/inspection/domain/Inspection.kt`
- Create: `src/main/kotlin/com/realillust/inspection/domain/InspectionPublicIdGenerator.kt`
- Test: `src/test/kotlin/com/realillust/inspection/domain/InspectionPublicIdGeneratorTest.kt`

- [ ] **Step 1: Write the failing public id generator test**

Create `src/test/kotlin/com/realillust/inspection/domain/InspectionPublicIdGeneratorTest.kt`:

```kotlin
package com.realillust.inspection.domain

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class InspectionPublicIdGeneratorTest {

    @Test
    fun `inspection public id는 insp prefix를 사용한다`() {
        val generator = InspectionPublicIdGenerator()

        val publicId = generator.generate()

        assertThat(publicId).startsWith("insp_")
        assertThat(publicId.length).isGreaterThan(10)
    }
}
```

- [ ] **Step 2: Run the failing test**

Run:

```bash
./gradlew test --tests com.realillust.inspection.domain.InspectionPublicIdGeneratorTest
```

Expected: FAIL because `InspectionPublicIdGenerator` does not exist.

- [ ] **Step 3: Add the Flyway migration**

Create `src/main/resources/db/migration/V5__create_inspections.sql`:

```sql
create table inspections (
    id bigserial primary key,
    public_id varchar(64) not null unique,
    organization_id bigint not null references organizations(id) on delete cascade,
    api_key_id bigint not null references api_keys(id),
    source varchar(32) not null,
    status varchar(32) not null,
    request_payload jsonb not null,
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null
);

create index idx_inspections_organization_created
    on inspections (organization_id, created_at desc);

create index idx_inspections_api_key_created
    on inspections (api_key_id, created_at desc);

create index idx_inspections_status_created
    on inspections (status, created_at desc);
```

- [ ] **Step 4: Add domain enums**

Create `src/main/kotlin/com/realillust/inspection/domain/InspectionSource.kt`:

```kotlin
package com.realillust.inspection.domain

enum class InspectionSource {
    API,
}
```

Create `src/main/kotlin/com/realillust/inspection/domain/InspectionStatus.kt`:

```kotlin
package com.realillust.inspection.domain

enum class InspectionStatus {
    RECEIVED,
}
```

- [ ] **Step 5: Add the Inspection entity**

Create `src/main/kotlin/com/realillust/inspection/domain/Inspection.kt`:

```kotlin
package com.realillust.inspection.domain

import com.realillust.common.infra.persistence.AuditableEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import tools.jackson.databind.JsonNode

@Entity
@Table(name = "inspections")
class Inspection(
    @Column(name = "public_id", nullable = false, unique = true, length = 64)
    val publicId: String,

    @Column(name = "organization_id", nullable = false)
    val organizationId: Long,

    @Column(name = "api_key_id", nullable = false)
    val apiKeyId: Long,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    val source: InspectionSource,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    val status: InspectionStatus,

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "request_payload", nullable = false, columnDefinition = "jsonb")
    val requestPayload: JsonNode,
) : AuditableEntity() {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0L
}
```

- [ ] **Step 6: Add the public id generator**

Create `src/main/kotlin/com/realillust/inspection/domain/InspectionPublicIdGenerator.kt`:

```kotlin
package com.realillust.inspection.domain

import org.springframework.stereotype.Component
import java.security.SecureRandom

@Component
class InspectionPublicIdGenerator {
    fun generate(): String = "insp_${randomToken()}"

    private fun randomToken(): String {
        val bytes = ByteArray(TOKEN_BYTES)
        secureRandom.nextBytes(bytes)
        return bytes.joinToString(separator = "") { "%02x".format(it) }
    }

    companion object {
        private const val TOKEN_BYTES = 16
        private val secureRandom = SecureRandom()
    }
}
```

- [ ] **Step 7: Run the domain test**

Run:

```bash
./gradlew test --tests com.realillust.inspection.domain.InspectionPublicIdGeneratorTest
```

Expected: PASS.

- [ ] **Step 8: Commit**

```bash
git add src/main/resources/db/migration/V5__create_inspections.sql \
  src/main/kotlin/com/realillust/inspection/domain \
  src/test/kotlin/com/realillust/inspection/domain/InspectionPublicIdGeneratorTest.kt
git commit -m "feat: add inspection receipt domain"
```

---

## Task 2: Persistence Repository

**Files:**
- Create: `src/main/kotlin/com/realillust/inspection/application/InspectionRepository.kt`
- Create: `src/main/kotlin/com/realillust/inspection/infra/persistence/InspectionJpaRepository.kt`
- Create: `src/main/kotlin/com/realillust/inspection/infra/persistence/InspectionRepositoryImpl.kt`
- Test: `src/test/kotlin/com/realillust/inspection/infra/persistence/InspectionRepositoryTest.kt`

- [ ] **Step 1: Write the failing repository test**

Create `src/test/kotlin/com/realillust/inspection/infra/persistence/InspectionRepositoryTest.kt`:

```kotlin
package com.realillust.inspection.infra.persistence

import com.realillust.apikey.application.ApiKeyRepository
import com.realillust.apikey.application.ApiKeyService
import com.realillust.inspection.application.InspectionRepository
import com.realillust.inspection.domain.Inspection
import com.realillust.inspection.domain.InspectionSource
import com.realillust.inspection.domain.InspectionStatus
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
import tools.jackson.databind.ObjectMapper

class InspectionRepositoryTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val apiKeyService: ApiKeyService,
    private val inspectionRepository: InspectionRepository,
    private val objectMapper: ObjectMapper,
) : AbstractIntegrationTest() {

    @Test
    fun `inspection receipt를 저장하고 public id로 조회한다`() {
        val owner = createUser("inspection-repo@example.com")
        val organization = createOrganization(owner, "org_inspectionrepo")
        val createdKey = apiKeyService.create(owner.id, organization.publicId, "Inspection key")
        val apiKey = requireNotNull(apiKeyRepository.findByKeyId(createdKey.id))
        val payload = objectMapper.readTree("""{"probe":"value"}""")

        val saved = inspectionRepository.save(
            Inspection(
                publicId = "insp_repository_test",
                organizationId = organization.id,
                apiKeyId = apiKey.id,
                source = InspectionSource.API,
                status = InspectionStatus.RECEIVED,
                requestPayload = payload,
            ),
        )

        val found = inspectionRepository.findByPublicId(saved.publicId)

        assertThat(found).isNotNull
        assertThat(found?.publicId).isEqualTo("insp_repository_test")
        assertThat(found?.organizationId).isEqualTo(organization.id)
        assertThat(found?.apiKeyId).isEqualTo(apiKey.id)
        assertThat(found?.source).isEqualTo(InspectionSource.API)
        assertThat(found?.status).isEqualTo(InspectionStatus.RECEIVED)
        assertThat(found?.requestPayload?.get("probe")?.asString()).isEqualTo("value")
    }

    private fun createUser(email: String): User = userRepository.save(
        User(name = "Inspection Repo User", email = email, emailVerified = true, image = null),
    )

    private fun createOrganization(user: User, publicId: String): Organization {
        val organization = organizationRepository.save(Organization(publicId = publicId, name = "$publicId organization"))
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

- [ ] **Step 2: Run the failing repository test**

Run:

```bash
./gradlew test --tests com.realillust.inspection.infra.persistence.InspectionRepositoryTest
```

Expected: FAIL because `InspectionRepository` and persistence adapters do not exist.

- [ ] **Step 3: Add repository port**

Create `src/main/kotlin/com/realillust/inspection/application/InspectionRepository.kt`:

```kotlin
package com.realillust.inspection.application

import com.realillust.inspection.domain.Inspection

interface InspectionRepository {
    fun save(inspection: Inspection): Inspection
    fun findByPublicId(publicId: String): Inspection?
}
```

- [ ] **Step 4: Add JPA repository**

Create `src/main/kotlin/com/realillust/inspection/infra/persistence/InspectionJpaRepository.kt`:

```kotlin
package com.realillust.inspection.infra.persistence

import com.realillust.inspection.domain.Inspection
import org.springframework.data.jpa.repository.JpaRepository

interface InspectionJpaRepository : JpaRepository<Inspection, Long> {
    fun findByPublicId(publicId: String): Inspection?
}
```

- [ ] **Step 5: Add repository adapter**

Create `src/main/kotlin/com/realillust/inspection/infra/persistence/InspectionRepositoryImpl.kt`:

```kotlin
package com.realillust.inspection.infra.persistence

import com.realillust.inspection.application.InspectionRepository
import com.realillust.inspection.domain.Inspection
import org.springframework.stereotype.Repository

@Repository
class InspectionRepositoryImpl(private val inspectionJpaRepository: InspectionJpaRepository) :
    InspectionRepository {
    override fun save(inspection: Inspection): Inspection = inspectionJpaRepository.save(inspection)

    override fun findByPublicId(publicId: String): Inspection? =
        inspectionJpaRepository.findByPublicId(publicId)
}
```

- [ ] **Step 6: Run the repository test**

Run:

```bash
./gradlew test --tests com.realillust.inspection.infra.persistence.InspectionRepositoryTest
```

Expected: PASS. If JSON mapping fails, verify `Inspection.requestPayload` uses `@JdbcTypeCode(SqlTypes.JSON)` and `columnDefinition = "jsonb"`.

- [ ] **Step 7: Commit**

```bash
git add src/main/kotlin/com/realillust/inspection/application/InspectionRepository.kt \
  src/main/kotlin/com/realillust/inspection/infra/persistence \
  src/test/kotlin/com/realillust/inspection/infra/persistence/InspectionRepositoryTest.kt
git commit -m "feat: persist inspection receipts"
```

---

## Task 3: Admission Ports and Receipt Service

**Files:**
- Create: `src/main/kotlin/com/realillust/inspection/application/dto/InspectionAdmissionContext.kt`
- Create: `src/main/kotlin/com/realillust/inspection/application/dto/CreateInspectionReceiptCommand.kt`
- Create: `src/main/kotlin/com/realillust/inspection/application/dto/InspectionReceiptResult.kt`
- Create: `src/main/kotlin/com/realillust/inspection/application/IdempotencyGate.kt`
- Create: `src/main/kotlin/com/realillust/inspection/application/RateLimitGate.kt`
- Create: `src/main/kotlin/com/realillust/inspection/application/QuotaGate.kt`
- Create: `src/main/kotlin/com/realillust/inspection/application/NoopIdempotencyGate.kt`
- Create: `src/main/kotlin/com/realillust/inspection/application/NoopRateLimitGate.kt`
- Create: `src/main/kotlin/com/realillust/inspection/application/NoopQuotaGate.kt`
- Create: `src/main/kotlin/com/realillust/inspection/application/InspectionAdmissionPipeline.kt`
- Create: `src/main/kotlin/com/realillust/inspection/application/InspectionReceiptService.kt`
- Test: `src/test/kotlin/com/realillust/inspection/application/InspectionReceiptServiceTest.kt`

- [ ] **Step 1: Write the failing service test**

Create `src/test/kotlin/com/realillust/inspection/application/InspectionReceiptServiceTest.kt`:

```kotlin
package com.realillust.inspection.application

import com.realillust.apikey.application.ApiKeyRepository
import com.realillust.apikey.application.ApiKeyService
import com.realillust.inspection.application.dto.CreateInspectionReceiptCommand
import com.realillust.inspection.domain.InspectionStatus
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
import tools.jackson.databind.ObjectMapper

class InspectionReceiptServiceTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val apiKeyService: ApiKeyService,
    private val inspectionRepository: InspectionRepository,
    private val inspectionReceiptService: InspectionReceiptService,
    private val objectMapper: ObjectMapper,
) : AbstractIntegrationTest() {

    @Test
    fun `API key context와 JSON payload로 inspection receipt를 생성한다`() {
        val owner = createUser("inspection-service@example.com")
        val organization = createOrganization(owner, "org_inspectionservice")
        val createdKey = apiKeyService.create(owner.id, organization.publicId, "Inspection key")
        val apiKey = requireNotNull(apiKeyRepository.findByKeyId(createdKey.id))
        val payload = objectMapper.readTree("""{"input":{"kind":"untyped"}}""")

        val result = inspectionReceiptService.create(
            CreateInspectionReceiptCommand(
                organizationId = organization.id,
                apiKeyId = apiKey.id,
                requestPayload = payload,
            ),
        )

        val saved = inspectionRepository.findByPublicId(result.inspectionId)
        assertThat(result.inspectionId).startsWith("insp_")
        assertThat(result.status).isEqualTo("RECEIVED")
        assertThat(saved).isNotNull
        assertThat(saved?.organizationId).isEqualTo(organization.id)
        assertThat(saved?.apiKeyId).isEqualTo(apiKey.id)
        assertThat(saved?.status).isEqualTo(InspectionStatus.RECEIVED)
        assertThat(saved?.requestPayload?.get("input")?.get("kind")?.asString()).isEqualTo("untyped")
    }

    private fun createUser(email: String): User = userRepository.save(
        User(name = "Inspection Service User", email = email, emailVerified = true, image = null),
    )

    private fun createOrganization(user: User, publicId: String): Organization {
        val organization = organizationRepository.save(Organization(publicId = publicId, name = "$publicId organization"))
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

- [ ] **Step 2: Run the failing service test**

Run:

```bash
./gradlew test --tests com.realillust.inspection.application.InspectionReceiptServiceTest
```

Expected: FAIL because DTOs, gates, pipeline, and service do not exist.

- [ ] **Step 3: Add application DTOs**

Create `src/main/kotlin/com/realillust/inspection/application/dto/InspectionAdmissionContext.kt`:

```kotlin
package com.realillust.inspection.application.dto

import tools.jackson.databind.JsonNode

data class InspectionAdmissionContext(
    val organizationId: Long,
    val apiKeyId: Long,
    val requestPayload: JsonNode,
)
```

Create `src/main/kotlin/com/realillust/inspection/application/dto/CreateInspectionReceiptCommand.kt`:

```kotlin
package com.realillust.inspection.application.dto

import tools.jackson.databind.JsonNode

data class CreateInspectionReceiptCommand(
    val organizationId: Long,
    val apiKeyId: Long,
    val requestPayload: JsonNode,
)
```

Create `src/main/kotlin/com/realillust/inspection/application/dto/InspectionReceiptResult.kt`:

```kotlin
package com.realillust.inspection.application.dto

data class InspectionReceiptResult(
    val inspectionId: String,
    val status: String,
)
```

- [ ] **Step 4: Add gate ports**

Create `src/main/kotlin/com/realillust/inspection/application/IdempotencyGate.kt`:

```kotlin
package com.realillust.inspection.application

import com.realillust.inspection.application.dto.InspectionAdmissionContext

interface IdempotencyGate {
    fun check(context: InspectionAdmissionContext)
}
```

Create `src/main/kotlin/com/realillust/inspection/application/RateLimitGate.kt`:

```kotlin
package com.realillust.inspection.application

import com.realillust.inspection.application.dto.InspectionAdmissionContext

interface RateLimitGate {
    fun check(context: InspectionAdmissionContext)
}
```

Create `src/main/kotlin/com/realillust/inspection/application/QuotaGate.kt`:

```kotlin
package com.realillust.inspection.application

import com.realillust.inspection.application.dto.InspectionAdmissionContext

interface QuotaGate {
    fun reserve(context: InspectionAdmissionContext)
}
```

- [ ] **Step 5: Add no-op gate implementations**

Create `src/main/kotlin/com/realillust/inspection/application/NoopIdempotencyGate.kt`:

```kotlin
package com.realillust.inspection.application

import com.realillust.inspection.application.dto.InspectionAdmissionContext
import org.springframework.stereotype.Component

@Component
class NoopIdempotencyGate : IdempotencyGate {
    override fun check(context: InspectionAdmissionContext) = Unit
}
```

Create `src/main/kotlin/com/realillust/inspection/application/NoopRateLimitGate.kt`:

```kotlin
package com.realillust.inspection.application

import com.realillust.inspection.application.dto.InspectionAdmissionContext
import org.springframework.stereotype.Component

@Component
class NoopRateLimitGate : RateLimitGate {
    override fun check(context: InspectionAdmissionContext) = Unit
}
```

Create `src/main/kotlin/com/realillust/inspection/application/NoopQuotaGate.kt`:

```kotlin
package com.realillust.inspection.application

import com.realillust.inspection.application.dto.InspectionAdmissionContext
import org.springframework.stereotype.Component

@Component
class NoopQuotaGate : QuotaGate {
    override fun reserve(context: InspectionAdmissionContext) = Unit
}
```

- [ ] **Step 6: Add admission pipeline**

Create `src/main/kotlin/com/realillust/inspection/application/InspectionAdmissionPipeline.kt`:

```kotlin
package com.realillust.inspection.application

import com.realillust.inspection.application.dto.InspectionAdmissionContext
import org.springframework.stereotype.Service

@Service
class InspectionAdmissionPipeline(
    private val idempotencyGate: IdempotencyGate,
    private val rateLimitGate: RateLimitGate,
    private val quotaGate: QuotaGate,
) {
    fun admit(context: InspectionAdmissionContext) {
        idempotencyGate.check(context)
        rateLimitGate.check(context)
        quotaGate.reserve(context)
    }
}
```

- [ ] **Step 7: Add receipt service**

Create `src/main/kotlin/com/realillust/inspection/application/InspectionReceiptService.kt`:

```kotlin
package com.realillust.inspection.application

import com.realillust.inspection.application.dto.CreateInspectionReceiptCommand
import com.realillust.inspection.application.dto.InspectionAdmissionContext
import com.realillust.inspection.application.dto.InspectionReceiptResult
import com.realillust.inspection.domain.Inspection
import com.realillust.inspection.domain.InspectionPublicIdGenerator
import com.realillust.inspection.domain.InspectionSource
import com.realillust.inspection.domain.InspectionStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class InspectionReceiptService(
    private val inspectionRepository: InspectionRepository,
    private val inspectionPublicIdGenerator: InspectionPublicIdGenerator,
    private val inspectionAdmissionPipeline: InspectionAdmissionPipeline,
) {
    @Transactional
    fun create(command: CreateInspectionReceiptCommand): InspectionReceiptResult {
        val context = InspectionAdmissionContext(
            organizationId = command.organizationId,
            apiKeyId = command.apiKeyId,
            requestPayload = command.requestPayload,
        )
        inspectionAdmissionPipeline.admit(context)

        val saved = inspectionRepository.save(
            Inspection(
                publicId = inspectionPublicIdGenerator.generate(),
                organizationId = command.organizationId,
                apiKeyId = command.apiKeyId,
                source = InspectionSource.API,
                status = InspectionStatus.RECEIVED,
                requestPayload = command.requestPayload,
            ),
        )

        return InspectionReceiptResult(
            inspectionId = saved.publicId,
            status = saved.status.name,
        )
    }
}
```

- [ ] **Step 8: Run the service test**

Run:

```bash
./gradlew test --tests com.realillust.inspection.application.InspectionReceiptServiceTest
```

Expected: PASS.

- [ ] **Step 9: Commit**

```bash
git add src/main/kotlin/com/realillust/inspection/application \
  src/test/kotlin/com/realillust/inspection/application/InspectionReceiptServiceTest.kt
git commit -m "feat: add inspection admission scaffold"
```

---

## Task 4: API Key Security Chain

**Files:**
- Create: `src/main/kotlin/com/realillust/common/presentation/security/ApiKeyPrincipal.kt`
- Create: `src/main/kotlin/com/realillust/common/presentation/security/ApiKeyAuthenticationToken.kt`
- Create: `src/main/kotlin/com/realillust/common/presentation/security/ApiKeyAuthenticationFilter.kt`
- Modify: `src/main/kotlin/com/realillust/common/presentation/security/SecurityConfig.kt`
- Test: covered by Task 6 E2E because the filter needs a full web/security context and real API keys.

- [ ] **Step 1: Add API key principal**

Create `src/main/kotlin/com/realillust/common/presentation/security/ApiKeyPrincipal.kt`:

```kotlin
package com.realillust.common.presentation.security

data class ApiKeyPrincipal(
    val organizationId: Long,
    val apiKeyId: Long,
    val keyId: String,
)
```

- [ ] **Step 2: Add API key authentication token**

Create `src/main/kotlin/com/realillust/common/presentation/security/ApiKeyAuthenticationToken.kt`:

```kotlin
package com.realillust.common.presentation.security

import org.springframework.security.authentication.AbstractAuthenticationToken
import org.springframework.security.core.GrantedAuthority

class ApiKeyAuthenticationToken private constructor(
    private val apiKeyPrincipal: ApiKeyPrincipal,
    authorities: Collection<GrantedAuthority> = emptyList(),
) : AbstractAuthenticationToken(authorities) {

    init {
        isAuthenticated = true
    }

    override fun getPrincipal(): ApiKeyPrincipal = apiKeyPrincipal

    override fun getCredentials(): Any? = null

    override fun getName(): String = apiKeyPrincipal.keyId

    companion object {
        fun authenticated(
            principal: ApiKeyPrincipal,
            authorities: Collection<GrantedAuthority> = emptyList(),
        ): ApiKeyAuthenticationToken = ApiKeyAuthenticationToken(principal, authorities)
    }
}
```

- [ ] **Step 3: Add API key authentication filter**

Create `src/main/kotlin/com/realillust/common/presentation/security/ApiKeyAuthenticationFilter.kt`:

```kotlin
package com.realillust.common.presentation.security

import com.realillust.apikey.application.ApiKeyAuthenticator
import com.realillust.apikey.application.exception.ApiKeyAuthenticationException
import com.realillust.common.presentation.response.AppErrorType
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

@Component
class ApiKeyAuthenticationFilter(
    private val apiKeyAuthenticator: ApiKeyAuthenticator,
    private val securityErrorResponseWriter: SecurityErrorResponseWriter,
) : OncePerRequestFilter() {

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        val secretKey = resolveBearerToken(request)
        if (secretKey == null) {
            securityErrorResponseWriter.write(response, AppErrorType.API_KEY_AUTHENTICATION_FAILED)
            return
        }

        try {
            val result = apiKeyAuthenticator.authenticate(secretKey)
            val principal = ApiKeyPrincipal(
                organizationId = result.organizationId,
                apiKeyId = result.apiKeyId,
                keyId = result.keyId,
            )
            SecurityContextHolder.getContext().authentication = ApiKeyAuthenticationToken.authenticated(principal)
            filterChain.doFilter(request, response)
        } catch (e: ApiKeyAuthenticationException) {
            SecurityContextHolder.clearContext()
            securityErrorResponseWriter.write(response, AppErrorType.API_KEY_AUTHENTICATION_FAILED)
        }
    }

    private fun resolveBearerToken(request: HttpServletRequest): String? {
        val authorization = request.getHeader(HttpHeaders.AUTHORIZATION)?.trim()
            ?: return null
        if (!authorization.startsWith(BEARER_PREFIX, ignoreCase = true)) {
            return null
        }
        return authorization.substring(BEARER_PREFIX.length).trim().takeIf { it.isNotBlank() }
    }

    companion object {
        private const val BEARER_PREFIX = "Bearer "
    }
}
```

- [ ] **Step 4: Add an API key security filter chain**

Modify `src/main/kotlin/com/realillust/common/presentation/security/SecurityConfig.kt`.

Add `apiKeyAuthenticationFilter` to the constructor:

```kotlin
class SecurityConfig(
    private val authProperties: AuthProperties,
    private val authenticationEntryPoint: RestAuthenticationEntryPoint,
    private val accessDeniedHandler: RestAccessDeniedHandler,
    private val oauth2AuthenticationSuccessHandler: OAuth2AuthenticationSuccessHandler,
    private val oauth2AuthenticationFailureHandler: OAuth2AuthenticationFailureHandler,
    private val cookieAuthorizationRequestRepository: HttpCookieOAuth2AuthorizationRequestRepository,
    private val cookieBearerTokenResolver: CookieBearerTokenResolver,
    private val apiKeyAuthenticationFilter: ApiKeyAuthenticationFilter,
)
```

Add this chain between `actuatorSecurityFilterChain` and the existing `securityFilterChain`:

```kotlin
@Bean
@Order(1)
fun apiKeySecurityFilterChain(http: HttpSecurity): SecurityFilterChain {
    http {
        securityMatcher("/v1/inspections/**")
        httpBasic { disable() }
        formLogin { disable() }
        logout { disable() }
        requestCache { NullRequestCache() }
        csrf { disable() }
        cors { configurationSource = corsConfigurationSource() }
        sessionManagement { sessionCreationPolicy = SessionCreationPolicy.STATELESS }
        addFilterBefore<ApiKeyAuthenticationFilter>(apiKeyAuthenticationFilter)
        authorizeHttpRequests {
            authorize(anyRequest, authenticated)
        }
        exceptionHandling {
            authenticationEntryPoint = this@SecurityConfig.authenticationEntryPoint
            accessDeniedHandler = this@SecurityConfig.accessDeniedHandler
        }
    }
    return http.build()
}
```

Change the existing browser/JWT chain order from `@Order(1)` to `@Order(2)`:

```kotlin
@Bean
@Order(2)
fun securityFilterChain(http: HttpSecurity): SecurityFilterChain {
    ...
}
```

If Kotlin Spring Security DSL does not accept `addFilterBefore<ApiKeyAuthenticationFilter>(apiKeyAuthenticationFilter)`, use the Java-style method:

```kotlin
http.addFilterBefore(apiKeyAuthenticationFilter, org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter::class.java)
```

- [ ] **Step 5: Compile the security slice**

Run:

```bash
./gradlew compileKotlin
```

Expected: PASS.

- [ ] **Step 6: Commit**

```bash
git add src/main/kotlin/com/realillust/common/presentation/security
git commit -m "feat: add api key authentication chain"
```

---

## Task 5: Inspection Controller

**Files:**
- Modify: `src/main/kotlin/com/realillust/common/presentation/GlobalExceptionHandler.kt`
- Modify: `src/main/kotlin/com/realillust/inspection/presentation/InspectionV1Controller.kt`
- Create: `src/main/kotlin/com/realillust/inspection/presentation/dto/InspectionReceiptResponse.kt`

- [ ] **Step 1: Map unreadable request bodies to BAD_REQUEST**

Modify `src/main/kotlin/com/realillust/common/presentation/GlobalExceptionHandler.kt`.

Add the import:

```kotlin
import org.springframework.http.converter.HttpMessageNotReadableException
```

Add this exception handler before the generic `Exception` handler:

```kotlin
@ExceptionHandler(HttpMessageNotReadableException::class)
fun handleHttpMessageNotReadableException(e: HttpMessageNotReadableException): ResponseEntity<AppResponse<Unit>> {
    log.warn("HttpMessageNotReadableException: {}", e.message, e)

    val errorType = AppErrorType.BAD_REQUEST
    val response = AppResponse.error(errorType)
    return ResponseEntity(response, errorType.status)
}
```

- [ ] **Step 2: Add response DTO**

Create `src/main/kotlin/com/realillust/inspection/presentation/dto/InspectionReceiptResponse.kt`:

```kotlin
package com.realillust.inspection.presentation.dto

import com.realillust.inspection.application.dto.InspectionReceiptResult

data class InspectionReceiptResponse(
    val inspectionId: String,
    val status: String,
)

fun InspectionReceiptResult.toResponse(): InspectionReceiptResponse = InspectionReceiptResponse(
    inspectionId = inspectionId,
    status = status,
)
```

- [ ] **Step 3: Replace the empty controller**

Modify `src/main/kotlin/com/realillust/inspection/presentation/InspectionV1Controller.kt`:

```kotlin
package com.realillust.inspection.presentation

import com.realillust.common.presentation.response.AppResponse
import com.realillust.common.presentation.security.ApiKeyPrincipal
import com.realillust.inspection.application.InspectionReceiptService
import com.realillust.inspection.application.dto.CreateInspectionReceiptCommand
import com.realillust.inspection.presentation.dto.InspectionReceiptResponse
import com.realillust.inspection.presentation.dto.toResponse
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.node.ObjectNode

@RestController
@RequestMapping("/v1/inspections")
class InspectionV1Controller(private val inspectionReceiptService: InspectionReceiptService) {

    @PostMapping
    fun create(
        @AuthenticationPrincipal principal: ApiKeyPrincipal,
        @RequestBody requestPayload: ObjectNode,
    ): ResponseEntity<AppResponse<InspectionReceiptResponse>> {
        val command = CreateInspectionReceiptCommand(
            organizationId = principal.organizationId,
            apiKeyId = principal.apiKeyId,
            requestPayload = requestPayload,
        )
        val result = inspectionReceiptService.create(command)

        return ResponseEntity.status(HttpStatus.ACCEPTED).body(AppResponse.success(result.toResponse()))
    }
}
```

- [ ] **Step 4: Compile**

Run:

```bash
./gradlew compileKotlin
```

Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add src/main/kotlin/com/realillust/common/presentation/GlobalExceptionHandler.kt \
  src/main/kotlin/com/realillust/inspection/presentation
git commit -m "feat: expose inspection receipt endpoint"
```

---

## Task 6: E2E Tests, Error Mapping, and Verification

**Files:**
- Create: `src/test/kotlin/com/realillust/inspection/presentation/InspectionE2eTest.kt`

- [ ] **Step 1: Write the E2E test**

Create `src/test/kotlin/com/realillust/inspection/presentation/InspectionE2eTest.kt`:

```kotlin
package com.realillust.inspection.presentation

import com.realillust.apikey.application.ApiKeyRepository
import com.realillust.apikey.application.ApiKeyService
import com.realillust.inspection.application.InspectionRepository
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
import org.hamcrest.Matchers.startsWith
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus

class InspectionE2eTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val apiKeyService: ApiKeyService,
    private val inspectionRepository: InspectionRepository,
) : AbstractE2eTest() {

    @Test
    fun `active API key로 inspection receipt를 생성한다`() {
        val owner = createUser("inspection-e2e@example.com")
        val organization = createOrganization(owner, "org_inspectione2e")
        val createdKey = apiKeyService.create(owner.id, organization.publicId, "Inspection key")
        val apiKey = requireNotNull(apiKeyRepository.findByKeyId(createdKey.id))

        val inspectionId = RestAssured.given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer ${createdKey.secretKey}")
            .body("""{"input":{"kind":"untyped","value":"sample"}}""")
            .post("/v1/inspections")
            .then()
            .statusCode(HttpStatus.ACCEPTED.value())
            .body("success", equalTo(true))
            .body("data.inspectionId", startsWith("insp_"))
            .body("data.status", equalTo("RECEIVED"))
            .extract()
            .path<String>("data.inspectionId")

        val saved = inspectionRepository.findByPublicId(inspectionId)
        assertThat(saved).isNotNull
        assertThat(saved?.organizationId).isEqualTo(organization.id)
        assertThat(saved?.apiKeyId).isEqualTo(apiKey.id)
        assertThat(saved?.requestPayload?.get("input")?.get("value")?.asString()).isEqualTo("sample")
    }

    @Test
    fun `API key가 없으면 inspection receipt를 생성할 수 없다`() {
        RestAssured.given()
            .body("""{"input":{"kind":"untyped"}}""")
            .post("/v1/inspections")
            .then()
            .statusCode(HttpStatus.UNAUTHORIZED.value())
            .body("success", equalTo(false))
            .body("error.code", equalTo("API_KEY_AUTHENTICATION_FAILED"))
    }

    @Test
    fun `유효하지 않은 API key는 inspection receipt를 생성할 수 없다`() {
        RestAssured.given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer sk_live_invalid")
            .body("""{"input":{"kind":"untyped"}}""")
            .post("/v1/inspections")
            .then()
            .statusCode(HttpStatus.UNAUTHORIZED.value())
            .body("success", equalTo(false))
            .body("error.code", equalTo("API_KEY_AUTHENTICATION_FAILED"))
    }

    @Test
    fun `폐기된 API key는 inspection receipt를 생성할 수 없다`() {
        val owner = createUser("inspection-revoked-e2e@example.com")
        val organization = createOrganization(owner, "org_inspectionrevokede2e")
        val createdKey = apiKeyService.create(owner.id, organization.publicId, "Revoked inspection key")
        apiKeyService.revoke(owner.id, organization.publicId, createdKey.id)

        RestAssured.given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer ${createdKey.secretKey}")
            .body("""{"input":{"kind":"untyped"}}""")
            .post("/v1/inspections")
            .then()
            .statusCode(HttpStatus.UNAUTHORIZED.value())
            .body("success", equalTo(false))
            .body("error.code", equalTo("API_KEY_AUTHENTICATION_FAILED"))
    }

    @Test
    fun `JSON object가 아니면 inspection receipt를 생성할 수 없다`() {
        val owner = createUser("inspection-invalid-e2e@example.com")
        val organization = createOrganization(owner, "org_inspectioninvalide2e")
        val createdKey = apiKeyService.create(owner.id, organization.publicId, "Inspection key")

        RestAssured.given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer ${createdKey.secretKey}")
            .body("""["not-an-object"]""")
            .post("/v1/inspections")
            .then()
            .statusCode(HttpStatus.BAD_REQUEST.value())
            .body("success", equalTo(false))
    }

    private fun createUser(email: String): User = userRepository.save(
        User(name = "Inspection E2E User", email = email, emailVerified = true, image = null),
    )

    private fun createOrganization(user: User, publicId: String): Organization {
        val organization = organizationRepository.save(Organization(publicId = publicId, name = "$publicId organization"))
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

- [ ] **Step 2: Run the E2E test**

Run:

```bash
./gradlew test --tests com.realillust.inspection.presentation.InspectionE2eTest
```

Expected: PASS.

- [ ] **Step 3: Run focused inspection tests**

Run:

```bash
./gradlew test --tests 'com.realillust.inspection.*'
```

Expected: PASS.

- [ ] **Step 4: Run full verification**

Run:

```bash
./gradlew spotlessCheck
./gradlew build
```

Expected: both commands PASS.

- [ ] **Step 5: Commit**

```bash
git add src/test/kotlin/com/realillust/inspection/presentation/InspectionE2eTest.kt
git commit -m "test: cover inspection public api scaffold"
```

---

## Task 7: Final Review and Issue Alignment

**Files:**
- Review: `docs/superpowers/specs/2026-06-30-inspection-public-api-scaffold-design.md`
- Review: `docs/superpowers/plans/2026-06-30-inspection-public-api-scaffold.md`

- [ ] **Step 1: Check the issue scope**

Open issue #24:

```bash
gh issue view 24 --json title,body,url
```

Expected: the issue scope still matches the implemented scaffold.

- [ ] **Step 2: Check git status and commits**

Run:

```bash
git status --short --branch
git log --oneline origin/dev..HEAD
```

Expected: worktree is clean, and commits are only for spec, plan, and scaffold implementation.

- [ ] **Step 3: Check for accidental scope expansion**

Run:

```bash
rg "idempotency_keys|rate_limit|usage_counters|usage_reservations|webhook_" src/main src/test
```

Expected: no new implementation tables or enforcement logic for idempotency, rate limit, quota, or webhooks. References in no-op port names are acceptable.

- [ ] **Step 4: Push branch when ready for PR**

Run:

```bash
git push -u origin feat/24/inspection-public-api-scaffold
```

Expected: branch pushed.

- [ ] **Step 5: Open a draft PR**

Run:

```bash
gh pr create \
  --draft \
  --base dev \
  --head feat/24/inspection-public-api-scaffold \
  --title "feat: scaffold inspection public API (#24)" \
  --body-file .github/pull_request_template.md
```

After the editor or generated body appears, fill the PR body with:

```md
## Related Issue

Closes #24

## Summary

- Adds API key authenticated `POST /v1/inspections` scaffold.
- Persists thin inspection receipt rows with `RECEIVED` status and JSON request payload.
- Adds no-op idempotency, rate limit, and quota gates for future Phase 1 admission work.

## Verification

- ./gradlew spotlessCheck
- ./gradlew build

## Impact

- Adds `inspections` table through Flyway.
- Adds `/v1/inspections` API key auth path.
- Does not implement worker dispatch, idempotency storage, rate limit enforcement, quota reservation, or webhook delivery.

## Checklist

- [x] Scope matches the related issue.
- [x] Tests were added or updated.
- [x] Verification commands pass.

## Notes

- Inspection request payload remains intentionally untyped in this scaffold.
```

Expected: draft PR targets `dev`.
