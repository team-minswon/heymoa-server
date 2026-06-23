# Image Analysis Worker Client Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add the Inspection module's application port and infra HTTP client for calling the image analysis worker.

**Architecture:** The application layer owns `ImageAnalysisWorkerClient` and temporary request/response DTOs. The infra layer implements that port with Spring Boot 4 / Spring Framework 7 `RestClient` and HTTP Interface proxy. This round does not connect the controller, quota, DB, retry, or circuit breaker.

**Tech Stack:** Kotlin 2.3, Spring Boot 4.1, Spring Web MVC, Spring `RestClient`, Spring HTTP Interface, Kotest, MockK.

---

## File Structure

- Create `src/main/kotlin/com/realillust/inspection/application/ImageAnalysisWorkerClient.kt`
  - Application port used by future inspection services.
- Create `src/main/kotlin/com/realillust/inspection/application/ImageAnalysisWorkerProperties.kt`
  - `@ConfigurationProperties(prefix = "inspection.image-analysis-worker")`.
- Create `src/main/kotlin/com/realillust/inspection/application/dto/ImageAnalysisWorkerRequest.kt`
  - Temporary request with an image `Resource` and one temporary string field.
- Create `src/main/kotlin/com/realillust/inspection/application/dto/ImageAnalysisWorkerResponse.kt`
  - Temporary response with one string field.
- Create `src/main/kotlin/com/realillust/inspection/infra/client/ImageAnalysisWorkerClientException.kt`
  - Retryable/non-retryable exception classes for later resilience4j wiring.
- Create `src/main/kotlin/com/realillust/inspection/infra/client/ImageAnalysisWorkerHttpClient.kt`
  - Spring HTTP Interface definition for `POST /inspections`.
- Create `src/main/kotlin/com/realillust/inspection/infra/client/ImageAnalysisWorkerClientConfig.kt`
  - Builds `RestClient`, configures timeout and error classification, creates HTTP proxy.
- Create `src/main/kotlin/com/realillust/inspection/infra/client/ImageAnalysisWorkerRestClient.kt`
  - Adapter implementing the application port.
- Modify `src/main/resources/application.yml`
  - Add default worker URL and timeout settings.
- Create `src/test/kotlin/com/realillust/inspection/infra/client/ImageAnalysisWorkerRestClientTest.kt`
  - Verifies the adapter delegates request/response without changing the application contract.

### Task 1: Add Application Port And DTOs

**Files:**
- Create: `/Users/kms/Desktop/realillust/realillust-server/src/main/kotlin/com/realillust/inspection/application/ImageAnalysisWorkerClient.kt`
- Create: `/Users/kms/Desktop/realillust/realillust-server/src/main/kotlin/com/realillust/inspection/application/ImageAnalysisWorkerProperties.kt`
- Create: `/Users/kms/Desktop/realillust/realillust-server/src/main/kotlin/com/realillust/inspection/application/dto/ImageAnalysisWorkerRequest.kt`
- Create: `/Users/kms/Desktop/realillust/realillust-server/src/main/kotlin/com/realillust/inspection/application/dto/ImageAnalysisWorkerResponse.kt`

- [ ] **Step 1: Create the application port**

```kotlin
package com.realillust.inspection.application

import com.realillust.inspection.application.dto.ImageAnalysisWorkerRequest
import com.realillust.inspection.application.dto.ImageAnalysisWorkerResponse

interface ImageAnalysisWorkerClient {

    fun analyze(request: ImageAnalysisWorkerRequest): ImageAnalysisWorkerResponse
}
```

- [ ] **Step 2: Create worker properties**

```kotlin
package com.realillust.inspection.application

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties(prefix = "inspection.image-analysis-worker")
data class ImageAnalysisWorkerProperties(
    val baseUrl: String,
    val connectTimeout: Duration,
    val readTimeout: Duration,
)
```

- [ ] **Step 3: Create the temporary request DTO**

```kotlin
package com.realillust.inspection.application.dto

import org.springframework.core.io.Resource

data class ImageAnalysisWorkerRequest(
    val image: Resource,
    val temporaryField: String,
)
```

- [ ] **Step 4: Create the temporary response DTO**

```kotlin
package com.realillust.inspection.application.dto

data class ImageAnalysisWorkerResponse(
    val temporaryField: String,
)
```

- [ ] **Step 5: Run compile check**

Run:

```bash
rtk ./gradlew compileKotlin
```

Expected: compile reaches Kotlin compilation. If it fails only because infra files are not present yet, continue to Task 2.

### Task 2: Add Infra HTTP Interface Client

**Files:**
- Create: `/Users/kms/Desktop/realillust/realillust-server/src/main/kotlin/com/realillust/inspection/infra/client/ImageAnalysisWorkerClientException.kt`
- Create: `/Users/kms/Desktop/realillust/realillust-server/src/main/kotlin/com/realillust/inspection/infra/client/ImageAnalysisWorkerHttpClient.kt`
- Create: `/Users/kms/Desktop/realillust/realillust-server/src/main/kotlin/com/realillust/inspection/infra/client/ImageAnalysisWorkerClientConfig.kt`
- Create: `/Users/kms/Desktop/realillust/realillust-server/src/main/kotlin/com/realillust/inspection/infra/client/ImageAnalysisWorkerRestClient.kt`

- [ ] **Step 1: Create client exception classes**

```kotlin
package com.realillust.inspection.infra.client

sealed class ImageAnalysisWorkerClientException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

class RetryableImageAnalysisWorkerClientException(
    message: String,
    cause: Throwable? = null,
) : ImageAnalysisWorkerClientException(message, cause)

class NonRetryableImageAnalysisWorkerClientException(
    message: String,
    cause: Throwable? = null,
) : ImageAnalysisWorkerClientException(message, cause)
```

- [ ] **Step 2: Create the HTTP Interface**

```kotlin
package com.realillust.inspection.infra.client

import com.realillust.inspection.application.dto.ImageAnalysisWorkerResponse
import org.springframework.core.io.Resource
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.service.annotation.HttpExchange
import org.springframework.web.service.annotation.PostExchange

@HttpExchange
interface ImageAnalysisWorkerHttpClient {

    @PostExchange(
        url = "/inspections",
        contentType = MediaType.MULTIPART_FORM_DATA_VALUE,
        accept = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun analyze(
        @RequestPart("image") image: Resource,
        @RequestPart("temporaryField") temporaryField: String,
    ): ImageAnalysisWorkerResponse
}
```

- [ ] **Step 3: Create the RestClient config**

```kotlin
package com.realillust.inspection.infra.client

import com.realillust.inspection.application.ImageAnalysisWorkerProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpRequest
import org.springframework.http.HttpStatus
import org.springframework.http.HttpStatusCode
import org.springframework.http.client.ClientHttpResponse
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.web.client.RestClient
import org.springframework.web.client.support.RestClientAdapter
import org.springframework.web.service.invoker.HttpServiceProxyFactory
import org.springframework.web.service.invoker.createClient

@Configuration
class ImageAnalysisWorkerClientConfig(
    private val properties: ImageAnalysisWorkerProperties,
) {

    @Bean
    fun imageAnalysisWorkerHttpClient(builder: RestClient.Builder): ImageAnalysisWorkerHttpClient {
        val requestFactory = SimpleClientHttpRequestFactory().apply {
            setConnectTimeout(properties.connectTimeout)
            setReadTimeout(properties.readTimeout)
        }

        val restClient = builder
            .requestFactory(requestFactory)
            .baseUrl(properties.baseUrl)
            .defaultStatusHandler(HttpStatusCode::isError, ::handleErrorResponse)
            .build()

        return HttpServiceProxyFactory
            .builderFor(RestClientAdapter.create(restClient))
            .build()
            .createClient<ImageAnalysisWorkerHttpClient>()
    }

    private fun handleErrorResponse(request: HttpRequest, response: ClientHttpResponse) {
        val url = request.uri.toString()
        val statusCode = response.statusCode

        when {
            statusCode == HttpStatus.TOO_MANY_REQUESTS ->
                throw RetryableImageAnalysisWorkerClientException("Image analysis worker rate limited request: $url")

            statusCode.is4xxClientError ->
                throw NonRetryableImageAnalysisWorkerClientException("Image analysis worker client error: $statusCode - $url")

            statusCode.is5xxServerError ->
                throw RetryableImageAnalysisWorkerClientException("Image analysis worker server error: $statusCode - $url")
        }
    }
}
```

- [ ] **Step 4: Create the application port adapter**

```kotlin
package com.realillust.inspection.infra.client

import com.realillust.inspection.application.ImageAnalysisWorkerClient
import com.realillust.inspection.application.dto.ImageAnalysisWorkerRequest
import com.realillust.inspection.application.dto.ImageAnalysisWorkerResponse
import org.springframework.stereotype.Component

@Component
class ImageAnalysisWorkerRestClient(
    private val httpClient: ImageAnalysisWorkerHttpClient,
) : ImageAnalysisWorkerClient {

    override fun analyze(request: ImageAnalysisWorkerRequest): ImageAnalysisWorkerResponse {
        return httpClient.analyze(
            image = request.image,
            temporaryField = request.temporaryField,
        )
    }
}
```

- [ ] **Step 5: Run compile check**

Run:

```bash
rtk ./gradlew compileKotlin
```

Expected: PASS.

### Task 3: Add Configuration

**Files:**
- Modify: `/Users/kms/Desktop/realillust/realillust-server/src/main/resources/application.yml`

- [ ] **Step 1: Add default worker properties**

Add this top-level block below the existing `auth` block:

```yaml
inspection:
  image-analysis-worker:
    base-url: ${IMAGE_ANALYSIS_WORKER_BASE_URL:http://localhost:8000}
    connect-timeout: 2s
    read-timeout: 18s
```

- [ ] **Step 2: Run configuration compile check**

Run:

```bash
rtk ./gradlew compileKotlin
```

Expected: PASS.

### Task 4: Add Adapter Unit Test

**Files:**
- Create: `/Users/kms/Desktop/realillust/realillust-server/src/test/kotlin/com/realillust/inspection/infra/client/ImageAnalysisWorkerRestClientTest.kt`

- [ ] **Step 1: Write the adapter delegation test**

```kotlin
package com.realillust.inspection.infra.client

import com.realillust.inspection.application.dto.ImageAnalysisWorkerRequest
import com.realillust.inspection.application.dto.ImageAnalysisWorkerResponse
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.springframework.core.io.ByteArrayResource

class ImageAnalysisWorkerRestClientTest : DescribeSpec({

    describe("analyze") {
        it("delegates image and temporary field to the HTTP client") {
            val httpClient = mockk<ImageAnalysisWorkerHttpClient>()
            val client = ImageAnalysisWorkerRestClient(httpClient)
            val image = object : ByteArrayResource("image".toByteArray()) {
                override fun getFilename(): String = "sample.png"
            }
            val request = ImageAnalysisWorkerRequest(
                image = image,
                temporaryField = "temporary-request",
            )
            val expected = ImageAnalysisWorkerResponse(
                temporaryField = "temporary-response",
            )

            every {
                httpClient.analyze(image, "temporary-request")
            } returns expected

            val actual = client.analyze(request)

            actual shouldBe expected
            verify(exactly = 1) {
                httpClient.analyze(image, "temporary-request")
            }
        }
    }
})
```

- [ ] **Step 2: Run the focused test**

Run:

```bash
rtk ./gradlew test --tests "com.realillust.inspection.infra.client.ImageAnalysisWorkerRestClientTest"
```

Expected: PASS.

### Task 5: Final Verification

**Files:**
- Verify all files touched in Tasks 1-4.

- [ ] **Step 1: Run full test suite**

Run:

```bash
rtk ./gradlew test
```

Expected: PASS.

- [ ] **Step 2: Run diff check**

Run:

```bash
rtk git diff --check
```

Expected: no output.

- [ ] **Step 3: Review working tree**

Run:

```bash
rtk git status --short
```

Expected: new files under `src/main/kotlin/com/realillust/inspection/...`, the new test file, and `application.yml`. The pre-existing untracked `src/main/kotlin/com/realillust/inspection/presentation/InspectionV1Controller.kt` may still appear and must not be removed.

## Self-Review

- Spec coverage: The plan creates the application port, properties, temporary request/response, HTTP Interface, RestClient config, adapter, settings, and compile/test verification. It excludes controller, DB, quota, retry, circuit breaker, worker auth, and object storage as specified.
- Placeholder scan: No task depends on undefined future request/response schema; the temporary request/response each expose `temporaryField`.
- Type consistency: `ImageAnalysisWorkerRequest`, `ImageAnalysisWorkerResponse`, `ImageAnalysisWorkerClient`, `ImageAnalysisWorkerHttpClient`, and `ImageAnalysisWorkerRestClient` use matching method names and parameter types.
