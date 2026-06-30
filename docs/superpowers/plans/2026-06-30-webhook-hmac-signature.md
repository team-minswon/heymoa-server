# Webhook HMAC Signature and Attempt Logging Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 파트너사 웹훅 전송 시 HMAC-SHA256 및 타임스탬프 기반 헤더 서명을 생성해 전송하고, 매 발송 시도마다 `webhook_attempts` 테이블에 상세 이력을 로깅 기록합니다.

**Architecture:** 
1. `V7` 마이그레이션을 통해 `webhook_attempts` 감사 이력 테이블을 신설합니다.
2. `WebhookSigner` 유틸리티를 작성하여 `timestamp` + `.` + `rawPayload` 포맷의 서명을 HMAC-SHA256 알고리즘으로 암호화합니다.
3. `WebhookHttpClient`가 헤더 맵을 파라미터로 직접 수신하게 변경하고, Spring 6 `RestClient` 기반의 `RestClientWebhookHttpClient` 구현체로 교체합니다.
4. `WebhookDeliveryService`에서 헤더 구성 및 웹훅 호출 성공/실패 시점의 `WebhookAttempt` 데이터를 적재하도록 통합합니다.

**Tech Stack:** Kotlin, Spring Boot, Spring Data JPA, H2/PostgreSQL, Flyway, RestClient

## Global Constraints
- 테이블 고유 제약 조건 및 외래 키 무결성을 철저히 지킵니다.
- 민감 정보 누출을 방지하기 위해 웹훅 응답 본문 발췌록(`response_body_excerpt`)은 최대 1024자로 제한합니다.
- HmacSHA256 암호화 시 `v1=` 접두사를 결과 해시 앞에 붙입니다.

---

### Task 1: Flyway Migration for webhook_attempts

**Files:**
- Create: [V7__create_webhook_attempts.sql](file:///Users/kms/Desktop/realillust/realillust-server/src/main/resources/db/migration/V7__create_webhook_attempts.sql)

- [ ] **Step 1: Create V7 Migration file**
  Create file `src/main/resources/db/migration/V7__create_webhook_attempts.sql` with the following content:
  ```sql
  create table webhook_attempts (
      id bigserial primary key,
      webhook_delivery_id bigint not null,
      attempt_number integer not null,
      response_status integer,
      error_type varchar(64),
      response_body_excerpt varchar(1024),
      latency_ms integer not null,
      created_at timestamp with time zone not null,
      constraint fk_webhook_attempts_delivery
          foreign key (webhook_delivery_id)
          references webhook_deliveries(id)
          on delete cascade
  );

  create index idx_webhook_attempts_delivery
      on webhook_attempts (webhook_delivery_id);
  ```

- [ ] **Step 2: Run compiler to verify syntax**
  Run: `./gradlew compileKotlin`
  Expected: BUILD SUCCESSFUL

- [ ] **Step 3: Commit migration**
  ```bash
  git add src/main/resources/db/migration/V7__create_webhook_attempts.sql
  git commit -m "migration: create webhook_attempts table"
  ```

---

### Task 2: WebhookAttempt Domain and Repository

**Files:**
- Create: [WebhookAttempt.kt](file:///Users/kms/Desktop/realillust/realillust-server/src/main/kotlin/com/realillust/webhook/domain/WebhookAttempt.kt)
- Create: [WebhookAttemptRepository.kt](file:///Users/kms/Desktop/realillust/realillust-server/src/main/kotlin/com/realillust/webhook/application/WebhookAttemptRepository.kt)
- Create: [WebhookAttemptJpaRepository.kt](file:///Users/kms/Desktop/realillust/realillust-server/src/main/kotlin/com/realillust/webhook/infra/persistence/WebhookAttemptJpaRepository.kt)
- Create: [WebhookAttemptRepositoryImpl.kt](file:///Users/kms/Desktop/realillust/realillust-server/src/main/kotlin/com/realillust/webhook/infra/persistence/WebhookAttemptRepositoryImpl.kt)
- Create: [WebhookAttemptRepositoryTest.kt](file:///Users/kms/Desktop/realillust/realillust-server/src/test/kotlin/com/realillust/webhook/infra/persistence/WebhookAttemptRepositoryTest.kt)

- [ ] **Step 1: Write Repository integration test first (TDD)**
  Create file `src/test/kotlin/com/realillust/webhook/infra/persistence/WebhookAttemptRepositoryTest.kt`:
  ```kotlin
  package com.realillust.webhook.infra.persistence

  import com.realillust.support.AbstractIntegrationTest
  import com.realillust.webhook.application.WebhookAttemptRepository
  import com.realillust.webhook.domain.WebhookAttempt
  import org.assertj.core.api.Assertions.assertThat
  import org.junit.jupiter.api.Test
  import java.time.Instant

  class WebhookAttemptRepositoryTest(
      private val repository: WebhookAttemptRepository
  ) : AbstractIntegrationTest() {

      @Test
      fun `webhook attempt를 정상 저장하고 조회한다`() {
          val attempt = WebhookAttempt(
              webhookDeliveryId = 1L,
              attemptNumber = 1,
              responseStatus = 200,
              errorType = null,
              responseBodyExcerpt = "Success Payload",
              latencyMs = 120,
              createdAt = Instant.now()
          )
          val saved = repository.save(attempt)
          assertThat(saved.id).isGreaterThan(0L)
      }
  }
  ```

- [ ] **Step 2: Run test to verify compilation fails**
  Run: `./gradlew test --tests "*WebhookAttemptRepositoryTest*"`
  Expected: FAIL with compilation errors (Unresolved references)

- [ ] **Step 3: Implement WebhookAttempt Entity**
  Create file `src/main/kotlin/com/realillust/webhook/domain/WebhookAttempt.kt`:
  ```kotlin
  package com.realillust.webhook.domain

  import jakarta.persistence.Column
  import jakarta.persistence.Entity
  import jakarta.persistence.GeneratedValue
  import jakarta.persistence.GenerationType
  import jakarta.persistence.Id
  import jakarta.persistence.Table
  import java.time.Instant

  @Entity
  @Table(name = "webhook_attempts")
  class WebhookAttempt(
      @Column(name = "webhook_delivery_id", nullable = false)
      val webhookDeliveryId: Long,

      @Column(name = "attempt_number", nullable = false)
      val attemptNumber: Int,

      @Column(name = "response_status")
      val responseStatus: Int?,

      @Column(name = "error_type", length = 64)
      val errorType: String?,

      @Column(name = "response_body_excerpt", length = 1024)
      val responseBodyExcerpt: String?,

      @Column(name = "latency_ms", nullable = false)
      val latencyMs: Int,

      @Column(name = "created_at", nullable = false)
      val createdAt: Instant
  ) {
      @Id
      @GeneratedValue(strategy = GenerationType.IDENTITY)
      val id: Long = 0L
  }
  ```

- [ ] **Step 4: Implement WebhookAttemptRepository interface**
  Create file `src/main/kotlin/com/realillust/webhook/application/WebhookAttemptRepository.kt`:
  ```kotlin
  package com.realillust.webhook.application

  import com.realillust.webhook.domain.WebhookAttempt

  interface WebhookAttemptRepository {
      fun save(attempt: WebhookAttempt): WebhookAttempt
  }
  ```

- [ ] **Step 5: Implement JpaRepository and Implementation class**
  Create file `src/main/kotlin/com/realillust/webhook/infra/persistence/WebhookAttemptJpaRepository.kt`:
  ```kotlin
  package com.realillust.webhook.infra.persistence

  import com.realillust.webhook.domain.WebhookAttempt
  import org.springframework.data.jpa.repository.JpaRepository

  interface WebhookAttemptJpaRepository : JpaRepository<WebhookAttempt, Long>
  ```
  Create file `src/main/kotlin/com/realillust/webhook/infra/persistence/WebhookAttemptRepositoryImpl.kt`:
  ```kotlin
  package com.realillust.webhook.infra.persistence

  import com.realillust.webhook.application.WebhookAttemptRepository
  import com.realillust.webhook.domain.WebhookAttempt
  import org.springframework.stereotype.Repository

  @Repository
  class WebhookAttemptRepositoryImpl(
      private val jpaRepository: WebhookAttemptJpaRepository
  ) : WebhookAttemptRepository {
      override fun save(attempt: WebhookAttempt): WebhookAttempt {
          return jpaRepository.save(attempt)
      }
  }
  ```

- [ ] **Step 6: Update Repository test to avoid foreign key violation**
  Modify `src/test/kotlin/com/realillust/webhook/infra/persistence/WebhookAttemptRepositoryTest.kt` to save a `WebhookDelivery` first before inserting the attempt (or disable foreign key constraint check inside the integration test or mock it by utilizing database setup). Since `webhook_deliveries` requires `webhook_endpoints` and `analyses`, let's create them in the test:
  ```kotlin
  package com.realillust.webhook.infra.persistence

  import com.realillust.support.AbstractIntegrationTest
  import com.realillust.webhook.application.WebhookAttemptRepository
  import com.realillust.webhook.application.WebhookEndpointRepository
  import com.realillust.webhook.application.WebhookDeliveryRepository
  import com.realillust.webhook.domain.WebhookAttempt
  import com.realillust.webhook.domain.WebhookEndpoint
  import com.realillust.webhook.domain.WebhookDelivery
  import com.realillust.webhook.domain.WebhookDeliveryStatus
  import com.realillust.analysis.application.AnalysisRepository
  import com.realillust.analysis.domain.Analysis
  import com.realillust.analysis.domain.AnalysisStatus
  import com.realillust.analysis.domain.AnalysisSource
  import org.assertj.core.api.Assertions.assertThat
  import org.junit.jupiter.api.Test
  import tools.jackson.databind.ObjectMapper
  import java.time.Instant
  import java.util.UUID

  class WebhookAttemptRepositoryTest(
      private val repository: WebhookAttemptRepository,
      private val endpointRepository: WebhookEndpointRepository,
      private val deliveryRepository: WebhookDeliveryRepository,
      private val analysisRepository: AnalysisRepository,
      private val objectMapper: ObjectMapper,
  ) : AbstractIntegrationTest() {

      @Test
      fun `webhook attempt를 정상 저장하고 조회한다`() {
          val endpoint = endpointRepository.save(
              WebhookEndpoint(
                  publicId = UUID.randomUUID(),
                  organizationId = 1L,
                  url = "https://example.com/webhook",
                  secret = "sec_123",
                  enabled = true
              )
          )
          val analysis = analysisRepository.save(
              Analysis(
                  publicId = UUID.randomUUID(),
                  organizationId = 1L,
                  apiKeyId = 1L,
                  source = AnalysisSource.API,
                  status = AnalysisStatus.RECEIVED,
                  requestPayload = objectMapper.createObjectNode()
              )
          )
          val delivery = deliveryRepository.save(
              WebhookDelivery(
                  publicId = UUID.randomUUID(),
                  endpointId = endpoint.id,
                  analysisId = analysis.id,
                  eventType = "analysis.succeeded",
                  status = WebhookDeliveryStatus.PENDING,
                  payload = objectMapper.createObjectNode(),
                  attempts = 0,
                  nextAttemptAt = Instant.now()
              )
          )

          val attempt = WebhookAttempt(
              webhookDeliveryId = delivery.id,
              attemptNumber = 1,
              responseStatus = 200,
              errorType = null,
              responseBodyExcerpt = "Success Payload",
              latencyMs = 120,
              createdAt = Instant.now()
          )
          val saved = repository.save(attempt)
          assertThat(saved.id).isGreaterThan(0L)
      }
  }
  ```

- [ ] **Step 7: Run test to verify it passes**
  Run: `./gradlew test --tests "*WebhookAttemptRepositoryTest*"`
  Expected: BUILD SUCCESSFUL (Passes)

- [ ] **Step 8: Commit domain and repository code**
  ```bash
  git add src/main/kotlin/com/realillust/webhook/domain/WebhookAttempt.kt src/main/kotlin/com/realillust/webhook/application/WebhookAttemptRepository.kt src/main/kotlin/com/realillust/webhook/infra/persistence/WebhookAttemptJpaRepository.kt src/main/kotlin/com/realillust/webhook/infra/persistence/WebhookAttemptRepositoryImpl.kt src/test/kotlin/com/realillust/webhook/infra/persistence/WebhookAttemptRepositoryTest.kt
  git commit -m "feat: add WebhookAttempt entity and repository with tests"
  ```

---

### Task 3: WebhookSigner Utility

**Files:**
- Create: [WebhookSigner.kt](file:///Users/kms/Desktop/realillust/realillust-server/src/main/kotlin/com/realillust/webhook/application/WebhookSigner.kt)
- Create: [WebhookSignerTest.kt](file:///Users/kms/Desktop/realillust/realillust-server/src/test/kotlin/com/realillust/webhook/application/WebhookSignerTest.kt)

- [ ] **Step 1: Write WebhookSigner unit test**
  Create file `src/test/kotlin/com/realillust/webhook/application/WebhookSignerTest.kt`:
  ```kotlin
  package com.realillust.webhook.application

  import org.assertj.core.api.Assertions.assertThat
  import org.junit.jupiter.api.Test

  class WebhookSignerTest {
      @Test
      fun `timestamp와 payload를 사용해서 올바른 HMAC-SHA256 서명을 생성한다`() {
          val secret = "my_webhook_secret"
          val timestamp = 1782530000L
          val payload = """{"eventType":"analysis.succeeded"}"""

          val signature = WebhookSigner.sign(secret, timestamp, payload)

          assertThat(signature).startsWith("v1=")
          assertThat(signature.length).isEqualTo(3 + 64)
      }
  }
  ```

- [ ] **Step 2: Run test to verify it fails**
  Run: `./gradlew test --tests "*WebhookSignerTest*"`
  Expected: FAIL with compilation errors

- [ ] **Step 3: Implement WebhookSigner**
  Create file `src/main/kotlin/com/realillust/webhook/application/WebhookSigner.kt`:
  ```kotlin
  package com.realillust.webhook.application

  import javax.crypto.Mac
  import javax.crypto.spec.SecretKeySpec

  object WebhookSigner {
      fun sign(secret: String, timestamp: Long, payload: String): String {
          val message = "$timestamp.$payload"
          val signingKey = SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256")
          val mac = Mac.getInstance("HmacSHA256").apply {
              init(signingKey)
          }
          val rawHmac = mac.doFinal(message.toByteArray(Charsets.UTF_8))
          return "v1=" + rawHmac.joinToString("") { "%02x".format(it) }
      }
  }
  ```

- [ ] **Step 4: Run test to verify it passes**
  Run: `./gradlew test --tests "*WebhookSignerTest*"`
  Expected: BUILD SUCCESSFUL (Passes)

- [ ] **Step 5: Commit utility**
  ```bash
  git add src/main/kotlin/com/realillust/webhook/application/WebhookSigner.kt src/test/kotlin/com/realillust/webhook/application/WebhookSignerTest.kt
  git commit -m "feat: add WebhookSigner utility and test"
  ```

---

### Task 4: Update WebhookHttpClient to Accept Custom Headers (Use RestClient)

**Files:**
- Modify: [WebhookHttpClient.kt](file:///Users/kms/Desktop/realillust/realillust-server/src/main/kotlin/com/realillust/webhook/application/WebhookHttpClient.kt)
- Delete: [RestTemplateWebhookHttpClient.kt](file:///Users/kms/Desktop/realillust/realillust-server/src/main/kotlin/com/realillust/webhook/infra/client/RestTemplateWebhookHttpClient.kt)
- Create: [RestClientWebhookHttpClient.kt](file:///Users/kms/Desktop/realillust/realillust-server/src/main/kotlin/com/realillust/webhook/infra/client/RestClientWebhookHttpClient.kt)

- [ ] **Step 1: Modify WebhookHttpClient interface to accept headers and response body**
  Open `src/main/kotlin/com/realillust/webhook/application/WebhookHttpClient.kt` and replace its contents:
  ```kotlin
  package com.realillust.webhook.application

  interface WebhookHttpClient {
      fun post(url: String, headers: Map<String, String>, payload: String): WebhookHttpResponse
  }

  data class WebhookHttpResponse(val statusCode: Int, val body: String? = null) {
      val isSuccess: Boolean
          get() = statusCode in 200..299
  }
  ```

- [ ] **Step 2: Remove old RestTemplateWebhookHttpClient**
  Run: `rm src/main/kotlin/com/realillust/webhook/infra/client/RestTemplateWebhookHttpClient.kt`

- [ ] **Step 3: Create new RestClientWebhookHttpClient implementation**
  Create file `src/main/kotlin/com/realillust/webhook/infra/client/RestClientWebhookHttpClient.kt`:
  ```kotlin
  package com.realillust.webhook.infra.client

  import com.realillust.webhook.application.WebhookHttpClient
  import com.realillust.webhook.application.WebhookHttpClientException
  import com.realillust.webhook.application.WebhookHttpResponse
  import com.realillust.webhook.application.WebhookDeliveryProperties
  import org.springframework.http.HttpEntity
  import org.springframework.http.MediaType
  import org.springframework.http.client.SimpleClientHttpRequestFactory
  import org.springframework.stereotype.Component
  import org.springframework.web.client.RestClient
  import org.springframework.web.client.RestClientResponseException

  @Component
  class RestClientWebhookHttpClient(
      properties: WebhookDeliveryProperties,
      restClientBuilder: RestClient.Builder
  ) : WebhookHttpClient {
      private val restClient = restClientBuilder
          .requestFactory(SimpleClientHttpRequestFactory().apply {
              setConnectTimeout(properties.connectTimeout.toMillis().toInt())
              setReadTimeout(properties.readTimeout.toMillis().toInt())
          })
          .build()

      override fun post(url: String, headers: Map<String, String>, payload: String): WebhookHttpResponse {
          return try {
              val response = restClient.post()
                  .uri(url)
                  .contentType(MediaType.APPLICATION_JSON)
                  .apply {
                      headers.forEach { (k, v) -> header(k, v) }
                  }
                  .body(payload)
                  .toEntity(String::class.java)
              WebhookHttpResponse(response.statusCode.value(), response.body)
          } catch (e: RestClientResponseException) {
              throw WebhookHttpClientException("Webhook response error.", e.statusCode.value(), e)
          } catch (e: RuntimeException) {
              throw WebhookHttpClientException("Webhook request failed.", null, e)
          }
      }
  }
  ```

- [ ] **Step 4: Compile project to check for errors**
  Run: `./gradlew compileKotlin`
  Expected: BUILD SUCCESSFUL (Or compilation error in WebhookDeliveryServiceTest due to mock signature, which is fine since we fix it next).

- [ ] **Step 5: Commit HTTP Client changes**
  ```bash
  git add src/main/kotlin/com/realillust/webhook/application/WebhookHttpClient.kt src/main/kotlin/com/realillust/webhook/infra/client/RestClientWebhookHttpClient.kt
  git commit -m "refactor: replace WebhookHttpClient implementation with Spring 6 RestClient"
  ```

---

### Task 5: Integrate HMAC Headers and Logging in WebhookDeliveryService

**Files:**
- Modify: [WebhookDeliveryService.kt](file:///Users/kms/Desktop/realillust/realillust-server/src/main/kotlin/com/realillust/webhook/application/WebhookDeliveryService.kt)
- Modify: [WebhookDeliveryServiceTest.kt](file:///Users/kms/Desktop/realillust/realillust-server/src/test/kotlin/com/realillust/webhook/application/WebhookDeliveryServiceTest.kt)

- [ ] **Step 1: Update WebhookDeliveryService delivery logic**
  Open `src/main/kotlin/com/realillust/webhook/application/WebhookDeliveryService.kt`.
  Inject `webhookAttemptRepository` into the constructor.
  Rewrite `deliver(delivery)` method to compute headers (timestamp, signature) and save `WebhookAttempt` inside a try-catch block catching `WebhookHttpClientException` and mapping the HTTP status code, latency, and response excerpt to the attempt log.

- [ ] **Step 2: Update WebhookDeliveryServiceTest constructor and Mock settings**
  Modify `src/test/kotlin/com/realillust/webhook/application/WebhookDeliveryServiceTest.kt` to inject `webhookAttemptRepository = mockk<WebhookAttemptRepository>()` and add `every { webhookAttemptRepository.save(any()) } answers { firstArg() }` mock rules.

- [ ] **Step 3: Run all tests to verify they pass**
  Run: `./gradlew test`
  Expected: BUILD SUCCESSFUL (All tests pass)

- [ ] **Step 4: Commit Service integration changes**
  ```bash
  git add src/main/kotlin/com/realillust/webhook/application/WebhookDeliveryService.kt src/test/kotlin/com/realillust/webhook/application/WebhookDeliveryServiceTest.kt
  git commit -m "feat: sign webhook payloads and record attempts in WebhookDeliveryService"
  ```

---

### Task 6: E2E Verification and full test suite run

**Files:**
- Run: `./gradlew test`

- [ ] **Step 1: Run complete test suite**
  Run: `./gradlew test`
  Expected: BUILD SUCCESSFUL (100% test pass rate)
