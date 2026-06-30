# Analysis Idempotency Gate Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Implement optional `Idempotency-Key` header on `POST /v1/analyses` to prevent duplicate analysis runs, quota reservations, and job scheduling using a persistent uniqueness constraint.

**Architecture:** Detect duplicate requests at the entry point. Store idempotency keys with `(organization_id, api_key_id, idempotency_key)` uniqueness and request payload hashes. Replay completed results, throw `409 IDEMPOTENCY_IN_PROGRESS` for active requests, and throw `409 IDEMPOTENCY_CONFLICT` for body mismatches.

**Tech Stack:** Kotlin, Spring Boot, Spring Security, Spring MVC, Spring Data JPA, PostgreSQL, Flyway, Jackson, Gradle.

## Global Constraints
- Use `tools.jackson` for JSON serialization and deserialization.
- Do not use in-memory locks; concurrency must be managed via database unique constraint.
- Replayed responses must not consume rate limit capacity, quota, or schedule new jobs.

---

## File Map

- **[NEW]** `src/main/resources/db/migration/V6__create_analysis_idempotency_keys.sql`
- **[NEW]** `src/main/kotlin/com/realillust/analysis/domain/AnalysisIdempotencyKeyStatus.kt`
- **[NEW]** `src/main/kotlin/com/realillust/analysis/domain/AnalysisIdempotencyKey.kt`
- **[NEW]** `src/main/kotlin/com/realillust/analysis/application/AnalysisIdempotencyKeyRepository.kt`
- **[NEW]** `src/main/kotlin/com/realillust/analysis/infra/persistence/AnalysisIdempotencyKeyJpaRepository.kt`
- **[NEW]** `src/main/kotlin/com/realillust/analysis/infra/persistence/AnalysisIdempotencyKeyRepositoryImpl.kt`
- **[NEW]** `src/test/kotlin/com/realillust/analysis/infra/persistence/AnalysisIdempotencyKeyRepositoryTest.kt`
- **[NEW]** `src/main/kotlin/com/realillust/analysis/application/exception/IdempotencyConflictException.kt`
- **[NEW]** `src/main/kotlin/com/realillust/analysis/application/exception/IdempotencyInProgressException.kt`
- **[NEW]** `src/main/kotlin/com/realillust/analysis/application/IdempotencyHasher.kt`
- **[NEW]** `src/test/kotlin/com/realillust/analysis/application/IdempotencyHasherTest.kt`
- **[NEW]** `src/main/kotlin/com/realillust/analysis/application/IdempotencyResult.kt`
- **[NEW]** `src/main/kotlin/com/realillust/analysis/application/PersistentIdempotencyGate.kt`
- **[DELETE]** `src/main/kotlin/com/realillust/analysis/application/NoopIdempotencyGate.kt`
- **[MODIFY]** `src/main/kotlin/com/realillust/common/presentation/response/AppErrorType.kt`
- **[MODIFY]** `src/main/kotlin/com/realillust/common/presentation/GlobalExceptionHandler.kt`
- **[MODIFY]** `src/main/kotlin/com/realillust/analysis/application/dto/CreateAnalysisReceiptCommand.kt`
- **[MODIFY]** `src/main/kotlin/com/realillust/analysis/application/dto/AnalysisAdmissionContext.kt`
- **[MODIFY]** `src/main/kotlin/com/realillust/analysis/application/IdempotencyGate.kt`
- **[MODIFY]** `src/main/kotlin/com/realillust/analysis/application/AnalysisReceiptService.kt`
- **[MODIFY]** `src/main/kotlin/com/realillust/analysis/presentation/AnalysisV1Controller.kt`
- **[MODIFY]** `src/test/kotlin/com/realillust/analysis/application/AnalysisReceiptServiceTest.kt`

---

## Tasks

### Task 1: Flyway Migration for Idempotency Keys

**Files:**
- Create: `src/main/resources/db/migration/V6__create_analysis_idempotency_keys.sql`

**Interfaces:** None

- [ ] **Step 1: Create the SQL migration file**
  Write the schema creation script for `analysis_idempotency_keys` table including relations, constraints, and indexes.

  File: `src/main/resources/db/migration/V6__create_analysis_idempotency_keys.sql`
  ```sql
  create table analysis_idempotency_keys (
      id bigserial primary key,
      organization_id bigint not null references organizations(id) on delete cascade,
      api_key_id bigint not null references api_keys(id),
      idempotency_key varchar(255) not null,
      request_hash varchar(64) not null,
      status varchar(32) not null,
      analysis_id bigint references analyses(id) on delete cascade,
      response_status_code integer,
      response_payload text,
      created_at timestamp with time zone not null,
      updated_at timestamp with time zone not null,
      constraint uk_analysis_idempotency_keys_org_api_key
          unique (organization_id, api_key_id, idempotency_key)
  );

  create index idx_analysis_idempotency_keys_lookup
      on analysis_idempotency_keys (organization_id, api_key_id, idempotency_key);
  ```

- [ ] **Step 2: Run Gradle test to verify migration runs successfully**
  Run: `./gradlew test --tests "*AnalysisRepositoryTest*"`
  Expected: BUILD SUCCESSFUL (verifies migrations compile and execute on H2/PostgreSQL containers).

- [ ] **Step 3: Commit migration**
  ```bash
  git add src/main/resources/db/migration/V6__create_analysis_idempotency_keys.sql
  git commit -m "db: create analysis_idempotency_keys table migration"
  ```

---

### Task 2: Data Model and Repositories

**Files:**
- Create: `src/main/kotlin/com/realillust/analysis/domain/AnalysisIdempotencyKeyStatus.kt`
- Create: `src/main/kotlin/com/realillust/analysis/domain/AnalysisIdempotencyKey.kt`
- Create: `src/main/kotlin/com/realillust/analysis/application/AnalysisIdempotencyKeyRepository.kt`
- Create: `src/main/kotlin/com/realillust/analysis/infra/persistence/AnalysisIdempotencyKeyJpaRepository.kt`
- Create: `src/main/kotlin/com/realillust/analysis/infra/persistence/AnalysisIdempotencyKeyRepositoryImpl.kt`
- Create: `src/test/kotlin/com/realillust/analysis/infra/persistence/AnalysisIdempotencyKeyRepositoryTest.kt`

**Interfaces:**
- Produces: `AnalysisIdempotencyKeyRepository` and its implementation.

- [ ] **Step 1: Write the repository test to verify compilation failure**
  Create a test class that tries to use the repository.

  File: `src/test/kotlin/com/realillust/analysis/infra/persistence/AnalysisIdempotencyKeyRepositoryTest.kt`
  ```kotlin
  package com.realillust.analysis.infra.persistence

  import com.realillust.analysis.application.AnalysisIdempotencyKeyRepository
  import com.realillust.analysis.domain.AnalysisIdempotencyKey
  import com.realillust.analysis.domain.AnalysisIdempotencyKeyStatus
  import com.realillust.apikey.application.ApiKeyService
  import com.realillust.apikey.application.ApiKeyRepository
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

  class AnalysisIdempotencyKeyRepositoryTest(
      private val userRepository: UserRepository,
      private val organizationRepository: OrganizationRepository,
      private val organizationMemberRepository: OrganizationMemberRepository,
      private val organizationEntitlementRepository: OrganizationEntitlementRepository,
      private val apiKeyRepository: ApiKeyRepository,
      private val apiKeyService: ApiKeyService,
      private val idempotencyKeyRepository: AnalysisIdempotencyKeyRepository,
  ) : AbstractIntegrationTest() {

      @Test
      fun `멱등성 키를 저장하고 조회한다`() {
          val owner = createUser("idempotency-repo@example.com")
          val organization = createOrganization(owner, "org_idempotency")
          val createdKey = apiKeyService.create(owner.id, organization.publicId, "Idempotency key")
          val apiKey = requireNotNull(apiKeyRepository.findByKeyId(createdKey.id))

          val key = AnalysisIdempotencyKey(
              organizationId = organization.id,
              apiKeyId = apiKey.id,
              idempotencyKey = "test-key-123",
              requestHash = "hash-12345",
              status = AnalysisIdempotencyKeyStatus.PROCESSING
          )
          
          val saved = idempotencyKeyRepository.save(key)
          val found = idempotencyKeyRepository.findByOrganizationIdAndApiKeyIdAndIdempotencyKey(
              organization.id, apiKey.id, "test-key-123"
          )

          assertThat(found).isNotNull
          assertThat(found?.idempotencyKey).isEqualTo("test-key-123")
          assertThat(found?.status).isEqualTo(AnalysisIdempotencyKeyStatus.PROCESSING)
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

- [ ] **Step 2: Run test to verify compilation failure**
  Run: `./gradlew test --tests "*AnalysisIdempotencyKeyRepositoryTest*"`
  Expected: FAIL with compilation errors (missing entity, status, and repositories).

- [ ] **Step 3: Implement data model and repositories**
  Create the entity, status enum, repository interfaces, and Spring Data JPA implementations.

  File: `src/main/kotlin/com/realillust/analysis/domain/AnalysisIdempotencyKeyStatus.kt`
  ```kotlin
  package com.realillust.analysis.domain

  enum class AnalysisIdempotencyKeyStatus {
      PROCESSING,
      COMPLETED
  }
  ```

  File: `src/main/kotlin/com/realillust/analysis/domain/AnalysisIdempotencyKey.kt`
  ```kotlin
  package com.realillust.analysis.domain

  import com.realillust.common.infra.persistence.AuditableEntity
  import jakarta.persistence.Column
  import jakarta.persistence.Entity
  import jakarta.persistence.EnumType
  import jakarta.persistence.Enumerated
  import jakarta.persistence.GeneratedValue
  import jakarta.persistence.GenerationType
  import jakarta.persistence.Id
  import jakarta.persistence.Table

  @Entity
  @Table(name = "analysis_idempotency_keys")
  class AnalysisIdempotencyKey(
      @Column(name = "organization_id", nullable = false)
      val organizationId: Long,

      @Column(name = "api_key_id", nullable = false)
      val apiKeyId: Long,

      @Column(name = "idempotency_key", nullable = false, length = 255)
      val idempotencyKey: String,

      @Column(name = "request_hash", nullable = false, length = 64)
      val requestHash: String,

      @Enumerated(EnumType.STRING)
      @Column(nullable = false, length = 32)
      var status: AnalysisIdempotencyKeyStatus,

      @Column(name = "analysis_id")
      var analysisId: Long? = null,

      @Column(name = "response_status_code")
      var responseStatusCode: Int? = null,

      @Column(name = "response_payload", columnDefinition = "text")
      var responsePayload: String? = null,
  ) : AuditableEntity() {
      @Id
      @GeneratedValue(strategy = GenerationType.IDENTITY)
      val id: Long = 0L

      fun complete(analysisId: Long, statusCode: Int, payload: String) {
          this.status = AnalysisIdempotencyKeyStatus.COMPLETED
          this.analysisId = analysisId
          this.responseStatusCode = statusCode
          this.responsePayload = payload
      }
  }
  ```

  File: `src/main/kotlin/com/realillust/analysis/application/AnalysisIdempotencyKeyRepository.kt`
  ```kotlin
  package com.realillust.analysis.application

  import com.realillust.analysis.domain.AnalysisIdempotencyKey

  interface AnalysisIdempotencyKeyRepository {
      fun save(key: AnalysisIdempotencyKey): AnalysisIdempotencyKey
      fun findByOrganizationIdAndApiKeyIdAndIdempotencyKey(
          organizationId: Long,
          apiKeyId: Long,
          idempotencyKey: String
      ): AnalysisIdempotencyKey?
  }
  ```

  File: `src/main/kotlin/com/realillust/analysis/infra/persistence/AnalysisIdempotencyKeyJpaRepository.kt`
  ```kotlin
  package com.realillust.analysis.infra.persistence

  import com.realillust.analysis.domain.AnalysisIdempotencyKey
  import org.springframework.data.jpa.repository.JpaRepository

  interface AnalysisIdempotencyKeyJpaRepository : JpaRepository<AnalysisIdempotencyKey, Long> {
      fun findByOrganizationIdAndApiKeyIdAndIdempotencyKey(
          organizationId: Long,
          apiKeyId: Long,
          idempotencyKey: String
      ): AnalysisIdempotencyKey?
  }
  ```

  File: `src/main/kotlin/com/realillust/analysis/infra/persistence/AnalysisIdempotencyKeyRepositoryImpl.kt`
  ```kotlin
  package com.realillust.analysis.infra.persistence

  import com.realillust.analysis.application.AnalysisIdempotencyKeyRepository
  import com.realillust.analysis.domain.AnalysisIdempotencyKey
  import org.springframework.stereotype.Repository

  @Repository
  class AnalysisIdempotencyKeyRepositoryImpl(
      private val jpaRepository: AnalysisIdempotencyKeyJpaRepository
  ) : AnalysisIdempotencyKeyRepository {
      override fun save(key: AnalysisIdempotencyKey): AnalysisIdempotencyKey = jpaRepository.save(key)

      override fun findByOrganizationIdAndApiKeyIdAndIdempotencyKey(
          organizationId: Long,
          apiKeyId: Long,
          idempotencyKey: String
      ): AnalysisIdempotencyKey? = jpaRepository.findByOrganizationIdAndApiKeyIdAndIdempotencyKey(
          organizationId, apiKeyId, idempotencyKey
      )
  }
  ```

- [ ] **Step 4: Run tests to verify they pass**
  Run: `./gradlew test --tests "*AnalysisIdempotencyKeyRepositoryTest*"`
  Expected: PASS

- [ ] **Step 5: Commit changes**
  ```bash
  git add src/main/kotlin/com/realillust/analysis/domain/AnalysisIdempotencyKeyStatus.kt \
          src/main/kotlin/com/realillust/analysis/domain/AnalysisIdempotencyKey.kt \
          src/main/kotlin/com/realillust/analysis/application/AnalysisIdempotencyKeyRepository.kt \
          src/main/kotlin/com/realillust/analysis/infra/persistence/AnalysisIdempotencyKeyJpaRepository.kt \
          src/main/kotlin/com/realillust/analysis/infra/persistence/AnalysisIdempotencyKeyRepositoryImpl.kt \
          src/test/kotlin/com/realillust/analysis/infra/persistence/AnalysisIdempotencyKeyRepositoryTest.kt
  git commit -m "feat: add AnalysisIdempotencyKey data model and repositories"
  ```

---

### Task 3: Error Types, Exception Mapping, and Payload Hasher

**Files:**
- Create: `src/main/kotlin/com/realillust/analysis/application/exception/IdempotencyConflictException.kt`
- Create: `src/main/kotlin/com/realillust/analysis/application/exception/IdempotencyInProgressException.kt`
- Create: `src/main/kotlin/com/realillust/analysis/application/IdempotencyHasher.kt`
- Create: `src/test/kotlin/com/realillust/analysis/application/IdempotencyHasherTest.kt`
- Modify: `src/main/kotlin/com/realillust/common/presentation/response/AppErrorType.kt`
- Modify: `src/main/kotlin/com/realillust/common/presentation/GlobalExceptionHandler.kt`

**Interfaces:**
- Produces: `IdempotencyHasher.hash(JsonNode): String`
- Produces: `IdempotencyConflictException`, `IdempotencyInProgressException`

- [ ] **Step 1: Write a unit test for payload hashing**
  Create a test verifying that JSON keys are recursively sorted and hashed stably.

  File: `src/test/kotlin/com/realillust/analysis/application/IdempotencyHasherTest.kt`
  ```kotlin
  package com.realillust.analysis.application

  import tools.jackson.databind.ObjectMapper
  import org.assertj.core.api.Assertions.assertThat
  import org.junit.jupiter.api.Test

  class IdempotencyHasherTest {
      private val objectMapper = ObjectMapper()

      @Test
      fun `객체의 필드 순서가 달라도 동일한 해시를 생성한다`() {
          val payload1 = objectMapper.readTree("""{"a": 1, "b": {"y": 2, "x": 1}}""")
          val payload2 = objectMapper.readTree("""{"b": {"x": 1, "y": 2}, "a": 1}""")

          val hash1 = IdempotencyHasher.hash(payload1)
          val hash2 = IdempotencyHasher.hash(payload2)

          assertThat(hash1).isEqualTo(hash2)
          assertThat(hash1.length).isEqualTo(64) // SHA-256 hex length
      }
  }
  ```

- [ ] **Step 2: Run test to verify it fails**
  Run: `./gradlew test --tests "*IdempotencyHasherTest*"`
  Expected: FAIL with compilation error (missing IdempotencyHasher).

- [ ] **Step 3: Implement Hasher, custom exceptions, and error mappings**
  Write the hashing utility, exceptions, and map them in response configs.

  File: `src/main/kotlin/com/realillust/analysis/application/IdempotencyHasher.kt`
  ```kotlin
  package com.realillust.analysis.application

  import tools.jackson.databind.JsonNode
  import tools.jackson.databind.node.ArrayNode
  import tools.jackson.databind.node.ObjectNode
  import java.security.MessageDigest

  object IdempotencyHasher {
      fun hash(node: JsonNode): String {
          val canonicalJson = canonicalize(node)
          val digest = MessageDigest.getInstance("SHA-256")
          val hashBytes = digest.digest(canonicalJson.toByteArray(Charsets.UTF_8))
          return hashBytes.joinToString("") { "%02x".format(it) }
      }

      private fun canonicalize(node: JsonNode): String {
          return when (node) {
              is ObjectNode -> {
                  node.fields().asSequence()
                      .sortedBy { it.key }
                      .map { "\"${it.key}\":${canonicalize(it.value)}" }
                      .joinToString(separator = ",", prefix = "{", suffix = "}")
              }
              is ArrayNode -> {
                  node.asSequence()
                      .map { canonicalize(it) }
                      .joinToString(separator = ",", prefix = "[", suffix = "]")
              }
              else -> node.toString()
          }
      }
  }
  ```

  File: `src/main/kotlin/com/realillust/analysis/application/exception/IdempotencyConflictException.kt`
  ```kotlin
  package com.realillust.analysis.application.exception

  import com.realillust.common.domain.BaseException

  class IdempotencyConflictException(message: String = "Idempotency key conflict") : BaseException(message)
  ```

  File: `src/main/kotlin/com/realillust/analysis/application/exception/IdempotencyInProgressException.kt`
  ```kotlin
  package com.realillust.analysis.application.exception

  import com.realillust.common.domain.BaseException

  class IdempotencyInProgressException(message: String = "Idempotency request is already in progress") : BaseException(message)
  ```

  Modify: `src/main/kotlin/com/realillust/common/presentation/response/AppErrorType.kt`
  Add under analysis errors (around line 35):
  ```kotlin
      IDEMPOTENCY_CONFLICT(HttpStatus.CONFLICT, "동일한 멱등성 키로 다른 요청이 이미 처리되었습니다."),
      IDEMPOTENCY_IN_PROGRESS(HttpStatus.CONFLICT, "동일한 멱등성 키의 요청이 현재 처리 중입니다."),
  ```

  Modify: `src/main/kotlin/com/realillust/common/presentation/GlobalExceptionHandler.kt`
  Add under analysis Exception mapping (around line 70):
  ```kotlin
              is IdempotencyConflictException -> AppErrorType.IDEMPOTENCY_CONFLICT
              is IdempotencyInProgressException -> AppErrorType.IDEMPOTENCY_IN_PROGRESS
  ```

- [ ] **Step 4: Run tests to verify they pass**
  Run: `./gradlew test --tests "*IdempotencyHasherTest*"`
  Expected: PASS

- [ ] **Step 5: Commit changes**
  ```bash
  git add src/main/kotlin/com/realillust/analysis/application/exception/IdempotencyConflictException.kt \
          src/main/kotlin/com/realillust/analysis/application/exception/IdempotencyInProgressException.kt \
          src/main/kotlin/com/realillust/analysis/application/IdempotencyHasher.kt \
          src/test/kotlin/com/realillust/analysis/application/IdempotencyHasherTest.kt \
          src/main/kotlin/com/realillust/common/presentation/response/AppErrorType.kt \
          src/main/kotlin/com/realillust/common/presentation/GlobalExceptionHandler.kt
  git commit -m "feat: add IdempotencyHasher, custom exceptions, and error mappings"
  ```

---

### Task 4: Persistent IdempotencyGate Implementation

**Files:**
- Modify: `src/main/kotlin/com/realillust/analysis/application/IdempotencyGate.kt`
- Create: `src/main/kotlin/com/realillust/analysis/application/IdempotencyResult.kt`
- Create: `src/main/kotlin/com/realillust/analysis/application/PersistentIdempotencyGate.kt`
- Delete: `src/main/kotlin/com/realillust/analysis/application/NoopIdempotencyGate.kt`

**Interfaces:**
- Consumes: `AnalysisIdempotencyKeyRepository`
- Produces: Updated `IdempotencyGate` implementation.

- [ ] **Step 1: Update IdempotencyGate interface and delete NoopIdempotencyGate**
  We will adjust the interface to support checking, claiming, and completing.

  Modify: `src/main/kotlin/com/realillust/analysis/application/IdempotencyGate.kt`
  ```kotlin
  package com.realillust.analysis.application

  import com.realillust.analysis.application.dto.AnalysisAdmissionContext
  import com.realillust.analysis.application.dto.AnalysisReceiptResult

  interface IdempotencyGate {
      fun checkOrClaim(context: AnalysisAdmissionContext, requestHash: String): IdempotencyResult
      fun complete(context: AnalysisAdmissionContext, requestHash: String, analysisId: Long, result: AnalysisReceiptResult)
  }
  ```

  File: `src/main/kotlin/com/realillust/analysis/application/IdempotencyResult.kt`
  ```kotlin
  package com.realillust.analysis.application

  import com.realillust.analysis.application.dto.AnalysisReceiptResult

  sealed interface IdempotencyResult {
      data object Proceed : IdempotencyResult
      data class Replay(val result: AnalysisReceiptResult) : IdempotencyResult
  }
  ```

  Run: `rm src/main/kotlin/com/realillust/analysis/application/NoopIdempotencyGate.kt`
  Expected: File deleted.

- [ ] **Step 2: Run Gradle build to verify compilation fails**
  Run: `./gradlew compileKotlin`
  Expected: FAIL (NoopIdempotencyGate is missing, other classes still referencing old IdempotencyGate method signature).

- [ ] **Step 3: Implement PersistentIdempotencyGate**
  Implement checking, claiming (saving `PROCESSING` row), and completing (updating to `COMPLETED`).

  File: `src/main/kotlin/com/realillust/analysis/application/PersistentIdempotencyGate.kt`
  ```kotlin
  package com.realillust.analysis.application

  import com.realillust.analysis.application.dto.AnalysisAdmissionContext
  import com.realillust.analysis.application.dto.AnalysisReceiptResult
  import com.realillust.analysis.application.exception.IdempotencyConflictException
  import com.realillust.analysis.application.exception.IdempotencyInProgressException
  import com.realillust.analysis.domain.AnalysisIdempotencyKey
  import com.realillust.analysis.domain.AnalysisIdempotencyKeyStatus
  import org.springframework.stereotype.Component
  import tools.jackson.databind.ObjectMapper

  @Component
  class PersistentIdempotencyGate(
      private val repository: AnalysisIdempotencyKeyRepository,
      private val objectMapper: ObjectMapper
  ) : IdempotencyGate {

      override fun checkOrClaim(context: AnalysisAdmissionContext, requestHash: String): IdempotencyResult {
          val key = context.idempotencyKey ?: return IdempotencyResult.Proceed

          val existing = repository.findByOrganizationIdAndApiKeyIdAndIdempotencyKey(
              context.organizationId, context.apiKeyId, key
          )

          if (existing != null) {
              if (existing.requestHash != requestHash) {
                  throw IdempotencyConflictException()
              }
              return when (existing.status) {
                  AnalysisIdempotencyKeyStatus.PROCESSING -> throw IdempotencyInProgressException()
                  AnalysisIdempotencyKeyStatus.COMPLETED -> {
                      val payload = requireNotNull(existing.responsePayload) { "Completed record must have response payload" }
                      val result = objectMapper.readValue(payload, AnalysisReceiptResult::class.java)
                      IdempotencyResult.Replay(result)
                  }
              }
          }

          // Claim the key
          repository.save(
              AnalysisIdempotencyKey(
                  organizationId = context.organizationId,
                  apiKeyId = context.apiKeyId,
                  idempotencyKey = key,
                  requestHash = requestHash,
                  status = AnalysisIdempotencyKeyStatus.PROCESSING
              )
          )
          return IdempotencyResult.Proceed
      }

      override fun complete(
          context: AnalysisAdmissionContext,
          requestHash: String,
          analysisId: Long,
          result: AnalysisReceiptResult
      ) {
          val key = context.idempotencyKey ?: return

          val existing = requireNotNull(
              repository.findByOrganizationIdAndApiKeyIdAndIdempotencyKey(
                  context.organizationId, context.apiKeyId, key
              )
          ) { "Idempotency key record not found on complete" }

          val payload = objectMapper.writeValueAsString(result)
          existing.complete(analysisId, 202, payload)
          repository.save(existing)
      }
  }
  ```

- [ ] **Step 4: Commit changes**
  ```bash
  git rm src/main/kotlin/com/realillust/analysis/application/NoopIdempotencyGate.kt
  git add src/main/kotlin/com/realillust/analysis/application/IdempotencyGate.kt \
          src/main/kotlin/com/realillust/analysis/application/IdempotencyResult.kt \
          src/main/kotlin/com/realillust/analysis/application/PersistentIdempotencyGate.kt
  git commit -m "feat: implement PersistentIdempotencyGate replacing NoopIdempotencyGate"
  ```

---

### Task 5: Integration in Admission Context and AnalysisReceiptService

**Files:**
- Modify: `src/main/kotlin/com/realillust/analysis/application/dto/CreateAnalysisReceiptCommand.kt`
- Modify: `src/main/kotlin/com/realillust/analysis/application/dto/AnalysisAdmissionContext.kt`
- Modify: `src/main/kotlin/com/realillust/analysis/application/AnalysisReceiptService.kt`
- Modify: `src/test/kotlin/com/realillust/analysis/application/AnalysisReceiptServiceTest.kt`

**Interfaces:**
- Consumes: Updated `IdempotencyGate`
- Produces: Integrated `AnalysisReceiptService` API

- [ ] **Step 1: Write integration tests for AnalysisReceiptService**
  Add mock-based service tests verifying claim, replay, conflict, and complete flows.

  Modify: `src/test/kotlin/com/realillust/analysis/application/AnalysisReceiptServiceTest.kt`
  Replace/extend class to mock `IdempotencyGate` and verify outcomes. Add these tests:

  ```kotlin
      @Test
      fun `멱등성 키가 지정된 최초 요청 시 RECEIVED 응답을 반환하고 완료 시 COMPLETED 상태로 저장한다`() {
          val command = CreateAnalysisReceiptCommand(1L, 2L, payload, "idemp-key-1")
          val context = AnalysisAdmissionContext(1L, 2L, payload, "idemp-key-1")
          val hash = IdempotencyHasher.hash(payload)
          
          every { idempotencyGate.checkOrClaim(context, hash) } returns IdempotencyResult.Proceed
          every { admissionPipeline.admit(context) } returns usageGrant
          every { publicIdGenerator.generate() } returns UUID.randomUUID()
          val savedAnalysis = Analysis(UUID.randomUUID(), 1L, 2L, AnalysisSource.API, AnalysisStatus.RECEIVED, payload).apply { id = 100L }
          every { analysisRepository.save(any()) } returns savedAnalysis
          every { usageService.createReservation(usageGrant, 100L) } returns Unit
          every { jobService.create(100L) } returns Unit
          
          val expectedResult = AnalysisReceiptResult(savedAnalysis.publicId.toString(), "RECEIVED")
          every { idempotencyGate.complete(context, hash, 100L, expectedResult) } returns Unit

          val result = service.create(command)

          assertThat(result.status).isEqualTo("RECEIVED")
          verify(exactly = 1) { idempotencyGate.checkOrClaim(context, hash) }
          verify(exactly = 1) { idempotencyGate.complete(context, hash, 100L, expectedResult) }
      }

      @Test
      fun `멱등성 키가 지정된 두 번째 요청(이미 완료됨)인 경우 기존 분석 결과를 재현한다`() {
          val command = CreateAnalysisReceiptCommand(1L, 2L, payload, "idemp-key-1")
          val context = AnalysisAdmissionContext(1L, 2L, payload, "idemp-key-1")
          val hash = IdempotencyHasher.hash(payload)
          
          val replayedResult = AnalysisReceiptResult("existing-uuid", "RECEIVED")
          every { idempotencyGate.checkOrClaim(context, hash) } returns IdempotencyResult.Replay(replayedResult)

          val result = service.create(command)

          assertThat(result).isEqualTo(replayedResult)
          verify(exactly = 1) { idempotencyGate.checkOrClaim(context, hash) }
          verify(exactly = 0) { admissionPipeline.admit(any()) } // Admission pipeline bypassed!
      }
  ```

- [ ] **Step 2: Run test to verify it fails**
  Run: `./gradlew test --tests "*AnalysisReceiptServiceTest*"`
  Expected: FAIL with compilation errors (missing `idempotencyKey` in commands/context).

- [ ] **Step 3: Implement context updates and service integration**
  Modify DTOs and update `AnalysisReceiptService` to coordinate the gate.

  Modify: `src/main/kotlin/com/realillust/analysis/application/dto/CreateAnalysisReceiptCommand.kt`
  ```kotlin
  package com.realillust.analysis.application.dto

  import tools.jackson.databind.JsonNode

  data class CreateAnalysisReceiptCommand(
      val organizationId: Long,
      val apiKeyId: Long,
      val requestPayload: JsonNode,
      val idempotencyKey: String? = null
  )
  ```

  Modify: `src/main/kotlin/com/realillust/analysis/application/dto/AnalysisAdmissionContext.kt`
  ```kotlin
  package com.realillust.analysis.application.dto

  import tools.jackson.databind.JsonNode

  data class AnalysisAdmissionContext(
      val organizationId: Long,
      val apiKeyId: Long,
      val requestPayload: JsonNode,
      val idempotencyKey: String? = null
  )
  ```

  Modify: `src/main/kotlin/com/realillust/analysis/application/AnalysisReceiptService.kt`
  Inject `IdempotencyGate` instead of old dependency and implement the logic.
  ```kotlin
  package com.realillust.analysis.application

  import com.realillust.analysis.application.dto.AnalysisAdmissionContext
  import com.realillust.analysis.application.dto.AnalysisReceiptResult
  import com.realillust.analysis.application.dto.CreateAnalysisReceiptCommand
  import com.realillust.analysis.domain.Analysis
  import com.realillust.analysis.domain.AnalysisPublicIdGenerator
  import com.realillust.analysis.domain.AnalysisSource
  import com.realillust.analysis.domain.AnalysisStatus
  import org.springframework.stereotype.Service
  import org.springframework.transaction.annotation.Transactional

  @Service
  class AnalysisReceiptService(
      private val analysisRepository: AnalysisRepository,
      private val analysisPublicIdGenerator: AnalysisPublicIdGenerator,
      private val analysisAdmissionPipeline: AnalysisAdmissionPipeline,
      private val analysisUsageService: AnalysisUsageService,
      private val analysisJobService: AnalysisJobService,
      private val idempotencyGate: IdempotencyGate,
  ) {
      @Transactional
      fun create(command: CreateAnalysisReceiptCommand): AnalysisReceiptResult {
          val context = AnalysisAdmissionContext(
              organizationId = command.organizationId,
              apiKeyId = command.apiKeyId,
              requestPayload = command.requestPayload,
              idempotencyKey = command.idempotencyKey
          )

          if (context.idempotencyKey != null) {
              val requestHash = IdempotencyHasher.hash(context.requestPayload)
              when (val gateResult = idempotencyGate.checkOrClaim(context, requestHash)) {
                  is IdempotencyResult.Replay -> return gateResult.result
                  is IdempotencyResult.Proceed -> {}
              }
          }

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
          analysisUsageService.createReservation(usageReservationGrant, saved.id)
          analysisJobService.create(saved.id)

          val result = AnalysisReceiptResult(
              analysisId = saved.publicId.toString(),
              status = saved.status.name,
          )

          if (context.idempotencyKey != null) {
              val requestHash = IdempotencyHasher.hash(context.requestPayload)
              idempotencyGate.complete(context, requestHash, saved.id, result)
          }

          return result
      }
  }
  ```

- [ ] **Step 4: Run tests to verify they pass**
  Run: `./gradlew test --tests "*AnalysisReceiptServiceTest*"`
  Expected: PASS

- [ ] **Step 5: Commit changes**
  ```bash
  git add src/main/kotlin/com/realillust/analysis/application/dto/CreateAnalysisReceiptCommand.kt \
          src/main/kotlin/com/realillust/analysis/application/dto/AnalysisAdmissionContext.kt \
          src/main/kotlin/com/realillust/analysis/application/AnalysisReceiptService.kt \
          src/test/kotlin/com/realillust/analysis/application/AnalysisReceiptServiceTest.kt
  git commit -m "feat: integrate IdempotencyGate in AnalysisReceiptService"
  ```

---

## Task 6: Controller Header Mapping and Concurrency Handling

**Files:**
- Modify: `src/main/kotlin/com/realillust/analysis/presentation/AnalysisV1Controller.kt`
- Create: `src/test/kotlin/com/realillust/analysis/presentation/AnalysisV1ControllerIdempotencyTest.kt`

**Interfaces:**
- Consumes: `AnalysisReceiptService`
- Produces: API endpoint with optional `Idempotency-Key` header.

- [ ] **Step 1: Write integration tests for API controller idempotency**
  Create full REST integration tests targeting the endpoint with headers.

  File: `src/test/kotlin/com/realillust/analysis/presentation/AnalysisV1ControllerIdempotencyTest.kt`
  ```kotlin
  package com.realillust.analysis.presentation

  import com.realillust.apikey.application.ApiKeyService
  import com.realillust.apikey.application.ApiKeyRepository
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
  import io.restassured.RestAssured
  import io.restassured.http.ContentType
  import org.hamcrest.Matchers.equalTo
  import org.junit.jupiter.api.BeforeEach
  import org.junit.jupiter.api.Test
  import org.springframework.boot.test.web.server.LocalServerPort
  import java.util.concurrent.CompletableFuture
  import java.util.concurrent.Executors

  class AnalysisV1ControllerIdempotencyTest(
      private val userRepository: UserRepository,
      private val organizationRepository: OrganizationRepository,
      private val organizationMemberRepository: OrganizationMemberRepository,
      private val organizationEntitlementRepository: OrganizationEntitlementRepository,
      private val apiKeyRepository: ApiKeyRepository,
      private val apiKeyService: ApiKeyService,
  ) : AbstractIntegrationTest() {

      @LocalServerPort
      private var port: Int = 0

      private lateinit var apiSecret: String

      @BeforeEach
      fun setUp() {
          RestAssured.port = port
          val owner = userRepository.save(User(name = "User", email = "controller-idemp@example.com", emailVerified = true, image = null))
          val org = organizationRepository.save(Organization(publicId = "org_controller_idemp", name = "org"))
          organizationMemberRepository.save(OrganizationMember(organizationId = org.id, userId = owner.id, role = OrganizationRole.OWNER))
          organizationEntitlementRepository.save(OrganizationEntitlement(organizationId = org.id, planCode = PlanCode.FREE))
          val apiKey = apiKeyService.create(owner.id, org.publicId, "test-key")
          apiSecret = apiKey.secret
      }

      @Test
      fun `동일한 Idempotency-Key와 동일한 바디로 요청을 연속해서 보내면 저장된 동일한 응답을 반환한다`() {
          val payload = """{"input":{"kind":"idempotency_test"}}"""
          val key = "idem-key-999"

          // 1. First Request
          val firstId = RestAssured.given()
              .header("X-API-KEY", apiSecret)
              .header("Idempotency-Key", key)
              .contentType(ContentType.JSON)
              .body(payload)
              .`when`()
              .post("/v1/analyses")
              .then()
              .statusCode(202)
              .body("success", equalTo(true))
              .extract()
              .path<String>("data.analysisId")

          // 2. Replay Request
          RestAssured.given()
              .header("X-API-KEY", apiSecret)
              .header("Idempotency-Key", key)
              .contentType(ContentType.JSON)
              .body(payload)
              .`when`()
              .post("/v1/analyses")
              .then()
              .statusCode(202)
              .body("success", equalTo(true))
              .body("data.analysisId", equalTo(firstId))
      }

      @Test
      fun `동일한 Idempotency-Key지만 다른 바디로 요청을 보내면 409 IDEMPOTENCY_CONFLICT 에러를 반환한다`() {
          val payload1 = """{"input":{"kind":"body1"}}"""
          val payload2 = """{"input":{"kind":"body2"}}"""
          val key = "idem-key-888"

          RestAssured.given()
              .header("X-API-KEY", apiSecret)
              .header("Idempotency-Key", key)
              .contentType(ContentType.JSON)
              .body(payload1)
              .`when`()
              .post("/v1/analyses")
              .then()
              .statusCode(202)

          RestAssured.given()
              .header("X-API-KEY", apiSecret)
              .header("Idempotency-Key", key)
              .contentType(ContentType.JSON)
              .body(payload2)
              .`when`()
              .post("/v1/analyses")
              .then()
              .statusCode(409)
              .body("success", equalTo(false))
              .body("error.code", equalTo("IDEMPOTENCY_CONFLICT"))
      }

      @Test
      fun `동시에 동일한 멱등키로 여러 요청이 유입되면 한 개만 수락되고 나머지는 409 IDEMPOTENCY_IN_PROGRESS 또는 COMPLETED를 반환한다`() {
          val payload = """{"input":{"kind":"concurrent"}}"""
          val key = "idem-key-concurrent"
          val executor = Executors.newFixedThreadPool(4)

          val futures = (1..4).map {
              CompletableFuture.supplyAsync({
                  RestAssured.given()
                      .header("X-API-KEY", apiSecret)
                      .header("Idempotency-Key", key)
                      .contentType(ContentType.JSON)
                      .body(payload)
                      .`when`()
                      .post("/v1/analyses")
              }, executor)
          }

          CompletableFuture.allOf(*futures.toTypedArray()).join()
          val responses = futures.map { it.get() }

          val succeeded = responses.count { it.statusCode == 202 }
          val rejected = responses.count { it.statusCode == 409 }

          assertThat(succeeded).isEqualTo(1)
          assertThat(rejected).isEqualTo(3)

          responses.filter { it.statusCode == 409 }.forEach {
              it.then().body("error.code", equalTo("IDEMPOTENCY_IN_PROGRESS"))
          }
          executor.shutdown()
      }
  }
  ```

- [ ] **Step 2: Run test to verify it fails**
  Run: `./gradlew test --tests "*AnalysisV1ControllerIdempotencyTest*"`
  Expected: FAIL (Header not supported yet).

- [ ] **Step 3: Modify Controller to bind header and catch unique constraint violations**
  Accept header parameter and handle concurrent insertion exceptions.

  Modify: `src/main/kotlin/com/realillust/analysis/presentation/AnalysisV1Controller.kt`
  ```kotlin
  package com.realillust.analysis.presentation

  import com.realillust.analysis.application.AnalysisQueryService
  import com.realillust.analysis.application.AnalysisReceiptService
  import com.realillust.analysis.application.dto.CreateAnalysisReceiptCommand
  import com.realillust.analysis.application.exception.IdempotencyInProgressException
  import com.realillust.analysis.presentation.dto.AnalysisReceiptResponse
  import com.realillust.analysis.presentation.dto.AnalysisResponse
  import com.realillust.analysis.presentation.dto.toResponse
  import com.realillust.common.presentation.response.AppResponse
  import com.realillust.common.presentation.security.ApiKeyPrincipal
  import org.springframework.dao.DataIntegrityViolationException
  import org.springframework.http.HttpStatus
  import org.springframework.http.ResponseEntity
  import org.springframework.security.core.annotation.AuthenticationPrincipal
  import org.springframework.web.bind.annotation.GetMapping
  import org.springframework.web.bind.annotation.PathVariable
  import org.springframework.web.bind.annotation.PostMapping
  import org.springframework.web.bind.annotation.RequestBody
  import org.springframework.web.bind.annotation.RequestHeader
  import org.springframework.web.bind.annotation.RequestMapping
  import org.springframework.web.bind.annotation.RestController
  import tools.jackson.databind.node.ObjectNode
  import java.util.UUID

  @RestController
  @RequestMapping("/v1/analyses")
  class AnalysisV1Controller(
      private val analysisReceiptService: AnalysisReceiptService,
      private val analysisQueryService: AnalysisQueryService,
  ) {

      @PostMapping
      fun create(
          @AuthenticationPrincipal principal: ApiKeyPrincipal,
          @RequestHeader("Idempotency-Key", required = false) idempotencyKey: String?,
          @RequestBody requestPayload: ObjectNode,
      ): ResponseEntity<AppResponse<AnalysisReceiptResponse>> {
          val command = CreateAnalysisReceiptCommand(
              organizationId = principal.organizationId,
              apiKeyId = principal.apiKeyId,
              requestPayload = requestPayload,
              idempotencyKey = idempotencyKey,
          )
          try {
              val result = analysisReceiptService.create(command)
              return ResponseEntity.status(HttpStatus.ACCEPTED).body(AppResponse.success(result.toResponse()))
          } catch (e: DataIntegrityViolationException) {
              if (idempotencyKey != null) {
                  // DB unique constraint collision under concurrency race triggers this.
                  throw IdempotencyInProgressException()
              }
              throw e
          }
      }

      @GetMapping("/{analysisId}")
      fun get(
          @AuthenticationPrincipal principal: ApiKeyPrincipal,
          @PathVariable analysisId: UUID,
      ): ResponseEntity<AppResponse<AnalysisResponse>> {
          val result = analysisQueryService.get(principal.organizationId, analysisId)
          return ResponseEntity.ok(AppResponse.success(result.toResponse()))
      }
  }
  ```

- [ ] **Step 4: Run all tests to verify everything passes**
  Run: `./gradlew test`
  Expected: BUILD SUCCESSFUL (All tests pass).

- [ ] **Step 5: Commit changes**
  ```bash
  git add src/main/kotlin/com/realillust/analysis/presentation/AnalysisV1Controller.kt \
          src/test/kotlin/com/realillust/analysis/presentation/AnalysisV1ControllerIdempotencyTest.kt
  git commit -m "feat: wire Idempotency-Key header and catch constraint violations in Controller"
  ```
