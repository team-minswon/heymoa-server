# Developer Console Query API Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build read-only developer console APIs with a shared Toss-style cursor pagination contract.

**Architecture:** Read models are implemented through application `Dao`/`QueryDao` interfaces and Querydsl `JPAQueryFactory` implementations. Controllers use user-session authentication under organization-scoped `/v1/organizations/{organizationPublicId}` paths, while the public developer API under `/v1/analyses` remains API-key authenticated. Cursor pagination is shared across analysis and webhook log-like lists, and no query API creates rows, mutates status, sends HTTP requests, or runs scheduler recovery logic.

**Tech Stack:** Kotlin, Spring Boot, Spring Security, Querydsl, `@QueryProjection`, PostgreSQL, RestAssured E2E tests, Kotest/MockK unit tests, Gradle Spotless.

---

## File Structure

Create shared pagination support:

- Create `src/main/kotlin/com/realillust/common/application/pagination/CursorPosition.kt`
- Create `src/main/kotlin/com/realillust/common/application/pagination/CursorPage.kt`
- Create `src/main/kotlin/com/realillust/common/application/pagination/CursorCodec.kt`
- Create `src/main/kotlin/com/realillust/common/application/pagination/CursorPaginationException.kt`
- Create `src/main/kotlin/com/realillust/common/presentation/api/dto/CursorPageResponse.kt`
- Create `src/main/kotlin/com/realillust/common/presentation/api/dto/CursorPageParams.kt`
- Create `src/test/kotlin/com/realillust/common/application/pagination/CursorCodecTest.kt`

Create analysis query APIs:

- Create `src/main/kotlin/com/realillust/analysis/application/AnalysisQueryDao.kt`
- Create `src/main/kotlin/com/realillust/analysis/application/GetAnalysesForOrganizationService.kt`
- Create `src/main/kotlin/com/realillust/analysis/application/GetUsageSummaryService.kt`
- Create `src/main/kotlin/com/realillust/analysis/application/dto/AnalysisListFilter.kt`
- Create `src/main/kotlin/com/realillust/analysis/application/dto/AnalysisListItemResult.kt`
- Create `src/main/kotlin/com/realillust/analysis/application/dto/UsageSummaryResult.kt`
- Create `src/main/kotlin/com/realillust/analysis/infra/persistence/AnalysisQueryDaoImpl.kt`
- Create `src/main/kotlin/com/realillust/analysis/presentation/api/OrganizationAnalysisV1Controller.kt`
- Create `src/main/kotlin/com/realillust/analysis/presentation/api/dto/AnalysisListItemResponse.kt`
- Create `src/main/kotlin/com/realillust/analysis/presentation/api/dto/GetAnalysesParams.kt`
- Create `src/main/kotlin/com/realillust/analysis/presentation/api/dto/UsageSummaryResponse.kt`
- Create `src/test/kotlin/com/realillust/analysis/infra/persistence/AnalysisQueryDaoTest.kt`
- Create `src/test/kotlin/com/realillust/analysis/presentation/OrganizationAnalysisE2eTest.kt`

Create webhook query APIs:

- Create `src/main/kotlin/com/realillust/webhook/application/WebhookQueryDao.kt`
- Create `src/main/kotlin/com/realillust/webhook/application/GetWebhookDeliveriesService.kt`
- Create `src/main/kotlin/com/realillust/webhook/application/GetWebhookAttemptsService.kt`
- Create `src/main/kotlin/com/realillust/webhook/application/dto/WebhookAttemptListItemResult.kt`
- Create `src/main/kotlin/com/realillust/webhook/application/dto/WebhookDeliveryFilter.kt`
- Create `src/main/kotlin/com/realillust/webhook/application/dto/WebhookDeliveryListItemResult.kt`
- Create `src/main/kotlin/com/realillust/webhook/infra/persistence/WebhookQueryDaoImpl.kt`
- Create `src/main/kotlin/com/realillust/webhook/presentation/api/WebhookDeliveryV1Controller.kt`
- Create `src/main/kotlin/com/realillust/webhook/presentation/api/dto/GetWebhookDeliveriesParams.kt`
- Create `src/main/kotlin/com/realillust/webhook/presentation/api/dto/WebhookAttemptListItemResponse.kt`
- Create `src/main/kotlin/com/realillust/webhook/presentation/api/dto/WebhookDeliveryListItemResponse.kt`
- Create `src/test/kotlin/com/realillust/webhook/infra/persistence/WebhookQueryDaoTest.kt`
- Create `src/test/kotlin/com/realillust/webhook/presentation/WebhookDeliveryQueryE2eTest.kt`

Modify existing webhook endpoint list filter:

- Modify `src/main/kotlin/com/realillust/webhook/application/GetWebhookEndpointsService.kt`
- Modify `src/main/kotlin/com/realillust/webhook/application/WebhookEndpointRepository.kt`
- Modify `src/main/kotlin/com/realillust/webhook/infra/persistence/WebhookEndpointJpaRepository.kt`
- Modify `src/main/kotlin/com/realillust/webhook/infra/persistence/WebhookEndpointRepositoryImpl.kt`
- Modify `src/main/kotlin/com/realillust/webhook/presentation/api/WebhookV1Controller.kt`
- Create `src/main/kotlin/com/realillust/webhook/presentation/api/dto/GetWebhookEndpointsParams.kt`
- Modify `src/test/kotlin/com/realillust/webhook/presentation/WebhookE2eTest.kt`

---

## Task 1: Shared Cursor Pagination Contract

**Files:**

- Create: `src/main/kotlin/com/realillust/common/application/pagination/CursorPosition.kt`
- Create: `src/main/kotlin/com/realillust/common/application/pagination/CursorPage.kt`
- Create: `src/main/kotlin/com/realillust/common/application/pagination/CursorCodec.kt`
- Create: `src/main/kotlin/com/realillust/common/application/pagination/CursorPaginationException.kt`
- Create: `src/main/kotlin/com/realillust/common/presentation/api/dto/CursorPageResponse.kt`
- Create: `src/main/kotlin/com/realillust/common/presentation/api/dto/CursorPageParams.kt`
- Test: `src/test/kotlin/com/realillust/common/application/pagination/CursorCodecTest.kt`

- [ ] **Step 1: Write the failing cursor codec test**

Create `src/test/kotlin/com/realillust/common/application/pagination/CursorCodecTest.kt`:

```kotlin
package com.realillust.common.application.pagination

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import tools.jackson.databind.ObjectMapper
import java.time.Instant

class CursorCodecTest : DescribeSpec({
    describe("CursorCodec") {
        val codec = CursorCodec(ObjectMapper())

        it("createdAt과 id를 opaque cursor로 변환하고 다시 복원한다") {
            val position = CursorPosition(
                createdAt = Instant.parse("2026-07-02T12:30:45.123456Z"),
                id = 12345L,
            )

            val encoded = codec.encode(position)
            val decoded = codec.decode(encoded)

            decoded shouldBe position
        }

        it("파싱할 수 없는 cursor는 예외를 던진다") {
            shouldThrow<InvalidCursorException> {
                codec.decode("not-a-valid-cursor")
            }
        }
    }
})
```

- [ ] **Step 2: Run the focused test and verify it fails**

Run:

```bash
rtk ./gradlew test --tests com.realillust.common.application.pagination.CursorCodecTest
```

Expected: FAIL because `CursorCodec`, `CursorPosition`, and `InvalidCursorException` do not exist.

- [ ] **Step 3: Add the shared cursor application types**

Create `src/main/kotlin/com/realillust/common/application/pagination/CursorPosition.kt`:

```kotlin
package com.realillust.common.application.pagination

import java.time.Instant

data class CursorPosition(
    val createdAt: Instant,
    val id: Long,
)
```

Create `src/main/kotlin/com/realillust/common/application/pagination/CursorPage.kt`:

```kotlin
package com.realillust.common.application.pagination

data class CursorPage<T>(
    val items: List<T>,
    val hasMore: Boolean,
    val nextCursor: String?,
) {
    val size: Int get() = items.size

    companion object {
        fun <T> from(
            fetchedItems: List<T>,
            limit: Int,
            cursorFor: (T) -> CursorPosition,
            cursorCodec: CursorCodec,
        ): CursorPage<T> {
            val hasMore = fetchedItems.size > limit
            val pageItems = if (hasMore) fetchedItems.take(limit) else fetchedItems
            val nextCursor = if (hasMore && pageItems.isNotEmpty()) {
                cursorCodec.encode(cursorFor(pageItems.last()))
            } else {
                null
            }

            return CursorPage(
                items = pageItems,
                hasMore = hasMore,
                nextCursor = nextCursor,
            )
        }
    }
}
```

Create `src/main/kotlin/com/realillust/common/application/pagination/CursorPaginationException.kt`:

```kotlin
package com.realillust.common.application.pagination

import com.realillust.common.domain.BaseException

class InvalidCursorException(message: String = "커서가 올바르지 않습니다.") : BaseException(message)

class InvalidCursorLimitException(message: String = "조회 limit이 올바르지 않습니다.") : BaseException(message)
```

Create `src/main/kotlin/com/realillust/common/application/pagination/CursorCodec.kt`:

```kotlin
package com.realillust.common.application.pagination

import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper
import java.time.Instant
import java.util.Base64

@Component
class CursorCodec(private val objectMapper: ObjectMapper) {
    fun encode(position: CursorPosition): String {
        val node = objectMapper.createObjectNode().apply {
            put("createdAt", position.createdAt.toString())
            put("id", position.id)
        }
        val bytes = objectMapper.writeValueAsBytes(node)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun decode(cursor: String): CursorPosition = try {
        val json = String(Base64.getUrlDecoder().decode(cursor), Charsets.UTF_8)
        val node = objectMapper.readTree(json)
        CursorPosition(
            createdAt = Instant.parse(node.get("createdAt").asString()),
            id = node.get("id").asLong(),
        )
    } catch (e: Exception) {
        throw InvalidCursorException()
    }
}
```

- [ ] **Step 4: Add the shared presentation DTOs**

Create `src/main/kotlin/com/realillust/common/presentation/api/dto/CursorPageResponse.kt`:

```kotlin
package com.realillust.common.presentation.api.dto

import com.realillust.common.application.pagination.CursorPage

data class CursorPageResponse<T>(
    val items: List<T>,
    val hasMore: Boolean,
    val size: Int,
    val nextCursor: String?,
) {
    companion object {
        fun <T> from(page: CursorPage<T>): CursorPageResponse<T> = CursorPageResponse(
            items = page.items,
            hasMore = page.hasMore,
            size = page.size,
            nextCursor = page.nextCursor,
        )
    }
}
```

Create `src/main/kotlin/com/realillust/common/presentation/api/dto/CursorPageParams.kt`:

```kotlin
package com.realillust.common.presentation.api.dto

import com.realillust.common.application.pagination.InvalidCursorLimitException

data class CursorPageParams(
    val limit: Int = DEFAULT_LIMIT,
    val startingAfter: String? = null,
) {
    fun validatedLimit(): Int {
        if (limit !in MIN_LIMIT..MAX_LIMIT) {
            throw InvalidCursorLimitException()
        }
        return limit
    }

    companion object {
        const val MIN_LIMIT = 1
        const val DEFAULT_LIMIT = 50
        const val MAX_LIMIT = 100
    }
}
```

- [ ] **Step 5: Run the focused test and verify it passes**

Run:

```bash
rtk ./gradlew test --tests com.realillust.common.application.pagination.CursorCodecTest
```

Expected: PASS.

- [ ] **Step 6: Commit shared cursor pagination**

Run:

```bash
rtk git add src/main/kotlin/com/realillust/common/application/pagination src/main/kotlin/com/realillust/common/presentation/api/dto src/test/kotlin/com/realillust/common/application/pagination/CursorCodecTest.kt
rtk git commit -m "feat: add cursor pagination contract"
```

---

## Task 2: Analysis List Query API

**Files:**

- Create: `src/main/kotlin/com/realillust/analysis/application/AnalysisQueryDao.kt`
- Create: `src/main/kotlin/com/realillust/analysis/application/GetAnalysesForOrganizationService.kt`
- Create: `src/main/kotlin/com/realillust/analysis/application/dto/AnalysisListFilter.kt`
- Create: `src/main/kotlin/com/realillust/analysis/application/dto/AnalysisListItemResult.kt`
- Create: `src/main/kotlin/com/realillust/analysis/infra/persistence/AnalysisQueryDaoImpl.kt`
- Create: `src/main/kotlin/com/realillust/analysis/presentation/api/OrganizationAnalysisV1Controller.kt`
- Create: `src/main/kotlin/com/realillust/analysis/presentation/api/dto/AnalysisListItemResponse.kt`
- Create: `src/main/kotlin/com/realillust/analysis/presentation/api/dto/GetAnalysesParams.kt`
- Test: `src/test/kotlin/com/realillust/analysis/infra/persistence/AnalysisQueryDaoTest.kt`
- Test: `src/test/kotlin/com/realillust/analysis/presentation/OrganizationAnalysisE2eTest.kt`

- [ ] **Step 1: Write the failing DAO integration test**

Create `src/test/kotlin/com/realillust/analysis/infra/persistence/AnalysisQueryDaoTest.kt`:

```kotlin
package com.realillust.analysis.infra.persistence

import com.realillust.analysis.application.AnalysisQueryDao
import com.realillust.analysis.application.dto.AnalysisListFilter
import com.realillust.analysis.domain.Analysis
import com.realillust.analysis.domain.AnalysisSource
import com.realillust.analysis.domain.AnalysisStatus
import com.realillust.apikey.application.ApiKeyRepository
import com.realillust.apikey.domain.ApiKey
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
import java.time.Instant
import java.util.UUID

class AnalysisQueryDaoTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val analysisJpaRepository: AnalysisJpaRepository,
    private val analysisQueryDao: AnalysisQueryDao,
) : AbstractIntegrationTest() {

    @Test
    fun `분석 목록은 최신순으로 limit보다 하나 더 조회한다`() {
        val owner = createUser("analysis-query-owner@example.com")
        val organization = createOrganization(owner, "org_analysisquery")
        val apiKey = createApiKey(organization.id, owner.id, "key_analysisquery")
        val first = createAnalysis(organization.id, apiKey.id, AnalysisStatus.RECEIVED)
        val second = createAnalysis(organization.id, apiKey.id, AnalysisStatus.SUCCEEDED)
        val third = createAnalysis(organization.id, apiKey.id, AnalysisStatus.FAILED)

        val items = analysisQueryDao.findAnalysisListItems(
            organizationId = organization.id,
            filter = AnalysisListFilter(),
            cursor = null,
            limitPlusOne = 3,
        )

        assertThat(items).extracting("analysisId")
            .containsExactly(third.publicId, second.publicId, first.publicId)
    }

    @Test
    fun `분석 목록은 상태와 API 키로 필터링한다`() {
        val owner = createUser("analysis-query-filter@example.com")
        val organization = createOrganization(owner, "org_analysisqueryfilter")
        val targetKey = createApiKey(organization.id, owner.id, "key_analysisquerytarget")
        val otherKey = createApiKey(organization.id, owner.id, "key_analysisqueryother")
        val target = createAnalysis(organization.id, targetKey.id, AnalysisStatus.SUCCEEDED)
        createAnalysis(organization.id, targetKey.id, AnalysisStatus.FAILED)
        createAnalysis(organization.id, otherKey.id, AnalysisStatus.SUCCEEDED)

        val items = analysisQueryDao.findAnalysisListItems(
            organizationId = organization.id,
            filter = AnalysisListFilter(status = AnalysisStatus.SUCCEEDED, apiKeyId = targetKey.id),
            cursor = null,
            limitPlusOne = 10,
        )

        assertThat(items).extracting("analysisId").containsExactly(target.publicId)
    }

    private fun createUser(email: String): User = userRepository.save(
        User(name = "Analysis Query User", email = email, emailVerified = true, image = null),
    )

    private fun createOrganization(user: User, publicId: String): Organization {
        val organization = organizationRepository.save(Organization(publicId = publicId, name = "$publicId org"))
        organizationMemberRepository.save(
            OrganizationMember(organizationId = organization.id, userId = user.id, role = OrganizationRole.OWNER),
        )
        organizationEntitlementRepository.save(
            OrganizationEntitlement(organizationId = organization.id, planCode = PlanCode.FREE),
        )
        return organization
    }

    private fun createApiKey(organizationId: Long, userId: Long, keyId: String): ApiKey = apiKeyRepository.save(
        ApiKey(
            keyId = keyId,
            organizationId = organizationId,
            name = keyId,
            secretKeyHash = "$keyId-hash",
            secretSuffix = "1234",
            createdByUserId = userId,
        ),
    )

    private fun createAnalysis(organizationId: Long, apiKeyId: Long, status: AnalysisStatus): Analysis =
        analysisJpaRepository.save(
            Analysis(
                publicId = UUID.randomUUID(),
                organizationId = organizationId,
                apiKeyId = apiKeyId,
                source = AnalysisSource.API,
                status = status,
                requestPayload = ObjectMapper().readTree("""{"input":{"kind":"test","at":"${Instant.now()}"}}"""),
            ),
        )
}
```

- [ ] **Step 2: Run the DAO test and verify it fails**

Run:

```bash
rtk ./gradlew test --tests com.realillust.analysis.infra.persistence.AnalysisQueryDaoTest
```

Expected: FAIL because `AnalysisQueryDao`, `AnalysisListFilter`, and generated Q DTO do not exist.

- [ ] **Step 3: Add analysis list DTOs and DAO interface**

Create `src/main/kotlin/com/realillust/analysis/application/dto/AnalysisListFilter.kt`:

```kotlin
package com.realillust.analysis.application.dto

import com.realillust.analysis.domain.AnalysisStatus
import java.time.Instant

data class AnalysisListFilter(
    val status: AnalysisStatus? = null,
    val apiKeyId: Long? = null,
    val createdFrom: Instant? = null,
    val createdTo: Instant? = null,
)
```

Create `src/main/kotlin/com/realillust/analysis/application/dto/AnalysisListItemResult.kt`:

```kotlin
package com.realillust.analysis.application.dto

import com.querydsl.core.annotations.QueryProjection
import com.realillust.analysis.domain.AnalysisSource
import com.realillust.analysis.domain.AnalysisStatus
import java.time.Instant
import java.util.UUID

data class AnalysisListItemResult @QueryProjection constructor(
    val cursorId: Long,
    val analysisId: UUID,
    val status: AnalysisStatus,
    val source: AnalysisSource,
    val apiKeyId: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
)
```

Create `src/main/kotlin/com/realillust/analysis/application/AnalysisQueryDao.kt`:

```kotlin
package com.realillust.analysis.application

import com.realillust.analysis.application.dto.AnalysisListFilter
import com.realillust.analysis.application.dto.AnalysisListItemResult
import com.realillust.common.application.pagination.CursorPosition

interface AnalysisQueryDao {
    fun findAnalysisListItems(
        organizationId: Long,
        filter: AnalysisListFilter,
        cursor: CursorPosition?,
        limitPlusOne: Int,
    ): List<AnalysisListItemResult>
}
```

- [ ] **Step 4: Implement Querydsl DAO with `@QueryProjection`**

Create `src/main/kotlin/com/realillust/analysis/infra/persistence/AnalysisQueryDaoImpl.kt`:

```kotlin
package com.realillust.analysis.infra.persistence

import com.querydsl.core.BooleanBuilder
import com.querydsl.jpa.impl.JPAQueryFactory
import com.realillust.analysis.application.AnalysisQueryDao
import com.realillust.analysis.application.dto.AnalysisListFilter
import com.realillust.analysis.application.dto.AnalysisListItemResult
import com.realillust.analysis.application.dto.QAnalysisListItemResult
import com.realillust.analysis.domain.QAnalysis.Companion.analysis
import com.realillust.common.application.pagination.CursorPosition
import org.springframework.stereotype.Repository

@Repository
class AnalysisQueryDaoImpl(private val queryFactory: JPAQueryFactory) : AnalysisQueryDao {
    override fun findAnalysisListItems(
        organizationId: Long,
        filter: AnalysisListFilter,
        cursor: CursorPosition?,
        limitPlusOne: Int,
    ): List<AnalysisListItemResult> {
        val where = BooleanBuilder()
            .and(analysis.organizationId.eq(organizationId))

        filter.status?.let { where.and(analysis.status.eq(it)) }
        filter.apiKeyId?.let { where.and(analysis.apiKeyId.eq(it)) }
        filter.createdFrom?.let { where.and(analysis.createdAt.goe(it)) }
        filter.createdTo?.let { where.and(analysis.createdAt.loe(it)) }
        cursor?.let {
            where.and(
                analysis.createdAt.lt(it.createdAt)
                    .or(analysis.createdAt.eq(it.createdAt).and(analysis.id.lt(it.id))),
            )
        }

        return queryFactory
            .select(
                QAnalysisListItemResult(
                    analysis.id,
                    analysis.publicId,
                    analysis.status,
                    analysis.source,
                    analysis.apiKeyId,
                    analysis.createdAt,
                    analysis.updatedAt,
                ),
            )
            .from(analysis)
            .where(where)
            .orderBy(analysis.createdAt.desc(), analysis.id.desc())
            .limit(limitPlusOne.toLong())
            .fetch()
    }
}
```

- [ ] **Step 5: Run KSP compile and DAO test**

Run:

```bash
rtk ./gradlew kspKotlin test --tests com.realillust.analysis.infra.persistence.AnalysisQueryDaoTest
```

Expected: PASS and generated `QAnalysisListItemResult` exists under `build/generated/ksp/main/kotlin`.

- [ ] **Step 6: Add service, params, response DTO, and controller**

Create `src/main/kotlin/com/realillust/analysis/application/GetAnalysesForOrganizationService.kt`:

```kotlin
package com.realillust.analysis.application

import com.realillust.analysis.application.dto.AnalysisListFilter
import com.realillust.analysis.application.dto.AnalysisListItemResult
import com.realillust.common.application.pagination.CursorCodec
import com.realillust.common.application.pagination.CursorPage
import com.realillust.common.application.pagination.CursorPosition
import com.realillust.organization.application.OrganizationAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetAnalysesForOrganizationService(
    private val organizationAccessHandler: OrganizationAccessHandler,
    private val analysisQueryDao: AnalysisQueryDao,
    private val cursorCodec: CursorCodec,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        userId: Long,
        organizationPublicId: String,
        filter: AnalysisListFilter,
        limit: Int,
        startingAfter: String?,
    ): CursorPage<AnalysisListItemResult> {
        val organization = organizationAccessHandler.requireMember(
            userId = userId,
            organizationPublicId = organizationPublicId,
        )
        val cursor = startingAfter?.let(cursorCodec::decode)
        val items = analysisQueryDao.findAnalysisListItems(
            organizationId = organization.id,
            filter = filter,
            cursor = cursor,
            limitPlusOne = limit + 1,
        )

        return CursorPage.from(
            fetchedItems = items,
            limit = limit,
            cursorFor = { CursorPosition(createdAt = it.createdAt, id = it.cursorId) },
            cursorCodec = cursorCodec,
        )
    }
}
```

Create `src/main/kotlin/com/realillust/analysis/presentation/api/dto/GetAnalysesParams.kt`:

```kotlin
package com.realillust.analysis.presentation.api.dto

import com.realillust.analysis.application.dto.AnalysisListFilter
import com.realillust.analysis.domain.AnalysisStatus
import com.realillust.common.presentation.api.dto.CursorPageParams
import java.time.Instant

data class GetAnalysesParams(
    val limit: Int = CursorPageParams.DEFAULT_LIMIT,
    val startingAfter: String? = null,
    val status: String? = null,
    val apiKeyId: Long? = null,
    val createdFrom: Instant? = null,
    val createdTo: Instant? = null,
) {
    fun cursorParams(): CursorPageParams = CursorPageParams(limit = limit, startingAfter = startingAfter)

    fun toFilter(): AnalysisListFilter = AnalysisListFilter(
        status = status?.uppercase()?.let(AnalysisStatus::valueOf),
        apiKeyId = apiKeyId,
        createdFrom = createdFrom,
        createdTo = createdTo,
    )
}
```

Create `src/main/kotlin/com/realillust/analysis/presentation/api/dto/AnalysisListItemResponse.kt`:

```kotlin
package com.realillust.analysis.presentation.api.dto

import com.realillust.analysis.application.dto.AnalysisListItemResult
import java.time.Instant

data class AnalysisListItemResponse(
    val analysisId: String,
    val status: String,
    val source: String,
    val apiKeyId: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
)

fun AnalysisListItemResult.toResponse(): AnalysisListItemResponse = AnalysisListItemResponse(
    analysisId = analysisId.toString(),
    status = status.name,
    source = source.name,
    apiKeyId = apiKeyId,
    createdAt = createdAt,
    updatedAt = updatedAt,
)
```

Create `src/main/kotlin/com/realillust/analysis/presentation/api/OrganizationAnalysisV1Controller.kt`:

```kotlin
package com.realillust.analysis.presentation.api

import com.realillust.analysis.application.GetAnalysesForOrganizationService
import com.realillust.analysis.presentation.api.dto.AnalysisListItemResponse
import com.realillust.analysis.presentation.api.dto.GetAnalysesParams
import com.realillust.analysis.presentation.api.dto.toResponse
import com.realillust.common.presentation.api.dto.CursorPageResponse
import com.realillust.common.presentation.api.response.AppResponse
import com.realillust.common.presentation.api.security.UserPrincipal
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/v1/organizations/{organizationPublicId}/analyses")
class OrganizationAnalysisV1Controller(
    private val getAnalysesForOrganizationService: GetAnalysesForOrganizationService,
) {
    @GetMapping
    fun getAnalyses(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable organizationPublicId: String,
        @ModelAttribute params: GetAnalysesParams,
    ): ResponseEntity<AppResponse<CursorPageResponse<AnalysisListItemResponse>>> {
        val cursorParams = params.cursorParams()
        val result = getAnalysesForOrganizationService(
            userId = principal.userId,
            organizationPublicId = organizationPublicId,
            filter = params.toFilter(),
            limit = cursorParams.validatedLimit(),
            startingAfter = cursorParams.startingAfter,
        )
        val response = CursorPageResponse(
            items = result.items.map { it.toResponse() },
            hasMore = result.hasMore,
            size = result.size,
            nextCursor = result.nextCursor,
        )

        return ResponseEntity.ok(AppResponse.success(response))
    }
}
```

- [ ] **Step 7: Write the failing E2E test for user-session analysis list**

Create `src/test/kotlin/com/realillust/analysis/presentation/OrganizationAnalysisE2eTest.kt` with one full E2E test:

```kotlin
package com.realillust.analysis.presentation

import com.realillust.analysis.application.AnalysisRepository
import com.realillust.analysis.domain.Analysis
import com.realillust.analysis.domain.AnalysisSource
import com.realillust.analysis.domain.AnalysisStatus
import com.realillust.apikey.application.ApiKeyRepository
import com.realillust.apikey.domain.ApiKey
import com.realillust.auth.application.AuthProperties
import com.realillust.auth.application.TokenProvider
import com.realillust.onboarding.application.OnboardingProfileRepository
import com.realillust.onboarding.domain.OnboardingProfile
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
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.hasSize
import org.hamcrest.Matchers.notNullValue
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus
import tools.jackson.databind.ObjectMapper
import java.time.Instant
import java.util.UUID

class OrganizationAnalysisE2eTest(
    private val userRepository: UserRepository,
    private val onboardingProfileRepository: OnboardingProfileRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val analysisRepository: AnalysisRepository,
    private val tokenProvider: TokenProvider,
    private val authProperties: AuthProperties,
) : AbstractE2eTest() {

    @Test
    fun `조직 멤버는 분석 목록을 cursor 형식으로 조회한다`() {
        val owner = createUser("org-analysis-list@example.com")
        val organization = createOrganization(owner, "org_analysislist")
        val apiKey = createApiKey(organization.id, owner.id, "key_organalysislist")
        createAnalysis(organization.id, apiKey.id, AnalysisStatus.RECEIVED)
        createAnalysis(organization.id, apiKey.id, AnalysisStatus.SUCCEEDED)

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, tokenProvider.issueAccessToken(owner.id).token)
            .queryParam("limit", 1)
            .get("/v1/organizations/org_analysislist/analyses")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("success", equalTo(true))
            .body("data.items", hasSize<Int>(1))
            .body("data.hasMore", equalTo(true))
            .body("data.size", equalTo(1))
            .body("data.nextCursor", notNullValue())
    }

    private fun createUser(email: String): User {
        val user = userRepository.save(User(name = "Organization Analysis User", email = email, emailVerified = true, image = null))
        onboardingProfileRepository.save(
            OnboardingProfile(
                userId = user.id,
                acquisitionSource = "검색",
                userType = "개발자",
                primaryUseCase = "API 연동",
                completedAt = Instant.now(),
            ),
        )
        return user
    }

    private fun createOrganization(user: User, publicId: String): Organization {
        val organization = organizationRepository.save(Organization(publicId = publicId, name = "$publicId org"))
        organizationMemberRepository.save(OrganizationMember(organizationId = organization.id, userId = user.id, role = OrganizationRole.OWNER))
        organizationEntitlementRepository.save(OrganizationEntitlement(organizationId = organization.id, planCode = PlanCode.FREE))
        return organization
    }

    private fun createApiKey(organizationId: Long, userId: Long, keyId: String): ApiKey = apiKeyRepository.save(
        ApiKey(
            keyId = keyId,
            organizationId = organizationId,
            name = keyId,
            secretKeyHash = "$keyId-hash",
            secretSuffix = "1234",
            createdByUserId = userId,
        ),
    )

    private fun createAnalysis(organizationId: Long, apiKeyId: Long, status: AnalysisStatus): Analysis =
        analysisRepository.save(
            Analysis(
                publicId = UUID.randomUUID(),
                organizationId = organizationId,
                apiKeyId = apiKeyId,
                source = AnalysisSource.API,
                status = status,
                requestPayload = ObjectMapper().readTree("""{"input":{"kind":"test"}}"""),
            ),
        )
}
```

- [ ] **Step 8: Run analysis query tests**

Run:

```bash
rtk ./gradlew test --tests com.realillust.analysis.infra.persistence.AnalysisQueryDaoTest --tests com.realillust.analysis.presentation.OrganizationAnalysisE2eTest
```

Expected: PASS.

- [ ] **Step 9: Commit analysis list query API**

Run:

```bash
rtk git add src/main/kotlin/com/realillust/analysis src/test/kotlin/com/realillust/analysis
rtk git commit -m "feat: add organization analysis list query API"
```

---

## Task 3: Usage Summary Query API Without Side Effects

**Files:**

- Modify: `src/main/kotlin/com/realillust/analysis/application/AnalysisQueryDao.kt`
- Create: `src/main/kotlin/com/realillust/analysis/application/GetUsageSummaryService.kt`
- Create: `src/main/kotlin/com/realillust/analysis/application/dto/UsageSummaryResult.kt`
- Modify: `src/main/kotlin/com/realillust/analysis/infra/persistence/AnalysisQueryDaoImpl.kt`
- Create: `src/main/kotlin/com/realillust/analysis/presentation/api/OrganizationUsageV1Controller.kt`
- Create: `src/main/kotlin/com/realillust/analysis/presentation/api/dto/UsageSummaryResponse.kt`
- Test: `src/test/kotlin/com/realillust/analysis/presentation/OrganizationUsageE2eTest.kt`

- [ ] **Step 1: Write the failing E2E tests**

Create `src/test/kotlin/com/realillust/analysis/presentation/OrganizationUsageE2eTest.kt`:

```kotlin
package com.realillust.analysis.presentation

import com.realillust.analysis.application.UsagePeriodRepository
import com.realillust.analysis.domain.UsagePeriod
import com.realillust.auth.application.AuthProperties
import com.realillust.auth.application.TokenProvider
import com.realillust.onboarding.application.OnboardingProfileRepository
import com.realillust.onboarding.domain.OnboardingProfile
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
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset

class OrganizationUsageE2eTest(
    private val userRepository: UserRepository,
    private val onboardingProfileRepository: OnboardingProfileRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val usagePeriodRepository: UsagePeriodRepository,
    private val tokenProvider: TokenProvider,
    private val authProperties: AuthProperties,
    private val clock: Clock,
) : AbstractE2eTest() {

    @Test
    fun `사용량 row가 없어도 조회 중 row를 생성하지 않고 0 사용량을 반환한다`() {
        val owner = createUser("usage-empty@example.com")
        val organization = createOrganization(owner, "org_usageempty")

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, tokenProvider.issueAccessToken(owner.id).token)
            .get("/v1/organizations/org_usageempty/usage/current")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("success", equalTo(true))
            .body("data.limitCount", equalTo(100))
            .body("data.usedCount", equalTo(0))
            .body("data.reservedCount", equalTo(0))
            .body("data.remainingCount", equalTo(100))

        val saved = usagePeriodRepository.findByOrganizationIdAndPeriod(
            organizationId = organization.id,
            periodStart = currentPeriodStart(),
            periodEnd = currentPeriodEnd(),
        )
        assertThat(saved).isNull()
    }

    @Test
    fun `현재 월 사용량 요약을 조회한다`() {
        val owner = createUser("usage-current@example.com")
        val organization = createOrganization(owner, "org_usagecurrent")
        usagePeriodRepository.save(
            UsagePeriod(
                organizationId = organization.id,
                periodStart = currentPeriodStart(),
                periodEnd = currentPeriodEnd(),
                limitCount = 100,
                usedCount = 10,
                reservedCount = 2,
            ),
        )

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, tokenProvider.issueAccessToken(owner.id).token)
            .get("/v1/organizations/org_usagecurrent/usage/current")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("data.limitCount", equalTo(100))
            .body("data.usedCount", equalTo(10))
            .body("data.reservedCount", equalTo(2))
            .body("data.remainingCount", equalTo(88))
    }

    private fun createUser(email: String): User {
        val user = userRepository.save(User(name = "Usage User", email = email, emailVerified = true, image = null))
        onboardingProfileRepository.save(
            OnboardingProfile(
                userId = user.id,
                acquisitionSource = "검색",
                userType = "개발자",
                primaryUseCase = "API 연동",
                completedAt = Instant.now(),
            ),
        )
        return user
    }

    private fun createOrganization(user: User, publicId: String): Organization {
        val organization = organizationRepository.save(Organization(publicId = publicId, name = "$publicId org"))
        organizationMemberRepository.save(OrganizationMember(organizationId = organization.id, userId = user.id, role = OrganizationRole.OWNER))
        organizationEntitlementRepository.save(OrganizationEntitlement(organizationId = organization.id, planCode = PlanCode.FREE))
        return organization
    }

    private fun currentPeriodStart(): Instant = YearMonth.now(clock).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC)

    private fun currentPeriodEnd(): Instant =
        YearMonth.now(clock).plusMonths(1).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC)
}
```

- [ ] **Step 2: Run usage E2E and verify it fails**

Run:

```bash
rtk ./gradlew test --tests com.realillust.analysis.presentation.OrganizationUsageE2eTest
```

Expected: FAIL because `/usage/current` endpoint does not exist.

- [ ] **Step 3: Add usage summary result and DAO method**

Create `src/main/kotlin/com/realillust/analysis/application/dto/UsageSummaryResult.kt`:

```kotlin
package com.realillust.analysis.application.dto

import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class UsageSummaryResult @QueryProjection constructor(
    val periodStart: Instant,
    val periodEnd: Instant,
    val limitCount: Int,
    val usedCount: Int,
    val reservedCount: Int,
) {
    val remainingCount: Int get() = (limitCount - usedCount - reservedCount).coerceAtLeast(0)
}
```

Modify `src/main/kotlin/com/realillust/analysis/application/AnalysisQueryDao.kt`:

```kotlin
fun findUsageSummary(
    organizationId: Long,
    periodStart: Instant,
    periodEnd: Instant,
): UsageSummaryResult?
```

Add imports:

```kotlin
import com.realillust.analysis.application.dto.UsageSummaryResult
import java.time.Instant
```

Modify `src/main/kotlin/com/realillust/analysis/infra/persistence/AnalysisQueryDaoImpl.kt` by adding:

```kotlin
import com.realillust.analysis.application.dto.QUsageSummaryResult
import com.realillust.analysis.domain.QUsagePeriod.Companion.usagePeriod
```

Add method:

```kotlin
override fun findUsageSummary(
    organizationId: Long,
    periodStart: Instant,
    periodEnd: Instant,
): UsageSummaryResult? = queryFactory
    .select(
        QUsageSummaryResult(
            usagePeriod.periodStart,
            usagePeriod.periodEnd,
            usagePeriod.limitCount,
            usagePeriod.usedCount,
            usagePeriod.reservedCount,
        ),
    )
    .from(usagePeriod)
    .where(
        usagePeriod.organizationId.eq(organizationId),
        usagePeriod.periodStart.eq(periodStart),
        usagePeriod.periodEnd.eq(periodEnd),
    )
    .fetchOne()
```

- [ ] **Step 4: Add usage service and response**

Create `src/main/kotlin/com/realillust/analysis/application/GetUsageSummaryService.kt`:

```kotlin
package com.realillust.analysis.application

import com.realillust.analysis.application.dto.UsageSummaryResult
import com.realillust.organization.application.OrganizationAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset

@Service
class GetUsageSummaryService(
    private val organizationAccessHandler: OrganizationAccessHandler,
    private val analysisQueryDao: AnalysisQueryDao,
    private val quotaProperties: AnalysisQuotaProperties,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: Long, organizationPublicId: String): UsageSummaryResult {
        val organization = organizationAccessHandler.requireMember(
            userId = userId,
            organizationPublicId = organizationPublicId,
        )
        val periodStart = currentPeriodStart()
        val periodEnd = currentPeriodEnd()

        return analysisQueryDao.findUsageSummary(
            organizationId = organization.id,
            periodStart = periodStart,
            periodEnd = periodEnd,
        ) ?: UsageSummaryResult(
            periodStart = periodStart,
            periodEnd = periodEnd,
            limitCount = quotaProperties.freeMonthlyLimit,
            usedCount = 0,
            reservedCount = 0,
        )
    }

    private fun currentPeriodStart(): Instant = YearMonth.now(clock).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC)

    private fun currentPeriodEnd(): Instant =
        YearMonth.now(clock).plusMonths(1).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC)
}
```

Create `src/main/kotlin/com/realillust/analysis/presentation/api/dto/UsageSummaryResponse.kt`:

```kotlin
package com.realillust.analysis.presentation.api.dto

import com.realillust.analysis.application.dto.UsageSummaryResult
import java.time.Instant

data class UsageSummaryResponse(
    val periodStart: Instant,
    val periodEnd: Instant,
    val limitCount: Int,
    val usedCount: Int,
    val reservedCount: Int,
    val remainingCount: Int,
)

fun UsageSummaryResult.toResponse(): UsageSummaryResponse = UsageSummaryResponse(
    periodStart = periodStart,
    periodEnd = periodEnd,
    limitCount = limitCount,
    usedCount = usedCount,
    reservedCount = reservedCount,
    remainingCount = remainingCount,
)
```

Create `src/main/kotlin/com/realillust/analysis/presentation/api/OrganizationUsageV1Controller.kt`:

```kotlin
package com.realillust.analysis.presentation.api

import com.realillust.analysis.application.GetUsageSummaryService
import com.realillust.analysis.presentation.api.dto.UsageSummaryResponse
import com.realillust.analysis.presentation.api.dto.toResponse
import com.realillust.common.presentation.api.response.AppResponse
import com.realillust.common.presentation.api.security.UserPrincipal
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/v1/organizations/{organizationPublicId}/usage")
class OrganizationUsageV1Controller(
    private val getUsageSummaryService: GetUsageSummaryService,
) {
    @GetMapping("/current")
    fun getCurrentUsage(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable organizationPublicId: String,
    ): ResponseEntity<AppResponse<UsageSummaryResponse>> {
        val result = getUsageSummaryService(
            userId = principal.userId,
            organizationPublicId = organizationPublicId,
        )
        val response = result.toResponse()

        return ResponseEntity.ok(AppResponse.success(response))
    }
}
```

- [ ] **Step 5: Run usage E2E**

Run:

```bash
rtk ./gradlew test --tests com.realillust.analysis.presentation.OrganizationUsageE2eTest
```

Expected: PASS.

- [ ] **Step 6: Commit usage summary query API**

Run:

```bash
rtk git add src/main/kotlin/com/realillust/analysis src/test/kotlin/com/realillust/analysis/presentation/OrganizationUsageE2eTest.kt
rtk git commit -m "feat: add organization usage summary query API"
```

---

## Task 4: Webhook Delivery And Attempt Query APIs

**Files:**

- Create: `src/main/kotlin/com/realillust/webhook/application/WebhookQueryDao.kt`
- Create: `src/main/kotlin/com/realillust/webhook/application/GetWebhookDeliveriesService.kt`
- Create: `src/main/kotlin/com/realillust/webhook/application/GetWebhookAttemptsService.kt`
- Create: `src/main/kotlin/com/realillust/webhook/application/dto/WebhookAttemptListItemResult.kt`
- Create: `src/main/kotlin/com/realillust/webhook/application/dto/WebhookDeliveryFilter.kt`
- Create: `src/main/kotlin/com/realillust/webhook/application/dto/WebhookDeliveryListItemResult.kt`
- Create: `src/main/kotlin/com/realillust/webhook/infra/persistence/WebhookQueryDaoImpl.kt`
- Create: `src/main/kotlin/com/realillust/webhook/presentation/api/WebhookDeliveryV1Controller.kt`
- Create: `src/main/kotlin/com/realillust/webhook/presentation/api/dto/GetWebhookDeliveriesParams.kt`
- Create: `src/main/kotlin/com/realillust/webhook/presentation/api/dto/WebhookAttemptListItemResponse.kt`
- Create: `src/main/kotlin/com/realillust/webhook/presentation/api/dto/WebhookDeliveryListItemResponse.kt`
- Test: `src/test/kotlin/com/realillust/webhook/infra/persistence/WebhookQueryDaoTest.kt`
- Test: `src/test/kotlin/com/realillust/webhook/presentation/WebhookDeliveryQueryE2eTest.kt`

- [ ] **Step 1: Add webhook query result DTOs and DAO interface**

Create `src/main/kotlin/com/realillust/webhook/application/dto/WebhookDeliveryFilter.kt`:

```kotlin
package com.realillust.webhook.application.dto

import com.realillust.webhook.domain.WebhookDeliveryStatus
import java.time.Instant
import java.util.UUID

data class WebhookDeliveryFilter(
    val status: WebhookDeliveryStatus? = null,
    val endpointId: UUID? = null,
    val analysisId: UUID? = null,
    val eventType: String? = null,
    val createdFrom: Instant? = null,
    val createdTo: Instant? = null,
)
```

Create `src/main/kotlin/com/realillust/webhook/application/dto/WebhookDeliveryListItemResult.kt`:

```kotlin
package com.realillust.webhook.application.dto

import com.querydsl.core.annotations.QueryProjection
import com.realillust.webhook.domain.WebhookDeliveryStatus
import java.time.Instant
import java.util.UUID

data class WebhookDeliveryListItemResult @QueryProjection constructor(
    val cursorId: Long,
    val deliveryId: UUID,
    val endpointId: UUID,
    val analysisId: UUID,
    val eventType: String,
    val status: WebhookDeliveryStatus,
    val attempts: Int,
    val nextAttemptAt: Instant,
    val lastStatusCode: Int?,
    val lastErrorMessage: String?,
    val createdAt: Instant,
)
```

Create `src/main/kotlin/com/realillust/webhook/application/dto/WebhookAttemptListItemResult.kt`:

```kotlin
package com.realillust.webhook.application.dto

import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class WebhookAttemptListItemResult @QueryProjection constructor(
    val cursorId: Long,
    val attemptNumber: Int,
    val responseStatus: Int?,
    val errorType: String?,
    val responseBodyExcerpt: String?,
    val latencyMs: Int,
    val createdAt: Instant,
)
```

Create `src/main/kotlin/com/realillust/webhook/application/WebhookQueryDao.kt`:

```kotlin
package com.realillust.webhook.application

import com.realillust.common.application.pagination.CursorPosition
import com.realillust.webhook.application.dto.WebhookAttemptListItemResult
import com.realillust.webhook.application.dto.WebhookDeliveryFilter
import com.realillust.webhook.application.dto.WebhookDeliveryListItemResult
import java.util.UUID

interface WebhookQueryDao {
    fun findDeliveryListItems(
        organizationId: Long,
        filter: WebhookDeliveryFilter,
        cursor: CursorPosition?,
        limitPlusOne: Int,
    ): List<WebhookDeliveryListItemResult>

    fun findAttemptListItems(
        organizationId: Long,
        deliveryPublicId: UUID,
        cursor: CursorPosition?,
        limitPlusOne: Int,
    ): List<WebhookAttemptListItemResult>
}
```

- [ ] **Step 2: Implement WebhookQueryDaoImpl with Querydsl joins**

Create `src/main/kotlin/com/realillust/webhook/infra/persistence/WebhookQueryDaoImpl.kt`:

```kotlin
package com.realillust.webhook.infra.persistence

import com.querydsl.core.BooleanBuilder
import com.querydsl.jpa.impl.JPAQueryFactory
import com.realillust.analysis.domain.QAnalysis.Companion.analysis
import com.realillust.common.application.pagination.CursorPosition
import com.realillust.webhook.application.WebhookQueryDao
import com.realillust.webhook.application.dto.QWebhookAttemptListItemResult
import com.realillust.webhook.application.dto.QWebhookDeliveryListItemResult
import com.realillust.webhook.application.dto.WebhookAttemptListItemResult
import com.realillust.webhook.application.dto.WebhookDeliveryFilter
import com.realillust.webhook.application.dto.WebhookDeliveryListItemResult
import com.realillust.webhook.domain.QWebhookAttempt.Companion.webhookAttempt
import com.realillust.webhook.domain.QWebhookDelivery.Companion.webhookDelivery
import com.realillust.webhook.domain.QWebhookEndpoint.Companion.webhookEndpoint
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
class WebhookQueryDaoImpl(private val queryFactory: JPAQueryFactory) : WebhookQueryDao {
    override fun findDeliveryListItems(
        organizationId: Long,
        filter: WebhookDeliveryFilter,
        cursor: CursorPosition?,
        limitPlusOne: Int,
    ): List<WebhookDeliveryListItemResult> {
        val where = BooleanBuilder()
            .and(webhookEndpoint.organizationId.eq(organizationId))

        filter.status?.let { where.and(webhookDelivery.status.eq(it)) }
        filter.endpointId?.let { where.and(webhookEndpoint.publicId.eq(it)) }
        filter.analysisId?.let { where.and(analysis.publicId.eq(it)) }
        filter.eventType?.let { where.and(webhookDelivery.eventType.eq(it)) }
        filter.createdFrom?.let { where.and(webhookDelivery.createdAt.goe(it)) }
        filter.createdTo?.let { where.and(webhookDelivery.createdAt.loe(it)) }
        cursor?.let {
            where.and(
                webhookDelivery.createdAt.lt(it.createdAt)
                    .or(webhookDelivery.createdAt.eq(it.createdAt).and(webhookDelivery.id.lt(it.id))),
            )
        }

        return queryFactory
            .select(
                QWebhookDeliveryListItemResult(
                    webhookDelivery.id,
                    webhookDelivery.publicId,
                    webhookEndpoint.publicId,
                    analysis.publicId,
                    webhookDelivery.eventType,
                    webhookDelivery.status,
                    webhookDelivery.attempts,
                    webhookDelivery.nextAttemptAt,
                    webhookDelivery.lastStatusCode,
                    webhookDelivery.lastErrorMessage,
                    webhookDelivery.createdAt,
                ),
            )
            .from(webhookDelivery)
            .join(webhookEndpoint).on(webhookEndpoint.id.eq(webhookDelivery.endpointId))
            .join(analysis).on(analysis.id.eq(webhookDelivery.analysisId))
            .where(where)
            .orderBy(webhookDelivery.createdAt.desc(), webhookDelivery.id.desc())
            .limit(limitPlusOne.toLong())
            .fetch()
    }

    override fun findAttemptListItems(
        organizationId: Long,
        deliveryPublicId: UUID,
        cursor: CursorPosition?,
        limitPlusOne: Int,
    ): List<WebhookAttemptListItemResult> {
        val where = BooleanBuilder()
            .and(webhookEndpoint.organizationId.eq(organizationId))
            .and(webhookDelivery.publicId.eq(deliveryPublicId))

        cursor?.let {
            where.and(
                webhookAttempt.createdAt.lt(it.createdAt)
                    .or(webhookAttempt.createdAt.eq(it.createdAt).and(webhookAttempt.id.lt(it.id))),
            )
        }

        return queryFactory
            .select(
                QWebhookAttemptListItemResult(
                    webhookAttempt.id,
                    webhookAttempt.attemptNumber,
                    webhookAttempt.responseStatus,
                    webhookAttempt.errorType,
                    webhookAttempt.responseBodyExcerpt,
                    webhookAttempt.latencyMs,
                    webhookAttempt.createdAt,
                ),
            )
            .from(webhookAttempt)
            .join(webhookDelivery).on(webhookDelivery.id.eq(webhookAttempt.webhookDeliveryId))
            .join(webhookEndpoint).on(webhookEndpoint.id.eq(webhookDelivery.endpointId))
            .where(where)
            .orderBy(webhookAttempt.createdAt.desc(), webhookAttempt.id.desc())
            .limit(limitPlusOne.toLong())
            .fetch()
    }
}
```

- [ ] **Step 3: Add services**

Create `src/main/kotlin/com/realillust/webhook/application/GetWebhookDeliveriesService.kt`:

```kotlin
package com.realillust.webhook.application

import com.realillust.common.application.pagination.CursorCodec
import com.realillust.common.application.pagination.CursorPage
import com.realillust.common.application.pagination.CursorPosition
import com.realillust.organization.application.OrganizationAccessHandler
import com.realillust.webhook.application.dto.WebhookDeliveryFilter
import com.realillust.webhook.application.dto.WebhookDeliveryListItemResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetWebhookDeliveriesService(
    private val organizationAccessHandler: OrganizationAccessHandler,
    private val webhookQueryDao: WebhookQueryDao,
    private val cursorCodec: CursorCodec,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        userId: Long,
        organizationPublicId: String,
        filter: WebhookDeliveryFilter,
        limit: Int,
        startingAfter: String?,
    ): CursorPage<WebhookDeliveryListItemResult> {
        val organization = organizationAccessHandler.requireMember(userId, organizationPublicId)
        val cursor = startingAfter?.let(cursorCodec::decode)
        val items = webhookQueryDao.findDeliveryListItems(
            organizationId = organization.id,
            filter = filter,
            cursor = cursor,
            limitPlusOne = limit + 1,
        )
        return CursorPage.from(
            fetchedItems = items,
            limit = limit,
            cursorFor = { CursorPosition(createdAt = it.createdAt, id = it.cursorId) },
            cursorCodec = cursorCodec,
        )
    }
}
```

Create `src/main/kotlin/com/realillust/webhook/application/GetWebhookAttemptsService.kt`:

```kotlin
package com.realillust.webhook.application

import com.realillust.common.application.pagination.CursorCodec
import com.realillust.common.application.pagination.CursorPage
import com.realillust.common.application.pagination.CursorPosition
import com.realillust.organization.application.OrganizationAccessHandler
import com.realillust.webhook.application.dto.WebhookAttemptListItemResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@Service
class GetWebhookAttemptsService(
    private val organizationAccessHandler: OrganizationAccessHandler,
    private val webhookQueryDao: WebhookQueryDao,
    private val cursorCodec: CursorCodec,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        userId: Long,
        organizationPublicId: String,
        deliveryId: UUID,
        limit: Int,
        startingAfter: String?,
    ): CursorPage<WebhookAttemptListItemResult> {
        val organization = organizationAccessHandler.requireMember(userId, organizationPublicId)
        val cursor = startingAfter?.let(cursorCodec::decode)
        val items = webhookQueryDao.findAttemptListItems(
            organizationId = organization.id,
            deliveryPublicId = deliveryId,
            cursor = cursor,
            limitPlusOne = limit + 1,
        )
        return CursorPage.from(
            fetchedItems = items,
            limit = limit,
            cursorFor = { CursorPosition(createdAt = it.createdAt, id = it.cursorId) },
            cursorCodec = cursorCodec,
        )
    }
}
```

- [ ] **Step 4: Add presentation params, responses, and controller**

Create `src/main/kotlin/com/realillust/webhook/presentation/api/dto/GetWebhookDeliveriesParams.kt`:

```kotlin
package com.realillust.webhook.presentation.api.dto

import com.realillust.common.presentation.api.dto.CursorPageParams
import com.realillust.webhook.application.dto.WebhookDeliveryFilter
import com.realillust.webhook.domain.WebhookDeliveryStatus
import java.time.Instant
import java.util.UUID

data class GetWebhookDeliveriesParams(
    val limit: Int = CursorPageParams.DEFAULT_LIMIT,
    val startingAfter: String? = null,
    val status: String? = null,
    val endpointId: UUID? = null,
    val analysisId: UUID? = null,
    val eventType: String? = null,
    val createdFrom: Instant? = null,
    val createdTo: Instant? = null,
) {
    fun cursorParams(): CursorPageParams = CursorPageParams(limit = limit, startingAfter = startingAfter)

    fun toFilter(): WebhookDeliveryFilter = WebhookDeliveryFilter(
        status = status?.uppercase()?.let(WebhookDeliveryStatus::valueOf),
        endpointId = endpointId,
        analysisId = analysisId,
        eventType = eventType,
        createdFrom = createdFrom,
        createdTo = createdTo,
    )
}
```

Create `src/main/kotlin/com/realillust/webhook/presentation/api/dto/WebhookDeliveryListItemResponse.kt`:

```kotlin
package com.realillust.webhook.presentation.api.dto

import com.realillust.webhook.application.dto.WebhookDeliveryListItemResult
import java.time.Instant

data class WebhookDeliveryListItemResponse(
    val deliveryId: String,
    val endpointId: String,
    val analysisId: String,
    val eventType: String,
    val status: String,
    val attempts: Int,
    val nextAttemptAt: Instant,
    val lastStatusCode: Int?,
    val lastErrorMessage: String?,
    val createdAt: Instant,
)

fun WebhookDeliveryListItemResult.toResponse(): WebhookDeliveryListItemResponse = WebhookDeliveryListItemResponse(
    deliveryId = deliveryId.toString(),
    endpointId = endpointId.toString(),
    analysisId = analysisId.toString(),
    eventType = eventType,
    status = status.name,
    attempts = attempts,
    nextAttemptAt = nextAttemptAt,
    lastStatusCode = lastStatusCode,
    lastErrorMessage = lastErrorMessage,
    createdAt = createdAt,
)
```

Create `src/main/kotlin/com/realillust/webhook/presentation/api/dto/WebhookAttemptListItemResponse.kt`:

```kotlin
package com.realillust.webhook.presentation.api.dto

import com.realillust.webhook.application.dto.WebhookAttemptListItemResult
import java.time.Instant

data class WebhookAttemptListItemResponse(
    val attemptNumber: Int,
    val responseStatus: Int?,
    val errorType: String?,
    val responseBodyExcerpt: String?,
    val latencyMs: Int,
    val createdAt: Instant,
)

fun WebhookAttemptListItemResult.toResponse(): WebhookAttemptListItemResponse = WebhookAttemptListItemResponse(
    attemptNumber = attemptNumber,
    responseStatus = responseStatus,
    errorType = errorType,
    responseBodyExcerpt = responseBodyExcerpt,
    latencyMs = latencyMs,
    createdAt = createdAt,
)
```

Create `src/main/kotlin/com/realillust/webhook/presentation/api/WebhookDeliveryV1Controller.kt`:

```kotlin
package com.realillust.webhook.presentation.api

import com.realillust.common.presentation.api.dto.CursorPageResponse
import com.realillust.common.presentation.api.response.AppResponse
import com.realillust.common.presentation.api.security.UserPrincipal
import com.realillust.webhook.application.GetWebhookAttemptsService
import com.realillust.webhook.application.GetWebhookDeliveriesService
import com.realillust.webhook.presentation.api.dto.GetWebhookDeliveriesParams
import com.realillust.webhook.presentation.api.dto.WebhookAttemptListItemResponse
import com.realillust.webhook.presentation.api.dto.WebhookDeliveryListItemResponse
import com.realillust.webhook.presentation.api.dto.toResponse
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/v1/organizations/{organizationPublicId}/webhook-deliveries")
class WebhookDeliveryV1Controller(
    private val getWebhookDeliveriesService: GetWebhookDeliveriesService,
    private val getWebhookAttemptsService: GetWebhookAttemptsService,
) {
    @GetMapping
    fun getWebhookDeliveries(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable organizationPublicId: String,
        @ModelAttribute params: GetWebhookDeliveriesParams,
    ): ResponseEntity<AppResponse<CursorPageResponse<WebhookDeliveryListItemResponse>>> {
        val cursorParams = params.cursorParams()
        val result = getWebhookDeliveriesService(
            userId = principal.userId,
            organizationPublicId = organizationPublicId,
            filter = params.toFilter(),
            limit = cursorParams.validatedLimit(),
            startingAfter = cursorParams.startingAfter,
        )
        val response = CursorPageResponse(
            items = result.items.map { it.toResponse() },
            hasMore = result.hasMore,
            size = result.size,
            nextCursor = result.nextCursor,
        )

        return ResponseEntity.ok(AppResponse.success(response))
    }

    @GetMapping("/{deliveryId}/attempts")
    fun getWebhookAttempts(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable organizationPublicId: String,
        @PathVariable deliveryId: UUID,
        @ModelAttribute params: CursorPageParams,
    ): ResponseEntity<AppResponse<CursorPageResponse<WebhookAttemptListItemResponse>>> {
        val result = getWebhookAttemptsService(
            userId = principal.userId,
            organizationPublicId = organizationPublicId,
            deliveryId = deliveryId,
            limit = params.validatedLimit(),
            startingAfter = params.startingAfter,
        )
        val response = CursorPageResponse(
            items = result.items.map { it.toResponse() },
            hasMore = result.hasMore,
            size = result.size,
            nextCursor = result.nextCursor,
        )

        return ResponseEntity.ok(AppResponse.success(response))
    }
}
```

Add import in `WebhookDeliveryV1Controller.kt`:

```kotlin
import com.realillust.common.presentation.api.dto.CursorPageParams
```

- [ ] **Step 5: Write DAO and E2E tests**

Create `src/test/kotlin/com/realillust/webhook/infra/persistence/WebhookQueryDaoTest.kt`.

Use the same fixture shape as `WebhookDeliveryConcurrencyTest`: save a user, organization, membership, entitlement, API key, analysis, endpoint, delivery, and attempt. Add these assertions:

```kotlin
@Test
fun `웹훅 delivery 목록은 조직 경계를 넘지 않는다`() {
    val owner = createUser("webhook-query-owner@example.com")
    val organization = createOrganization(owner, "org_webhookquery")
    val otherOwner = createUser("webhook-query-other@example.com")
    val otherOrganization = createOrganization(otherOwner, "org_webhookqueryother")
    val targetDelivery = createDelivery(organization, owner, "https://example.com/target")
    createDelivery(otherOrganization, otherOwner, "https://example.com/other")

    val items = webhookQueryDao.findDeliveryListItems(
        organizationId = organization.id,
        filter = WebhookDeliveryFilter(),
        cursor = null,
        limitPlusOne = 10,
    )

    assertThat(items).extracting("deliveryId").containsExactly(targetDelivery.publicId)
}

@Test
fun `웹훅 attempt 목록은 delivery 소속 조직을 기준으로 조회된다`() {
    val owner = createUser("webhook-attempt-query-owner@example.com")
    val organization = createOrganization(owner, "org_webhookattemptquery")
    val delivery = createDelivery(organization, owner, "https://example.com/attempt")
    val attempt = webhookAttemptJpaRepository.save(
        WebhookAttempt(
            webhookDeliveryId = delivery.id,
            attemptNumber = 1,
            responseStatus = 500,
            errorType = "HTTP_CLIENT_ERROR",
            responseBodyExcerpt = "server error",
            latencyMs = 120,
            createdAt = Instant.now(),
        ),
    )

    val items = webhookQueryDao.findAttemptListItems(
        organizationId = organization.id,
        deliveryPublicId = delivery.publicId,
        cursor = null,
        limitPlusOne = 10,
    )

    assertThat(items).hasSize(1)
    assertThat(items.single().cursorId).isEqualTo(attempt.id)
    assertThat(items.single().responseStatus).isEqualTo(500)
}
```

The helper methods in `WebhookQueryDaoTest` must have these signatures and create persisted entities:

```kotlin
private fun createUser(email: String): User

private fun createOrganization(user: User, publicId: String): Organization

private fun createDelivery(organization: Organization, owner: User, url: String): WebhookDelivery
```

Create `src/test/kotlin/com/realillust/webhook/presentation/WebhookDeliveryQueryE2eTest.kt`.

Add these E2E tests with the same fixture helpers used in `WebhookE2eTest` and `WebhookDeliveryConcurrencyTest`:

```kotlin
@Test
fun `조직 멤버는 웹훅 delivery 목록을 cursor 형식으로 조회한다`() {
    val owner = createUser("webhook-delivery-e2e@example.com")
    val organization = createOrganization(owner, "org_webhookdeliverye2e")
    createDelivery(organization, owner, "https://example.com/a")
    createDelivery(organization, owner, "https://example.com/b")

    RestAssured.given()
        .cookie(authProperties.accessToken.cookie.name, accessTokenFor(owner))
        .queryParam("limit", 1)
        .get("/v1/organizations/org_webhookdeliverye2e/webhook-deliveries")
        .then()
        .statusCode(HttpStatus.OK.value())
        .body("success", equalTo(true))
        .body("data.items", hasSize<Int>(1))
        .body("data.hasMore", equalTo(true))
        .body("data.size", equalTo(1))
        .body("data.nextCursor", notNullValue())
}

@Test
fun `조직 멤버는 웹훅 delivery의 attempt 목록을 조회한다`() {
    val owner = createUser("webhook-attempt-e2e@example.com")
    val organization = createOrganization(owner, "org_webhookattempte2e")
    val delivery = createDelivery(organization, owner, "https://example.com/attempt")
    webhookAttemptRepository.save(
        WebhookAttempt(
            webhookDeliveryId = delivery.id,
            attemptNumber = 1,
            responseStatus = 500,
            errorType = "HTTP_CLIENT_ERROR",
            responseBodyExcerpt = "server error",
            latencyMs = 120,
            createdAt = Instant.now(),
        ),
    )

    RestAssured.given()
        .cookie(authProperties.accessToken.cookie.name, accessTokenFor(owner))
        .get("/v1/organizations/org_webhookattempte2e/webhook-deliveries/${delivery.publicId}/attempts")
        .then()
        .statusCode(HttpStatus.OK.value())
        .body("success", equalTo(true))
        .body("data.items", hasSize<Int>(1))
        .body("data.items[0].attemptNumber", equalTo(1))
        .body("data.items[0].responseStatus", equalTo(500))
}
```

- [ ] **Step 6: Run webhook query tests**

Run:

```bash
rtk ./gradlew test --tests com.realillust.webhook.infra.persistence.WebhookQueryDaoTest --tests com.realillust.webhook.presentation.WebhookDeliveryQueryE2eTest
```

Expected: PASS.

- [ ] **Step 7: Commit webhook query APIs**

Run:

```bash
rtk git add src/main/kotlin/com/realillust/webhook src/test/kotlin/com/realillust/webhook
rtk git commit -m "feat: add webhook delivery query APIs"
```

---

## Task 5: Webhook Endpoint Enabled Filter

**Files:**

- Modify: `src/main/kotlin/com/realillust/webhook/application/GetWebhookEndpointsService.kt`
- Modify: `src/main/kotlin/com/realillust/webhook/application/WebhookEndpointRepository.kt`
- Modify: `src/main/kotlin/com/realillust/webhook/infra/persistence/WebhookEndpointJpaRepository.kt`
- Modify: `src/main/kotlin/com/realillust/webhook/infra/persistence/WebhookEndpointRepositoryImpl.kt`
- Modify: `src/main/kotlin/com/realillust/webhook/presentation/api/WebhookV1Controller.kt`
- Create: `src/main/kotlin/com/realillust/webhook/presentation/api/dto/GetWebhookEndpointsParams.kt`
- Modify: `src/test/kotlin/com/realillust/webhook/presentation/WebhookE2eTest.kt`

- [ ] **Step 1: Add failing E2E test for enabled filter**

Append to `WebhookE2eTest`:

```kotlin
@Test
fun `조직 멤버는 활성화된 웹훅만 필터링해서 조회할 수 있다`() {
    val owner = createUser("webhook-enabled-filter@example.com")
    val organization = createOrganizationFixture(owner, "org_webhookenabledfilter")
    saveEndpoint(organization.id, "https://example.com/enabled")
    webhookEndpointRepository.save(
        WebhookEndpoint(
            publicId = UUID.randomUUID(),
            organizationId = organization.id,
            url = "https://example.com/disabled",
            secret = null,
            enabled = false,
        ),
    )

    RestAssured.given()
        .cookie(authProperties.accessToken.cookie.name, accessTokenFor(owner))
        .queryParam("enabled", true)
        .get("/v1/organizations/org_webhookenabledfilter/webhooks")
        .then()
        .statusCode(HttpStatus.OK.value())
        .body("data", hasSize<Int>(1))
        .body("data[0].url", equalTo("https://example.com/enabled"))
}
```

- [ ] **Step 2: Run the focused E2E and verify it fails**

Run:

```bash
rtk ./gradlew test --tests com.realillust.webhook.presentation.WebhookE2eTest
```

Expected: FAIL because `enabled` query parameter is ignored.

- [ ] **Step 3: Add params and repository methods**

Create `src/main/kotlin/com/realillust/webhook/presentation/api/dto/GetWebhookEndpointsParams.kt`:

```kotlin
package com.realillust.webhook.presentation.api.dto

data class GetWebhookEndpointsParams(val enabled: Boolean? = null)
```

Modify `WebhookEndpointRepository`:

```kotlin
fun findAllByOrganizationIdAndEnabled(organizationId: Long, enabled: Boolean): List<WebhookEndpoint>
```

Modify `WebhookEndpointJpaRepository`:

```kotlin
fun findAllByOrganizationIdAndEnabledOrderByCreatedAtDesc(
    organizationId: Long,
    enabled: Boolean,
): List<WebhookEndpoint>
```

Modify `WebhookEndpointRepositoryImpl`:

```kotlin
override fun findAllByOrganizationIdAndEnabled(organizationId: Long, enabled: Boolean): List<WebhookEndpoint> =
    webhookEndpointJpaRepository.findAllByOrganizationIdAndEnabledOrderByCreatedAtDesc(organizationId, enabled)
```

- [ ] **Step 4: Thread params through service and controller**

Modify `GetWebhookEndpointsService` signature:

```kotlin
operator fun invoke(userId: Long, organizationPublicId: String, enabled: Boolean?): List<WebhookEndpointResult>
```

Use:

```kotlin
val endpoints = if (enabled == null) {
    webhookEndpointRepository.findAllByOrganizationId(organization.id)
} else {
    webhookEndpointRepository.findAllByOrganizationIdAndEnabled(organization.id, enabled)
}
return endpoints.map { it.toResult() }
```

Modify `WebhookV1Controller.getWebhookEndpoints`:

```kotlin
fun getWebhookEndpoints(
    @AuthenticationPrincipal principal: UserPrincipal,
    @PathVariable organizationId: String,
    @ModelAttribute params: GetWebhookEndpointsParams,
): ResponseEntity<AppResponse<List<WebhookEndpointResult>>> {
    val result = getWebhookEndpointsService(
        userId = principal.userId,
        organizationPublicId = organizationId,
        enabled = params.enabled,
    )
    return ResponseEntity.ok(AppResponse.success(result))
}
```

Add imports:

```kotlin
import com.realillust.webhook.presentation.api.dto.GetWebhookEndpointsParams
import org.springframework.web.bind.annotation.ModelAttribute
```

- [ ] **Step 5: Run webhook endpoint E2E**

Run:

```bash
rtk ./gradlew test --tests com.realillust.webhook.presentation.WebhookE2eTest
```

Expected: PASS.

- [ ] **Step 6: Commit webhook endpoint filter**

Run:

```bash
rtk git add src/main/kotlin/com/realillust/webhook src/test/kotlin/com/realillust/webhook/presentation/WebhookE2eTest.kt
rtk git commit -m "feat: filter webhook endpoints by enabled state"
```

---

## Task 6: Final Verification And Cleanup

**Files:**

- Verify all files changed in previous tasks
- Modify any files only for compile or formatting issues discovered by verification

- [ ] **Step 1: Verify no constructor projections remain in new Querydsl code**

Run:

```bash
rtk rg -n "Projections\\.constructor|import com\\.querydsl\\.core\\.types\\.Projections" src/main/kotlin src/test/kotlin
```

Expected: no output and exit code 1.

- [ ] **Step 2: Run formatting and full tests**

Run:

```bash
rtk ./gradlew spotlessApply test
```

Expected: BUILD SUCCESSFUL.

- [ ] **Step 3: Inspect generated QueryProjection classes**

Run:

```bash
rtk rg -n "class QAnalysisListItemResult|class QUsageSummaryResult|class QWebhookDeliveryListItemResult|class QWebhookAttemptListItemResult" build/generated/ksp/main/kotlin
```

Expected output includes all four generated Q DTO classes.

- [ ] **Step 4: Inspect git diff**

Run:

```bash
rtk git status --short
rtk git diff --stat
```

Expected:

- only files related to common pagination, analysis query APIs, usage summary, webhook query APIs, webhook endpoint enabled filter, tests, and docs are modified
- no generated files are staged

- [ ] **Step 5: Commit verification formatting changes when `spotlessApply` changed files**

Run this only when `rtk git status --short` shows formatting changes after the verification command:

```bash
rtk git add src test docs AGENTS.md
rtk git commit -m "style: apply formatting for developer console query APIs"
```

Do not create an empty commit when `rtk git status --short` has no output.

---

## Self-Review

Spec coverage:

- Cursor contract: Task 1
- Query DAO + Querydsl + `@QueryProjection`: Tasks 2, 3, 4
- Analysis list API: Task 2
- Usage summary without row creation: Task 3
- Webhook delivery list API: Task 4
- Webhook attempt list API: Task 4
- Webhook endpoint enabled filter: Task 5
- No side-effect query APIs: Tasks 3 and 6 verification

Type consistency:

- Cursor request uses `limit` and `startingAfter`.
- Cursor response uses `items`, `hasMore`, `size`, `nextCursor`.
- DAO pagination uses `CursorPosition(createdAt, id)` and `limit + 1`.
- Querydsl result DTOs include `cursorId` internally and response DTOs do not expose it.

Implementation decisions:

- `CursorCodec.encode` uses `objectMapper.writeValueAsString(node).toByteArray(Charsets.UTF_8)` when `writeValueAsBytes` is unavailable in the current Jackson package.
- Enum parser failures must be converted to a `BaseException` subtype in the params DTO task so invalid filters return `400 BAD_REQUEST`.
- Date filters use ISO-8601 query values such as `createdFrom=2026-07-02T00:00:00Z`; add E2E coverage for this exact string before accepting date filtering.
