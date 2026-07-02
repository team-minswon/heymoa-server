# Developer Console Query API Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build read-only developer console APIs with a shared Toss-style `limit + cursor` pagination contract.

**Architecture:** 조회 모델은 application 계층의 `Dao`/`QueryDao` 인터페이스와 infra persistence 계층의 Querydsl `JPAQueryFactory` 구현으로 분리한다. Cursor는 내부 DB `id`를 그대로 쓰는 `Long` 값이며, 응답은 `items`, `hasNext`, `size`, `lastCursor`를 사용한다. 조회 API는 row 생성, status 변경, counter 보정, 외부 HTTP 호출, scheduler 복구 로직 실행을 하지 않는다.

**Tech Stack:** Kotlin, Spring Boot, Querydsl, `@QueryProjection`, PostgreSQL, RestAssured E2E tests, Kotest/MockK, Gradle Spotless.

---

## File Structure

Shared pagination:

- Create `src/main/kotlin/com/realillust/common/application/pagination/CursorPage.kt`
- Create `src/main/kotlin/com/realillust/common/application/pagination/CursorPaginationException.kt`
- Create `src/main/kotlin/com/realillust/common/presentation/api/dto/CursorPageParams.kt`
- Create `src/main/kotlin/com/realillust/common/presentation/api/dto/CursorPageResponse.kt`
- Create `src/test/kotlin/com/realillust/common/application/pagination/CursorPageTest.kt`

Analysis and usage queries:

- Create `src/main/kotlin/com/realillust/analysis/application/AnalysisQueryDao.kt`
- Create `src/main/kotlin/com/realillust/analysis/application/GetAnalysesForOrganizationService.kt`
- Create `src/main/kotlin/com/realillust/analysis/application/GetUsageSummaryService.kt`
- Create `src/main/kotlin/com/realillust/analysis/application/dto/AnalysisListFilter.kt`
- Create `src/main/kotlin/com/realillust/analysis/application/dto/AnalysisListItemResult.kt`
- Create `src/main/kotlin/com/realillust/analysis/application/dto/UsageSummaryResult.kt`
- Create `src/main/kotlin/com/realillust/analysis/infra/persistence/AnalysisQueryDaoImpl.kt`
- Create `src/main/kotlin/com/realillust/analysis/presentation/api/OrganizationAnalysisV1Controller.kt`
- Create `src/main/kotlin/com/realillust/analysis/presentation/api/OrganizationUsageV1Controller.kt`
- Create `src/main/kotlin/com/realillust/analysis/presentation/api/dto/GetAnalysesParams.kt`
- Create `src/main/kotlin/com/realillust/analysis/presentation/api/dto/AnalysisListItemResponse.kt`
- Create `src/main/kotlin/com/realillust/analysis/presentation/api/dto/UsageSummaryResponse.kt`

Webhook queries:

- Create `src/main/kotlin/com/realillust/webhook/application/WebhookQueryDao.kt`
- Create `src/main/kotlin/com/realillust/webhook/application/GetWebhookDeliveriesService.kt`
- Create `src/main/kotlin/com/realillust/webhook/application/GetWebhookAttemptsService.kt`
- Create `src/main/kotlin/com/realillust/webhook/application/dto/WebhookDeliveryFilter.kt`
- Create `src/main/kotlin/com/realillust/webhook/application/dto/WebhookDeliveryListItemResult.kt`
- Create `src/main/kotlin/com/realillust/webhook/application/dto/WebhookAttemptListItemResult.kt`
- Create `src/main/kotlin/com/realillust/webhook/infra/persistence/WebhookQueryDaoImpl.kt`
- Create `src/main/kotlin/com/realillust/webhook/presentation/api/WebhookDeliveryV1Controller.kt`
- Create `src/main/kotlin/com/realillust/webhook/presentation/api/dto/GetWebhookDeliveriesParams.kt`
- Create `src/main/kotlin/com/realillust/webhook/presentation/api/dto/WebhookDeliveryListItemResponse.kt`
- Create `src/main/kotlin/com/realillust/webhook/presentation/api/dto/WebhookAttemptListItemResponse.kt`

Webhook endpoint filter:

- Modify `src/main/kotlin/com/realillust/webhook/application/GetWebhookEndpointsService.kt`
- Modify `src/main/kotlin/com/realillust/webhook/application/WebhookEndpointRepository.kt`
- Modify `src/main/kotlin/com/realillust/webhook/infra/persistence/WebhookEndpointJpaRepository.kt`
- Modify `src/main/kotlin/com/realillust/webhook/infra/persistence/WebhookEndpointRepositoryImpl.kt`
- Modify `src/main/kotlin/com/realillust/webhook/presentation/api/WebhookV1Controller.kt`
- Create `src/main/kotlin/com/realillust/webhook/presentation/api/dto/GetWebhookEndpointsParams.kt`

Tests:

- Create `src/test/kotlin/com/realillust/analysis/infra/persistence/AnalysisQueryDaoTest.kt`
- Create `src/test/kotlin/com/realillust/analysis/presentation/OrganizationAnalysisE2eTest.kt`
- Create `src/test/kotlin/com/realillust/analysis/presentation/OrganizationUsageE2eTest.kt`
- Create `src/test/kotlin/com/realillust/webhook/infra/persistence/WebhookQueryDaoTest.kt`
- Create `src/test/kotlin/com/realillust/webhook/presentation/WebhookDeliveryQueryE2eTest.kt`
- Modify `src/test/kotlin/com/realillust/webhook/presentation/WebhookE2eTest.kt`

---

## Task 1: Shared Long Cursor Pagination

**Files:**

- Create: `src/main/kotlin/com/realillust/common/application/pagination/CursorPage.kt`
- Create: `src/main/kotlin/com/realillust/common/application/pagination/CursorPaginationException.kt`
- Create: `src/main/kotlin/com/realillust/common/presentation/api/dto/CursorPageParams.kt`
- Create: `src/main/kotlin/com/realillust/common/presentation/api/dto/CursorPageResponse.kt`
- Test: `src/test/kotlin/com/realillust/common/application/pagination/CursorPageTest.kt`

- [ ] **Step 1: Write the failing CursorPage test**

Create `src/test/kotlin/com/realillust/common/application/pagination/CursorPageTest.kt`:

```kotlin
package com.realillust.common.application.pagination

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class CursorPageTest : DescribeSpec({
    describe("CursorPage") {
        data class Item(val cursorId: Long, val name: String)

        it("limit보다 하나 더 조회한 결과로 hasNext와 lastCursor를 계산한다") {
            val page = CursorPage.from(
                fetchedItems = listOf(Item(10, "a"), Item(9, "b"), Item(8, "c")),
                limit = 2,
                cursorIdOf = { it.cursorId },
            )

            page.items.map { it.cursorId } shouldBe listOf(10L, 9L)
            page.hasNext shouldBe true
            page.size shouldBe 2
            page.lastCursor shouldBe 9L
        }

        it("다음 페이지가 없으면 lastCursor는 null이다") {
            val page = CursorPage.from(
                fetchedItems = listOf(Item(10, "a")),
                limit = 2,
                cursorIdOf = { it.cursorId },
            )

            page.hasNext shouldBe false
            page.lastCursor shouldBe null
            page.size shouldBe 1
        }
    }
})
```

- [ ] **Step 2: Run the focused test and verify it fails**

Run:

```bash
rtk ./gradlew test --tests com.realillust.common.application.pagination.CursorPageTest
```

Expected: FAIL because `CursorPage` does not exist.

- [ ] **Step 3: Add shared pagination types**

Create `src/main/kotlin/com/realillust/common/application/pagination/CursorPage.kt`:

```kotlin
package com.realillust.common.application.pagination

data class CursorPage<T>(
    val items: List<T>,
    val hasNext: Boolean,
    val lastCursor: Long?,
) {
    val size: Int get() = items.size

    companion object {
        fun <T> from(
            fetchedItems: List<T>,
            limit: Int,
            cursorIdOf: (T) -> Long,
        ): CursorPage<T> {
            val hasNext = fetchedItems.size > limit
            val pageItems = if (hasNext) fetchedItems.take(limit) else fetchedItems
            val lastCursor = if (hasNext && pageItems.isNotEmpty()) cursorIdOf(pageItems.last()) else null

            return CursorPage(
                items = pageItems,
                hasNext = hasNext,
                lastCursor = lastCursor,
            )
        }
    }
}
```

Create `src/main/kotlin/com/realillust/common/application/pagination/CursorPaginationException.kt`:

```kotlin
package com.realillust.common.application.pagination

import com.realillust.common.domain.BaseException

class InvalidCursorLimitException(message: String = "조회 limit이 올바르지 않습니다.") : BaseException(message)

class InvalidCursorException(message: String = "조회 cursor가 올바르지 않습니다.") : BaseException(message)
```

Create `src/main/kotlin/com/realillust/common/presentation/api/dto/CursorPageParams.kt`:

```kotlin
package com.realillust.common.presentation.api.dto

import com.realillust.common.application.pagination.InvalidCursorException
import com.realillust.common.application.pagination.InvalidCursorLimitException

data class CursorPageParams(
    val limit: Int = DEFAULT_LIMIT,
    val cursor: Long? = null,
) {
    fun validatedLimit(): Int {
        if (limit !in MIN_LIMIT..MAX_LIMIT) {
            throw InvalidCursorLimitException()
        }
        return limit
    }

    fun validatedCursor(): Long? {
        if (cursor != null && cursor < 1) {
            throw InvalidCursorException()
        }
        return cursor
    }

    companion object {
        const val MIN_LIMIT = 1
        const val DEFAULT_LIMIT = 50
        const val MAX_LIMIT = 100
    }
}
```

Create `src/main/kotlin/com/realillust/common/presentation/api/dto/CursorPageResponse.kt`:

```kotlin
package com.realillust.common.presentation.api.dto

import com.realillust.common.application.pagination.CursorPage

data class CursorPageResponse<T>(
    val items: List<T>,
    val hasNext: Boolean,
    val size: Int,
    val lastCursor: Long?,
) {
    companion object {
        fun <T> from(page: CursorPage<T>): CursorPageResponse<T> = CursorPageResponse(
            items = page.items,
            hasNext = page.hasNext,
            size = page.size,
            lastCursor = page.lastCursor,
        )
    }
}
```

- [ ] **Step 4: Run focused tests and commit**

Run:

```bash
rtk ./gradlew test --tests com.realillust.common.application.pagination.CursorPageTest
```

Expected: PASS.

Commit:

```bash
rtk git add src/main/kotlin/com/realillust/common/application/pagination src/main/kotlin/com/realillust/common/presentation/api/dto src/test/kotlin/com/realillust/common/application/pagination/CursorPageTest.kt
rtk git commit -m "feat: add long cursor pagination contract"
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
- Create: `src/main/kotlin/com/realillust/analysis/presentation/api/dto/GetAnalysesParams.kt`
- Create: `src/main/kotlin/com/realillust/analysis/presentation/api/dto/AnalysisListItemResponse.kt`
- Test: `src/test/kotlin/com/realillust/analysis/infra/persistence/AnalysisQueryDaoTest.kt`
- Test: `src/test/kotlin/com/realillust/analysis/presentation/OrganizationAnalysisE2eTest.kt`

- [ ] **Step 1: Add failing DAO tests**

Create `AnalysisQueryDaoTest` with these cases:

- `분석 목록은 id 역순으로 limit보다 하나 더 조회한다`
- `분석 목록은 cursor보다 작은 id만 조회한다`
- `분석 목록은 상태와 API 키로 필터링한다`

Fixture shape:

```kotlin
val items = analysisQueryDao.findAnalysisListItems(
    organizationId = organization.id,
    filter = AnalysisListFilter(status = AnalysisStatus.SUCCEEDED, apiKeyId = apiKey.id),
    cursor = null,
    limitPlusOne = 10,
)
```

Expected assertions:

```kotlin
assertThat(items).extracting("analysisId").containsExactly(target.publicId)
assertThat(items).allSatisfy { item -> assertThat(item.cursorId).isGreaterThan(0) }
```

- [ ] **Step 2: Add DTOs and DAO interface**

Create `AnalysisListFilter`:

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

Create `AnalysisListItemResult`:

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

Create `AnalysisQueryDao`:

```kotlin
package com.realillust.analysis.application

import com.realillust.analysis.application.dto.AnalysisListFilter
import com.realillust.analysis.application.dto.AnalysisListItemResult

interface AnalysisQueryDao {
    fun findAnalysisListItems(
        organizationId: Long,
        filter: AnalysisListFilter,
        cursor: Long?,
        limitPlusOne: Int,
    ): List<AnalysisListItemResult>
}
```

- [ ] **Step 3: Implement Querydsl DAO**

Create `AnalysisQueryDaoImpl` using `QAnalysisListItemResult`.

Required query rules:

```kotlin
cursor?.let { where.and(analysis.id.lt(it)) }
```

```kotlin
.orderBy(analysis.id.desc())
.limit(limitPlusOne.toLong())
```

Do not use `Projections.constructor`.

- [ ] **Step 4: Add service and controller**

Service:

```kotlin
val items = analysisQueryDao.findAnalysisListItems(
    organizationId = organization.id,
    filter = filter,
    cursor = cursor,
    limitPlusOne = limit + 1,
)
return CursorPage.from(items, limit) { it.cursorId }
```

Params:

```kotlin
data class GetAnalysesParams(
    val limit: Int = CursorPageParams.DEFAULT_LIMIT,
    val cursor: Long? = null,
    val status: String? = null,
    val apiKeyId: Long? = null,
    val createdFrom: Instant? = null,
    val createdTo: Instant? = null,
)
```

Endpoint:

```http
GET /v1/organizations/{organizationPublicId}/analyses?limit=50&cursor=123
```

E2E assertion:

```kotlin
.body("data.hasNext", equalTo(true))
.body("data.lastCursor", notNullValue())
.body("data.size", equalTo(1))
```

- [ ] **Step 5: Run analysis tests and commit**

Run:

```bash
rtk ./gradlew test --tests com.realillust.analysis.infra.persistence.AnalysisQueryDaoTest --tests com.realillust.analysis.presentation.OrganizationAnalysisE2eTest
```

Expected: PASS.

Commit:

```bash
rtk git add src/main/kotlin/com/realillust/analysis src/test/kotlin/com/realillust/analysis
rtk git commit -m "feat: add organization analysis query API"
```

---

## Task 3: Usage Summary Query API

**Files:**

- Modify: `src/main/kotlin/com/realillust/analysis/application/AnalysisQueryDao.kt`
- Create: `src/main/kotlin/com/realillust/analysis/application/GetUsageSummaryService.kt`
- Create: `src/main/kotlin/com/realillust/analysis/application/dto/UsageSummaryResult.kt`
- Modify: `src/main/kotlin/com/realillust/analysis/infra/persistence/AnalysisQueryDaoImpl.kt`
- Create: `src/main/kotlin/com/realillust/analysis/presentation/api/OrganizationUsageV1Controller.kt`
- Create: `src/main/kotlin/com/realillust/analysis/presentation/api/dto/UsageSummaryResponse.kt`
- Test: `src/test/kotlin/com/realillust/analysis/presentation/OrganizationUsageE2eTest.kt`

- [ ] **Step 1: Write failing E2E tests**

Add tests:

- `사용량 row가 없어도 조회 중 row를 생성하지 않고 0 사용량을 반환한다`
- `현재 월 사용량 요약을 조회한다`

Important assertion for side effect:

```kotlin
val saved = usagePeriodRepository.findByOrganizationIdAndPeriod(
    organizationId = organization.id,
    periodStart = currentPeriodStart(),
    periodEnd = currentPeriodEnd(),
)
assertThat(saved).isNull()
```

- [ ] **Step 2: Add `UsageSummaryResult` with `@QueryProjection`**

```kotlin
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

- [ ] **Step 3: Add read-only DAO method**

`AnalysisQueryDao`:

```kotlin
fun findUsageSummary(
    organizationId: Long,
    periodStart: Instant,
    periodEnd: Instant,
): UsageSummaryResult?
```

`AnalysisQueryDaoImpl` uses `QUsageSummaryResult` and `QUsagePeriod`. It must only `select`; it must not call `insertIfAbsent` or `save`.

- [ ] **Step 4: Add service and endpoint**

Endpoint:

```http
GET /v1/organizations/{organizationPublicId}/usage/current
```

If DAO returns null, service returns:

```kotlin
UsageSummaryResult(
    periodStart = periodStart,
    periodEnd = periodEnd,
    limitCount = quotaProperties.freeMonthlyLimit,
    usedCount = 0,
    reservedCount = 0,
)
```

- [ ] **Step 5: Run usage tests and commit**

Run:

```bash
rtk ./gradlew test --tests com.realillust.analysis.presentation.OrganizationUsageE2eTest
```

Expected: PASS.

Commit:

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
- Create: `src/main/kotlin/com/realillust/webhook/application/dto/WebhookDeliveryFilter.kt`
- Create: `src/main/kotlin/com/realillust/webhook/application/dto/WebhookDeliveryListItemResult.kt`
- Create: `src/main/kotlin/com/realillust/webhook/application/dto/WebhookAttemptListItemResult.kt`
- Create: `src/main/kotlin/com/realillust/webhook/infra/persistence/WebhookQueryDaoImpl.kt`
- Create: `src/main/kotlin/com/realillust/webhook/presentation/api/WebhookDeliveryV1Controller.kt`
- Create response/params DTO files under `src/main/kotlin/com/realillust/webhook/presentation/api/dto`
- Test: `src/test/kotlin/com/realillust/webhook/infra/persistence/WebhookQueryDaoTest.kt`
- Test: `src/test/kotlin/com/realillust/webhook/presentation/WebhookDeliveryQueryE2eTest.kt`

- [ ] **Step 1: Add DTOs and DAO interface**

Result DTOs must include `cursorId: Long` and use `@QueryProjection`.

`WebhookQueryDao`:

```kotlin
fun findDeliveryListItems(
    organizationId: Long,
    filter: WebhookDeliveryFilter,
    cursor: Long?,
    limitPlusOne: Int,
): List<WebhookDeliveryListItemResult>

fun findAttemptListItems(
    organizationId: Long,
    deliveryPublicId: UUID,
    cursor: Long?,
    limitPlusOne: Int,
): List<WebhookAttemptListItemResult>
```

- [ ] **Step 2: Implement Querydsl DAO**

Delivery query:

```kotlin
cursor?.let { where.and(webhookDelivery.id.lt(it)) }
.orderBy(webhookDelivery.id.desc())
```

Attempt query:

```kotlin
cursor?.let { where.and(webhookAttempt.id.lt(it)) }
.orderBy(webhookAttempt.id.desc())
```

Both queries must join through endpoint and apply:

```kotlin
webhookEndpoint.organizationId.eq(organizationId)
```

- [ ] **Step 3: Add services and controller**

Endpoints:

```http
GET /v1/organizations/{organizationPublicId}/webhook-deliveries?limit=50&cursor=123
GET /v1/organizations/{organizationPublicId}/webhook-deliveries/{deliveryId}/attempts?limit=50&cursor=123
```

Both services return:

```kotlin
CursorPage.from(items, limit) { it.cursorId }
```

Responses expose:

```json
{
  "items": [],
  "hasNext": true,
  "size": 50,
  "lastCursor": 123
}
```

- [ ] **Step 4: Add DAO and E2E tests**

DAO tests:

- `웹훅 delivery 목록은 조직 경계를 넘지 않는다`
- `웹훅 delivery 목록은 cursor보다 작은 id만 조회한다`
- `웹훅 attempt 목록은 delivery 소속 조직을 기준으로 조회된다`

E2E tests:

- `조직 멤버는 웹훅 delivery 목록을 cursor 형식으로 조회한다`
- `조직 멤버는 웹훅 delivery의 attempt 목록을 조회한다`

E2E assertions use `data.hasNext`, `data.lastCursor`, `data.size`.

- [ ] **Step 5: Run webhook query tests and commit**

Run:

```bash
rtk ./gradlew test --tests com.realillust.webhook.infra.persistence.WebhookQueryDaoTest --tests com.realillust.webhook.presentation.WebhookDeliveryQueryE2eTest
```

Expected: PASS.

Commit:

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

- [ ] **Step 1: Add failing E2E test**

Append test:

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

- [ ] **Step 2: Add params and repository filter**

`GetWebhookEndpointsParams`:

```kotlin
data class GetWebhookEndpointsParams(val enabled: Boolean? = null)
```

Repository method:

```kotlin
fun findAllByOrganizationIdAndEnabled(organizationId: Long, enabled: Boolean): List<WebhookEndpoint>
```

JPA method:

```kotlin
fun findAllByOrganizationIdAndEnabledOrderByCreatedAtDesc(
    organizationId: Long,
    enabled: Boolean,
): List<WebhookEndpoint>
```

- [ ] **Step 3: Thread enabled filter through service and controller**

Service signature:

```kotlin
operator fun invoke(userId: Long, organizationPublicId: String, enabled: Boolean?): List<WebhookEndpointResult>
```

Controller uses `@ModelAttribute params: GetWebhookEndpointsParams`.

- [ ] **Step 4: Run endpoint E2E and commit**

Run:

```bash
rtk ./gradlew test --tests com.realillust.webhook.presentation.WebhookE2eTest
```

Expected: PASS.

Commit:

```bash
rtk git add src/main/kotlin/com/realillust/webhook src/test/kotlin/com/realillust/webhook/presentation/WebhookE2eTest.kt
rtk git commit -m "feat: filter webhook endpoints by enabled state"
```

---

## Task 6: Final Verification

- [ ] **Step 1: Verify Querydsl projection rule**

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

- [ ] **Step 3: Verify generated Q DTOs**

Run:

```bash
rtk rg -n "class QAnalysisListItemResult|class QUsageSummaryResult|class QWebhookDeliveryListItemResult|class QWebhookAttemptListItemResult" build/generated/ksp/main/kotlin
```

Expected: all four generated classes are found.

- [ ] **Step 4: Commit formatting changes if present**

Run:

```bash
rtk git status --short
```

If output is non-empty only because `spotlessApply` formatted source files:

```bash
rtk git add src test docs AGENTS.md
rtk git commit -m "style: apply formatting for developer console query APIs"
```

Do not create an empty commit.

---

## Self-Review

Spec coverage:

- Long id cursor contract: Task 1
- `cursor`, `lastCursor`, `hasNext` naming: Task 1 and all controller tasks
- Query DAO + Querydsl + `@QueryProjection`: Tasks 2, 3, 4
- Analysis list: Task 2
- Usage summary without row creation: Task 3
- Webhook delivery and attempt lists: Task 4
- Webhook endpoint `enabled` filter: Task 5
- Side-effect exclusion: Task 3 tests and all DAO query-only rules

Type consistency:

- Cursor request type is `Long?`.
- Result DTOs expose `cursorId: Long` internally.
- Response DTO exposes `lastCursor: Long?`.
- Query ordering is `id desc`, and cursor condition is `id < cursor`.

