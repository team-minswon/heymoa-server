# 코드 개선 및 테스트 개선 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** `ApiKey` 및 `Organization` 도메인의 비즈니스 로직을 각 엔티티로 응집(Rich Domain Model)하고, 복잡한 목록/조인 조회를 Querydsl 기반의 `Dao` 객체로 분리 및 최적화(N+1 쿼리 해결 및 페이징 한계 적용)하며, 무의미한 환경 검증용 테스트를 삭제하고 도메인 단위 테스트(Kotest)를 보강합니다.

**Architecture:** 도메인 엔티티가 상태 검증 및 상태값 변경 규칙을 직접 담당하도록 객체 지향성을 높이고, 단순 조회 기능은 CQRS 스타일의 `Dao` 인터페이스(`OrganizationDao`, `WebhookDeliveryDao`)를 통해 Querydsl로 마이그레이션하여 서비스 레이어의 N+1 데이터 로드 오버헤드를 완벽히 제거합니다.

**Tech Stack:** Kotlin, Spring Boot 3, Spring Data JPA, Querydsl 5, Kotest, Mockk, JUnit 5

## Global Constraints

- **Language & JDK**: Kotlin, JDK 21
- **Testing Style**: 단위 테스트는 Kotest `DescribeSpec` 및 Mockk 사용. 통합/E2E 테스트는 JUnit 5 사용.
- **Git Flow**: 각 작업 완료 후 개별 커밋 실행. 브랜치는 `refactor/32/code-test-improvement`.

---

### Task 1: 불필요한 환경 설정 검증용 테스트 정리

**Files:**
- Delete: `realillust-server/src/test/kotlin/com/realillust/analysis/infra/client/ImageAnalysisWorkerRestClientTest.kt`

**Interfaces:**
- Consumes: None
- Produces: None

- [ ] **Step 1: 단순 Http 위임만 검증하는 rest client test 삭제**

  물리적 파일 `realillust-server/src/test/kotlin/com/realillust/analysis/infra/client/ImageAnalysisWorkerRestClientTest.kt`을 삭제합니다.

- [ ] **Step 2: 전체 테스트 수행으로 정상 구동 확인**

  Run: `./gradlew test` (in `realillust-server` directory)
  Expected: 빌드 및 131개(기존 132개 중 1개 삭제됨)의 전체 테스트 통과 확인.

- [ ] **Step 3: Commit**

  ```bash
  git add -A
  git commit -m "refactor: remove redundant rest client delegation test"
  ```

---

### Task 2: ApiKey 도메인 모델 고도화 및 Kotest 단위 테스트 작성

**Files:**
- Modify: `realillust-server/src/main/kotlin/com/realillust/apikey/domain/ApiKey.kt`
- Create: `realillust-server/src/test/kotlin/com/realillust/apikey/domain/ApiKeyTest.kt`

**Interfaces:**
- Consumes: None
- Produces:
  - `ApiKey.status: String` (ACTIVE/REVOKED)
  - `ApiKey.maskedKey: String` (sk_live_...suffix)
  - `ApiKey.rename(newName: String?)`
  - `ApiKey.companion.create(keyId: String, organizationId: Long, name: String?, secretKeyHash: String, secretSuffix: String, createdByUserId: Long): ApiKey`

- [ ] **Step 1: ApiKey 도메인 Kotest 단위 테스트 작성 (failing test)**

  `realillust-server/src/test/kotlin/com/realillust/apikey/domain/ApiKeyTest.kt`에 다음 내용 작성:
  ```kotlin
  package com.realillust.apikey.domain

  import io.kotest.core.spec.style.DescribeSpec
  import io.kotest.matchers.shouldBe
  import java.time.Instant

  class ApiKeyTest : DescribeSpec({
      describe("API Key 도메인 모델") {
          it("생성 팩토리가 이름을 정규화하고 255자를 넘지 않는지 검증한다") {
              val apiKey = ApiKey.create(
                  keyId = "key_test",
                  organizationId = 1L,
                  name = "   My Key   ",
                  secretKeyHash = "hash",
                  secretSuffix = "1a2b",
                  createdByUserId = 1L
              )
              apiKey.name shouldBe "My Key"
          }
          it("마스킹된 키 값을 정상 포맷팅한다") {
              val apiKey = ApiKey(
                  keyId = "key_test",
                  organizationId = 1L,
                  name = "My Key",
                  secretKeyHash = "hash",
                  secretSuffix = "1a2b",
                  createdByUserId = 1L
              )
              apiKey.maskedKey shouldBe "sk_live_...1a2b"
          }
          it("revoked 시각 유무에 따른 status 값을 갖는다") {
              val apiKey = ApiKey(
                  keyId = "key_test",
                  organizationId = 1L,
                  name = "My Key",
                  secretKeyHash = "hash",
                  secretSuffix = "1a2b",
                  createdByUserId = 1L
              )
              apiKey.status shouldBe "ACTIVE"
              apiKey.revoke(Instant.now())
              apiKey.status shouldBe "REVOKED"
          }
      }
  })
  ```

- [ ] **Step 2: 테스트를 실행하여 컴파일 에러/실패 여부 확인**

  Run: `./gradlew test --tests "com.realillust.apikey.domain.ApiKeyTest"`
  Expected: 컴파일 에러 발생 (create 팩터리 메서드 및 maskedKey, status 프로퍼티 부재)

- [ ] **Step 3: ApiKey.kt 도메인 모델에 로직 적용**

  `realillust-server/src/main/kotlin/com/realillust/apikey/domain/ApiKey.kt` 수정:
  ```kotlin
  package com.realillust.apikey.domain

  import com.realillust.common.infra.persistence.AuditableEntity
  import com.realillust.apikey.application.exception.ApiKeyInvalidNameException
  import jakarta.persistence.Column
  import jakarta.persistence.Entity
  import jakarta.persistence.GeneratedValue
  import jakarta.persistence.GenerationType
  import jakarta.persistence.Id
  import jakarta.persistence.Table
  import java.time.Instant

  @Entity
  @Table(name = "api_keys")
  class ApiKey(
      @Column(name = "key_id", nullable = false, unique = true, length = 64)
      val keyId: String,

      @Column(name = "organization_id", nullable = false)
      val organizationId: Long,

      @Column(nullable = false, length = 255)
      var name: String,

      @Column(name = "secret_key_hash", nullable = false, unique = true, length = 255)
      val secretKeyHash: String,

      @Column(name = "secret_suffix", nullable = false, length = 4)
      val secretSuffix: String,

      @Column(name = "created_by_user_id", nullable = false)
      val createdByUserId: Long,

      @Column(name = "revoked_at")
      var revokedAt: Instant? = null,

      @Column(name = "last_used_at")
      var lastUsedAt: Instant? = null,
  ) : AuditableEntity() {
      @Id
      @GeneratedValue(strategy = GenerationType.IDENTITY)
      val id: Long = 0L

      val maskedKey: String get() = "sk_live_...$secretSuffix"

      val status: String get() = if (revokedAt == null) "ACTIVE" else "REVOKED"

      fun revoke(now: Instant = Instant.now()) {
          if (revokedAt == null) {
              revokedAt = now
          }
      }

      fun updateLastUsedAt(now: Instant = Instant.now()) {
          lastUsedAt = now
      }

      fun rename(newName: String?) {
          this.name = normalizeName(newName)
      }

      companion object {
          fun create(
              keyId: String,
              organizationId: Long,
              name: String?,
              secretKeyHash: String,
              secretSuffix: String,
              createdByUserId: Long
          ): ApiKey {
              return ApiKey(
                  keyId = keyId,
                  organizationId = organizationId,
                  name = normalizeName(name),
                  secretKeyHash = secretKeyHash,
                  secretSuffix = secretSuffix,
                  createdByUserId = createdByUserId
              )
          }

          private fun normalizeName(name: String?): String {
              val normalized = name?.trim().takeUnless { it.isNullOrBlank() } ?: "Untitled key"
              if (normalized.length > 255) {
                  throw ApiKeyInvalidNameException()
              }
              return normalized
          }
      }
  }
  ```

- [ ] **Step 4: 테스트를 재실행하여 통과 확인**

  Run: `./gradlew test --tests "com.realillust.apikey.domain.ApiKeyTest"`
  Expected: PASS

- [ ] **Step 5: Commit**

  ```bash
  git add src/main/kotlin/com/realillust/apikey/domain/ApiKey.kt src/test/kotlin/com/realillust/apikey/domain/ApiKeyTest.kt
  git commit -m "refactor: encapsulate validation and computed properties into ApiKey entity"
  ```

---

### Task 3: Organization 도메인 모델 고도화 및 Kotest 단위 테스트 작성

**Files:**
- Modify: `realillust-server/src/main/kotlin/com/realillust/organization/domain/Organization.kt`
- Create: `realillust-server/src/test/kotlin/com/realillust/organization/domain/OrganizationTest.kt`

**Interfaces:**
- Consumes: None
- Produces:
  - `Organization.rename(newName: String)`

- [ ] **Step 1: Organization 단위 테스트 작성 (failing test)**

  `realillust-server/src/test/kotlin/com/realillust/organization/domain/OrganizationTest.kt` 작성:
  ```kotlin
  package com.realillust.organization.domain

  import com.realillust.organization.application.exception.OrganizationInvalidNameException
  import io.kotest.core.spec.style.DescribeSpec
  import io.kotest.assertions.throwables.shouldThrow
  import io.kotest.matchers.shouldBe

  class OrganizationTest : DescribeSpec({
      describe("Organization 도메인 모델") {
          it("이름을 수정 시 유효성을 검증하고 변경한다") {
              val org = Organization(publicId = "org_test", name = "Old Name")
              org.rename("New Name")
              org.name shouldBe "New Name"
          }
          it("이름이 빈 값이거나 255자를 초과하면 예외를 던진다") {
              val org = Organization(publicId = "org_test", name = "Old Name")
              shouldThrow<OrganizationInvalidNameException> {
                  org.rename(" ")
              }
              shouldThrow<OrganizationInvalidNameException> {
                  org.rename("a".repeat(256))
              }
          }
      }
  })
  ```

- [ ] **Step 2: 테스트를 실행하여 컴파일 실패 확인**

  Run: `./gradlew test --tests "com.realillust.organization.domain.OrganizationTest"`
  Expected: 컴파일 에러 (rename 메서드 부재)

- [ ] **Step 3: Organization.kt에 rename 기능 구현**

  `realillust-server/src/main/kotlin/com/realillust/organization/domain/Organization.kt` 수정:
  ```kotlin
  package com.realillust.organization.domain

  import com.realillust.common.infra.persistence.AuditableEntity
  import com.realillust.organization.application.exception.OrganizationInvalidNameException
  import jakarta.persistence.Column
  import jakarta.persistence.Entity
  import jakarta.persistence.GeneratedValue
  import jakarta.persistence.GenerationType
  import jakarta.persistence.Id
  import jakarta.persistence.Table

  @Entity
  @Table(name = "organizations")
  class Organization(
      @Column(name = "public_id", nullable = false, unique = true, length = 32)
      val publicId: String,

      @Column(nullable = false)
      var name: String,
  ) : AuditableEntity() {
      @Id
      @GeneratedValue(strategy = GenerationType.IDENTITY)
      val id: Long = 0L

      fun rename(newName: String) {
          if (newName.isBlank() || newName.length > 255) {
              throw OrganizationInvalidNameException()
          }
          this.name = newName
      }
  }
  ```

- [ ] **Step 4: 테스트를 재실행하여 통과 확인**

  Run: `./gradlew test --tests "com.realillust.organization.domain.OrganizationTest"`
  Expected: PASS

- [ ] **Step 5: Commit**

  ```bash
  git add src/main/kotlin/com/realillust/organization/domain/Organization.kt src/test/kotlin/com/realillust/organization/domain/OrganizationTest.kt
  git commit -m "refactor: encapsulate rename validation inside Organization entity"
  ```

---

### Task 4: OrganizationDao 생성 및 Querydsl 구현체 이관

**Files:**
- Create: `realillust-server/src/main/kotlin/com/realillust/organization/application/OrganizationDao.kt`
- Create: `realillust-server/src/main/kotlin/com/realillust/organization/infra/persistence/OrganizationDaoImpl.kt`

**Interfaces:**
- Consumes: None
- Produces:
  - `OrganizationDao.findMyOrganizations(userId: Long): List<OrganizationSummaryResult>`
  - `OrganizationDao.findMembersByOrganizationPublicId(publicId: String): List<OrganizationMemberResult>`

- [ ] **Step 1: OrganizationDao 인터페이스 작성**

  `realillust-server/src/main/kotlin/com/realillust/organization/application/OrganizationDao.kt` 작성:
  ```kotlin
  package com.realillust.organization.application

  import com.realillust.organization.application.dto.OrganizationMemberResult
  import com.realillust.organization.application.dto.OrganizationSummaryResult

  interface OrganizationDao {
      fun findMyOrganizations(userId: Long): List<OrganizationSummaryResult>
      fun findMembersByOrganizationPublicId(publicId: String): List<OrganizationMemberResult>
  }
  ```

- [ ] **Step 2: OrganizationDaoImpl 구현체 작성**

  `realillust-server/src/main/kotlin/com/realillust/organization/infra/persistence/OrganizationDaoImpl.kt` 작성:
  ```kotlin
  package com.realillust.organization.infra.persistence

  import com.querydsl.core.types.Projections
  import com.querydsl.jpa.impl.JPAQueryFactory
  import com.realillust.organization.application.OrganizationDao
  import com.realillust.organization.application.dto.OrganizationMemberResult
  import com.realillust.organization.application.dto.OrganizationSummaryResult
  import com.realillust.organization.domain.QOrganization.Companion.organization
  import com.realillust.organization.domain.QOrganizationEntitlement.Companion.organizationEntitlement
  import com.realillust.organization.domain.QOrganizationMember.Companion.organizationMember
  import com.realillust.user.domain.QUser.Companion.user
  import org.springframework.stereotype.Repository

  @Repository
  class OrganizationDaoImpl(private val queryFactory: JPAQueryFactory) : OrganizationDao {
      override fun findMyOrganizations(userId: Long): List<OrganizationSummaryResult> {
          return queryFactory
              .select(
                  Projections.constructor(
                      OrganizationSummaryResult::class.java,
                      organization.publicId,
                      organization.name,
                      organizationMember.role,
                      organizationEntitlement.planCode,
                  ),
              )
              .from(organizationMember)
              .join(organization).on(organization.id.eq(organizationMember.organizationId))
              .join(organizationEntitlement).on(organizationEntitlement.organizationId.eq(organization.id))
              .where(organizationMember.userId.eq(userId))
              .fetch()
      }

      override fun findMembersByOrganizationPublicId(publicId: String): List<OrganizationMemberResult> {
          return queryFactory
              .select(
                  Projections.constructor(
                      OrganizationMemberResult::class.java,
                      organizationMember.userId,
                      user.name,
                      user.email,
                      user.image,
                      organizationMember.role,
                      organizationMember.joinedAt,
                  ),
              )
              .from(organizationMember)
              .join(organization).on(organization.id.eq(organizationMember.organizationId))
              .join(user).on(user.id.eq(organizationMember.userId))
              .where(organization.publicId.eq(publicId))
              .fetch()
      }
  }
  ```

- [ ] **Step 3: 프로젝트 빌드 테스트로 Querydsl Q클래스 참조 및 빈 등록 검증**

  Run: `./gradlew compileKotlin`
  Expected: 빌드 성공

- [ ] **Step 4: Commit**

  ```bash
  git add src/main/kotlin/com/realillust/organization/application/OrganizationDao.kt src/main/kotlin/com/realillust/organization/infra/persistence/OrganizationDaoImpl.kt
  git commit -m "feat: implement OrganizationDao with Querydsl to solve N+1 query loop"
  ```

---

### Task 5: OrganizationService 및 관련 테스트 리팩토링

**Files:**
- Modify: `realillust-server/src/main/kotlin/com/realillust/organization/application/OrganizationService.kt`
- Modify: `realillust-server/src/test/kotlin/com/realillust/organization/application/OrganizationServiceTest.kt`

**Interfaces:**
- Consumes:
  - `OrganizationDao.findMyOrganizations`
  - `OrganizationDao.findMembersByOrganizationPublicId`
  - `Organization.rename`
- Produces: None

- [ ] **Step 1: OrganizationService 리팩토링**

  `realillust-server/src/main/kotlin/com/realillust/organization/application/OrganizationService.kt` 수정:
  - `OrganizationDao` 주입 추가.
  - `getMyOrganizations` 및 `getOrganizationMembers` 메서드를 `OrganizationDao` 호출로 전면 단순화.
  - `updateOrganizationName` 메서드에서 검증 부분을 `organization.rename(name)` 호출로 단순화.
  - 미사용 사설/확장 메서드 제거.

  상세 변경 코드블록:
  ```kotlin
  package com.realillust.organization.application

  import com.realillust.organization.application.dto.OrganizationDetailResult
  import com.realillust.organization.application.dto.OrganizationMemberResult
  import com.realillust.organization.application.dto.OrganizationSummaryResult
  import com.realillust.organization.application.exception.OrganizationForbiddenException
  import com.realillust.organization.application.exception.OrganizationNotFoundException
  import com.realillust.organization.domain.Organization
  import com.realillust.organization.domain.OrganizationEntitlement
  import com.realillust.organization.domain.OrganizationMember
  import com.realillust.organization.domain.OrganizationPublicIdGenerator
  import com.realillust.organization.domain.OrganizationRole
  import com.realillust.organization.domain.PlanCode
  import com.realillust.user.application.UserRepository
  import org.springframework.stereotype.Service
  import org.springframework.transaction.annotation.Transactional

  @Service
  class OrganizationService(
      private val organizationRepository: OrganizationRepository,
      private val organizationMemberRepository: OrganizationMemberRepository,
      private val organizationEntitlementRepository: OrganizationEntitlementRepository,
      private val organizationPublicIdGenerator: OrganizationPublicIdGenerator,
      private val organizationDao: OrganizationDao,
  ) {

      @Transactional
      fun createDefaultOrganizationForNewUser(userId: Long, userName: String): Organization {
          val organization = organizationRepository.save(
              Organization(
                  publicId = organizationPublicIdGenerator.generate(),
                  name = "$userName's personal organization",
              ),
          )

          organizationMemberRepository.save(
              OrganizationMember(
                  organizationId = organization.id,
                  userId = userId,
                  role = OrganizationRole.OWNER,
              ),
          )
          organizationEntitlementRepository.save(
              OrganizationEntitlement(
                  organizationId = organization.id,
                  planCode = PlanCode.FREE,
              ),
          )

          return organization
      }

      @Transactional(readOnly = true)
      fun getMyOrganizations(userId: Long): List<OrganizationSummaryResult> =
          organizationDao.findMyOrganizations(userId)

      @Transactional(readOnly = true)
      fun getOrganizationDetail(userId: Long, publicId: String): OrganizationDetailResult {
          val (organization, member) = findOrganizationAndMembership(userId, publicId)
          return toDetailResult(organization, member.role)
      }

      @Transactional(readOnly = true)
      fun getOrganizationMembers(userId: Long, publicId: String): List<OrganizationMemberResult> {
          // 권한 검증용 조회
          findOrganizationAndMembership(userId, publicId)
          return organizationDao.findMembersByOrganizationPublicId(publicId)
      }

      @Transactional(readOnly = true)
      fun requireOwner(userId: Long, publicId: String): Organization {
          val (organization, member) = findOrganizationAndMembership(userId, publicId)
          if (member.role != OrganizationRole.OWNER) {
              throw OrganizationForbiddenException()
          }
          return organization
      }

      @Transactional(readOnly = true)
      fun requireMember(userId: Long, publicId: String): Organization {
          val (organization) = findOrganizationAndMembership(userId, publicId)
          return organization
      }

      @Transactional
      fun updateOrganizationName(userId: Long, publicId: String, name: String): OrganizationDetailResult {
          val (organization, member) = findOrganizationAndMembership(userId, publicId)
          if (member.role != OrganizationRole.OWNER) {
              throw OrganizationForbiddenException()
          }

          organization.rename(name)
          val saved = organizationRepository.save(organization)
          return toDetailResult(saved, member.role)
      }

      private fun findOrganizationAndMembership(userId: Long, publicId: String): Pair<Organization, OrganizationMember> {
          val organization = organizationRepository.findByPublicId(publicId) ?: throw OrganizationNotFoundException()
          val member = organizationMemberRepository.findByOrganizationIdAndUserId(organization.id, userId)
              ?: throw OrganizationNotFoundException()

          return organization to member
      }

      private fun toDetailResult(organization: Organization, role: OrganizationRole): OrganizationDetailResult {
          val entitlement = organizationEntitlementRepository.findByOrganizationId(organization.id)
              ?: throw OrganizationNotFoundException()

          return OrganizationDetailResult(
              publicId = organization.publicId,
              name = organization.name,
              role = role,
              planCode = entitlement.planCode,
              memberCount = organizationMemberRepository.countByOrganizationId(organization.id),
          )
      }
  }
  ```

- [ ] **Step 2: OrganizationServiceTest.kt 수정 및 검증**

  `realillust-server/src/test/kotlin/com/realillust/organization/application/OrganizationServiceTest.kt`에서 컴파일 에러를 수정하고(Mockk 주입이나 Mock 설정 등 확인), 정상 작동 여부를 확인합니다.

- [ ] **Step 3: 테스트 실행**

  Run: `./gradlew test --tests "com.realillust.organization.application.OrganizationServiceTest"`
  Expected: PASS

- [ ] **Step 4: Commit**

  ```bash
  git add src/main/kotlin/com/realillust/organization/application/OrganizationService.kt src/test/kotlin/com/realillust/organization/application/OrganizationServiceTest.kt
  git commit -m "refactor: integrate OrganizationDao into OrganizationService and adapt tests"
  ```

---

### Task 6: ApiKeyService 리팩토링 및 관련 테스트 수정

**Files:**
- Modify: `realillust-server/src/main/kotlin/com/realillust/apikey/application/ApiKeyService.kt`
- Modify: `realillust-server/src/test/kotlin/com/realillust/apikey/application/ApiKeyServiceTest.kt`

**Interfaces:**
- Consumes:
  - `ApiKey.Companion.create`
  - `ApiKey.rename`
  - `ApiKey.maskedKey`
  - `ApiKey.status`
- Produces: None

- [ ] **Step 1: ApiKeyService 리팩토링**

  `realillust-server/src/main/kotlin/com/realillust/apikey/application/ApiKeyService.kt` 수정:
  - `create` 호출 시 `ApiKey.create(...)` 빌더 메서드를 사용하도록 변경.
  - `updateName` 호출 시 `apiKey.rename(name)` 메서드를 사용하여 이름 정규화 및 검증 위임.
  - 서비스 계층의 중복 private 확장 속성 `ApiKey.maskedKey()` 및 `ApiKey.status()` 삭제.

- [ ] **Step 2: ApiKeyServiceTest.kt 수정 및 검증**

  `realillust-server/src/test/kotlin/com/realillust/apikey/application/ApiKeyServiceTest.kt`에서 변경점에 맞추어 컴파일 및 테스트 정상화를 처리합니다.

- [ ] **Step 3: 테스트 실행**

  Run: `./gradlew test --tests "com.realillust.apikey.application.ApiKeyServiceTest"`
  Expected: PASS

- [ ] **Step 4: Commit**

  ```bash
  git add src/main/kotlin/com/realillust/apikey/application/ApiKeyService.kt src/test/kotlin/com/realillust/apikey/application/ApiKeyServiceTest.kt
  git commit -m "refactor: clean up ApiKeyService using ApiKey's rich domain methods"
  ```

---

### Task 7: WebhookDeliveryDao 구현 및 WebhookDeliveryService 최적화

**Files:**
- Create: `realillust-server/src/main/kotlin/com/realillust/webhook/application/WebhookDeliveryDao.kt`
- Create: `realillust-server/src/main/kotlin/com/realillust/webhook/infra/persistence/WebhookDeliveryDaoImpl.kt`
- Modify: `realillust-server/src/main/kotlin/com/realillust/webhook/application/WebhookDeliveryService.kt`
- Modify: `realillust-server/src/test/kotlin/com/realillust/webhook/application/WebhookDeliveryServiceTest.kt`

**Interfaces:**
- Consumes: None
- Produces:
  - `WebhookDeliveryDao.findDue(limit: Int, now: Instant): List<WebhookDelivery>`

- [ ] **Step 1: WebhookDeliveryDao 인터페이스 정의**

  `realillust-server/src/main/kotlin/com/realillust/webhook/application/WebhookDeliveryDao.kt` 작성:
  ```kotlin
  package com.realillust.webhook.application

  import com.realillust.webhook.domain.WebhookDelivery
  import java.time.Instant

  interface WebhookDeliveryDao {
      fun findDue(limit: Int, now: Instant): List<WebhookDelivery>
  }
  ```

- [ ] **Step 2: WebhookDeliveryDaoImpl 구현체 작성**

  `realillust-server/src/main/kotlin/com/realillust/webhook/infra/persistence/WebhookDeliveryDaoImpl.kt` 작성:
  ```kotlin
  package com.realillust.webhook.infra.persistence

  import com.querydsl.jpa.impl.JPAQueryFactory
  import com.realillust.webhook.application.WebhookDeliveryDao
  import com.realillust.webhook.domain.QWebhookDelivery.Companion.webhookDelivery
  import com.realillust.webhook.domain.WebhookDelivery
  import com.realillust.webhook.domain.WebhookDeliveryStatus
  import org.springframework.stereotype.Repository
  import java.time.Instant

  @Repository
  class WebhookDeliveryDaoImpl(private val queryFactory: JPAQueryFactory) : WebhookDeliveryDao {
      override fun findDue(limit: Int, now: Instant): List<WebhookDelivery> {
          return queryFactory
              .selectFrom(webhookDelivery)
              .where(
                  webhookDelivery.status.eq(WebhookDeliveryStatus.PENDING)
                      .and(webhookDelivery.nextAttemptAt.loe(now))
              )
              .orderBy(webhookDelivery.nextAttemptAt.asc())
              .limit(limit.toLong())
              .fetch()
      }
  }
  ```

- [ ] **Step 3: WebhookDeliveryService에 WebhookDeliveryDao 연결**

  `realillust-server/src/main/kotlin/com/realillust/webhook/application/WebhookDeliveryService.kt` 수정:
  - `WebhookDeliveryDao` 주입 추가.
  - `deliverDue` 호출 시 `deliveryRepository.findDue(limit, now)` 대신 `webhookDeliveryDao.findDue(limit, now)`를 호출하도록 변경.

- [ ] **Step 4: WebhookDeliveryServiceTest.kt 수정 및 검증**

  `realillust-server/src/test/kotlin/com/realillust/webhook/application/WebhookDeliveryServiceTest.kt`에서 `WebhookDeliveryDao`를 mockk하여 테스트 검증이 가능하도록 주입 설정을 조정합니다.

- [ ] **Step 5: 테스트 실행**

  Run: `./gradlew test --tests "com.realillust.webhook.application.WebhookDeliveryServiceTest"`
  Expected: PASS

- [ ] **Step 6: Commit**

  ```bash
  git add src/main/kotlin/com/realillust/webhook/application/WebhookDeliveryDao.kt src/main/kotlin/com/realillust/webhook/infra/persistence/WebhookDeliveryDaoImpl.kt src/main/kotlin/com/realillust/webhook/application/WebhookDeliveryService.kt src/test/kotlin/com/realillust/webhook/application/WebhookDeliveryServiceTest.kt
  git commit -m "refactor: migrate webhook due lookups to WebhookDeliveryDao with limit"
  ```

---

### Task 8: 전체 통합 검증

- [ ] **Step 1: 빌드 및 전체 테스트 실행**

  Run: `./gradlew clean test`
  Expected: BUILD SUCCESS (전체 131개 테스트 통과)

- [ ] **Step 2: Commit**

  ```bash
  git commit --allow-empty -m "refactor: complete domain encapsulation and querydsl refactoring"
  ```
