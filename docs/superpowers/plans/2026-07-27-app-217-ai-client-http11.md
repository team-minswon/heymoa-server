# heymoa-ai 호출 HTTP/1.1 고정 구현 계획 (APP-217)

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 평문으로 heymoa-ai를 부르는 모든 RestClient가 HTTP/1.1로 나가게 해서, JDK HttpClient의 h2c 업그레이드가 본문을 빠뜨리는 프로덕션 장애를 없앤다.

**Architecture:** heymoa-ai 전용 `ClientHttpRequestFactory` 빈을 하나 두고, 분석 디스패치와 도구 승인 재개 클라이언트가 그것을 주입받는다. 전역 `spring.http.client` 설정은 건드리지 않아 HTTPS 상대(Linear·GitHub)의 HTTP/2는 그대로 둔다.

**Tech Stack:** Kotlin 2.3, Spring Boot 3.5.16, `JdkClientHttpRequestFactory`, okhttp3 `MockWebServer`(테스트)

설계: [`../specs/2026-07-27-app-217-ai-client-http11-design.md`](../specs/2026-07-27-app-217-ai-client-http11-design.md)

## Global Constraints

- 커밋 제목은 conventional prefix + 한글 요약. PR 제목만 `[APP-217] …`
- `./gradlew spotlessCheck build`가 게이트다. ktlint가 `build`를 막는다
- 서비스 코드에서 `Service → Service` 직접 호출 금지 (이 작업엔 해당 없음)
- 전역 `spring.http.client.factory`를 바꾸지 않는다
- `AgentChatSseClient`의 request factory를 교체하지 않는다 — 주석만 추가한다

## File Structure

| 파일 | 책임 |
|---|---|
| `analysis/infra/ai/HeymoaAiClientConfig.kt` (신규) | heymoa-ai 평문 호출용 HTTP/1.1 factory 빈 하나 |
| `analysis/infra/ai/HeymoaAiApiConfig.kt` (수정) | factory를 주입받아 `HeymoaAiApi`에 적용 |
| `agentchat/infra/ai/AgentChatApprovalClient.kt` (수정) | 같은 factory 주입 |
| `agentchat/infra/ai/AgentChatSseClient.kt` (수정) | HTTP/1.1이어야 하는 이유를 주석으로 고정 |
| `analysis/infra/ai/HeymoaAiApiIT.kt` (신규 테스트) | 실제 소켓으로 본문 도착과 업그레이드 헤더 부재 검증 |
| `analysis/infra/ai/HeymoaAiApiTest.kt` (삭제) | factory 주입이 `MockRestServiceServer`를 덮어 성립하지 않는다. 계약 필드 단언은 IT로 이관 |

`HeymoaAiClientConfig`를 `analysis/infra/ai`에 두는 이유는 `AnalysisProperties`가 이미 거기 있고 agentchat이 그것을 공유하는 선례를 따르기 때문이다. 새 공용 패키지를 만들지 않는다.

```mermaid
flowchart LR
    T1["Task 1<br/>factory + 분석 클라이언트"] --> T2["Task 2<br/>승인 클라이언트"]
    T2 --> T3["Task 3<br/>SSE 주석 + 기존 테스트 경고"]
```

---

### Task 1: heymoa-ai 전용 HTTP/1.1 factory와 분석 클라이언트 적용

**Files:**
- Create: `src/main/kotlin/com/heymoa/analysis/infra/ai/HeymoaAiRequestFactory.kt`
- Modify: `src/main/kotlin/com/heymoa/analysis/infra/ai/HeymoaAiApiConfig.kt`
- Test: `src/test/kotlin/com/heymoa/analysis/infra/ai/HeymoaAiApiIT.kt`

**Interfaces:**
- Produces: `HeymoaAiClientConfig.heymoaAiRequestFactory(settings): ClientHttpRequestFactory` — 빈 이름 `heymoaAiRequestFactory`. Task 2가 주입받는다

> **구현 중 바뀐 것 셋.** ① 클래스명이 `HeymoaAiRequestFactory`면 컴포넌트 스캔 빈 이름이 `@Bean` 메서드명과 겹쳐 `BeanDefinitionOverrideException`이 난다 — `HeymoaAiClientConfig`로 바꿨다. ② factory를 갈아끼우면 `spring.http.client` 타임아웃이 사라져 `ClientHttpRequestFactorySettings`를 주입받는다. ③ `HeymoaAiApiTest`는 삭제하고 계약 단언을 IT로 옮겼다. 근거는 spec 5·5.1에 있다.
- Consumes: 없음

- [ ] **Step 1: 실패하는 테스트를 쓴다**

`MockWebServer`로 실제 소켓을 띄우고, 받은 요청의 본문이 비어 있지 않은지 본다.

```kotlin
package com.heymoa.analysis.infra.ai

import com.heymoa.analysis.infra.ai.dto.CreateAnalysisApiRequest
import com.heymoa.analysis.infra.ai.dto.SegmentPayload
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.web.client.RestClient
import java.net.URI

/**
 * 실제 소켓으로 heymoa-ai 호출을 검증한다. [HeymoaAiApiTest]의 MockRestServiceServer는
 * 소켓을 타지 않아 프로토콜 수준 결함(APP-217의 h2c 업그레이드)을 못 잡는다.
 */
class HeymoaAiApiIT {
    private lateinit var server: MockWebServer

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @AfterEach
    fun tearDown() {
        server.shutdown()
    }

    private fun api(): HeymoaAiApi {
        val properties = AnalysisProperties(
            AnalysisProperties.AiProperties(
                baseUrl = URI("http://${server.hostName}:${server.port}"),
                callbackBaseUrl = URI("http://server.test"),
            ),
        )
        return HeymoaAiApiConfig().heymoaAiApi(
            RestClient.builder().requestFactory(HeymoaAiRequestFactory().heymoaAiRequestFactory()),
            properties,
        )
    }

    @Test
    fun `요청 본문을 싣고 h2c 업그레이드를 시도하지 않는다`() {
        server.enqueue(
            MockResponse()
                .setResponseCode(202)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"analysisId":"0K9GVJT2C4Q1Z","status":"ACCEPTED"}"""),
        )

        api().createAnalysis(
            CreateAnalysisApiRequest(
                analysisId = "0K9GVJT2C4Q1Z",
                noteId = "0HZX2K7M9Q4AB",
                callbackUrl = "http://server.test/internal/v1/callbacks/analyses/0K9GVJT2C4Q1Z",
                segments = listOf(SegmentPayload(text = "안건 공유", startMs = 0, endMs = 1200)),
            ),
        )

        val recorded = server.takeRequest()
        // 핵심 검사. HTTP/2 기본값으로 되돌리면 JDK 클라이언트가 본문 없는 업그레이드 요청을
        // 보내고, MockWebServer가 101이 아닌 정상 응답을 주므로 재시도하지 않는다.
        // 프로덕션에서 벌어진 일 그대로이고, 그때 이 단언이 깨진다.
        assertThat(recorded.body.size).isGreaterThan(0)
        assertThat(recorded.body.readUtf8()).contains("0HZX2K7M9Q4AB")
        assertThat(recorded.getHeader("Upgrade")).isNull()
        assertThat(recorded.getHeader("HTTP2-Settings")).isNull()
    }
}
```

- [ ] **Step 2: 테스트가 컴파일 실패하는지 확인한다**

Run: `./gradlew test --tests "com.heymoa.analysis.infra.ai.HeymoaAiApiIT"`
Expected: FAIL — `Unresolved reference: HeymoaAiRequestFactory`

- [ ] **Step 3: factory를 만든다**

```kotlin
package com.heymoa.analysis.infra.ai

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.client.ClientHttpRequestFactory
import org.springframework.http.client.JdkClientHttpRequestFactory
import java.net.http.HttpClient

/**
 * heymoa-ai를 부르는 클라이언트가 공유하는 request factory.
 *
 * **HTTP/1.1로 고정하는 것이 이 클래스의 존재 이유다 (APP-217).** Boot가 auto-config하는
 * [JdkClientHttpRequestFactory]는 JDK `HttpClient`의 기본값을 쓰는데, 그 기본값이 HTTP/2다.
 * 평문 대상에는 h2c 업그레이드를 시도하면서 **첫 요청을 본문 없이** 보낸다 — 본문은 업그레이드
 * 성사 후 h2 스트림에 실을 참이기 때문이다.
 *
 * heymoa-ai는 uvicorn(h11)이라 HTTP/2를 지원하지 않는다. 업그레이드를 무시하고 그 본문 없는
 * 요청을 그대로 처리하므로 FastAPI가 `body: Field required`로 400을 낸다. 실제로 프로덕션에서
 * 분석 디스패치가 10시간 동안 100% 실패했다.
 *
 * 전역 `spring.http.client` 설정을 내리지 않는 이유는 HTTPS 상대(Linear·GitHub OAuth)는
 * ALPN으로 정상 협상해서 HTTP/2가 잘 돌기 때문이다. 문제 범위는 **평문 heymoa-ai 호출**뿐이다.
 */
@Configuration
class HeymoaAiRequestFactory {
    @Bean
    fun heymoaAiRequestFactory(): ClientHttpRequestFactory =
        JdkClientHttpRequestFactory(HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build())
}
```

- [ ] **Step 4: `HeymoaAiApiConfig`가 factory를 쓰게 한다**

```kotlin
package com.heymoa.analysis.infra.ai

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.client.ClientHttpRequestFactory
import org.springframework.web.client.RestClient
import org.springframework.web.client.support.RestClientAdapter
import org.springframework.web.service.invoker.HttpServiceProxyFactory

@Configuration
class HeymoaAiApiConfig {
    /** factory는 [HeymoaAiRequestFactory]가 준다 — HTTP/1.1 고정 이유가 거기 적혀 있다. */
    @Bean
    fun heymoaAiApi(
        builder: RestClient.Builder,
        properties: AnalysisProperties,
        requestFactory: ClientHttpRequestFactory,
    ): HeymoaAiApi {
        val restClient = builder
            .baseUrl(properties.ai.baseUrl.toString())
            .requestFactory(requestFactory)
            .build()
        return HttpServiceProxyFactory.builderFor(RestClientAdapter.create(restClient))
            .build()
            .createClient(HeymoaAiApi::class.java)
    }
}
```

기존 테스트 `HeymoaAiApiTest`가 `heymoaAiApi(builder, properties)`를 2인자로 부르므로 같이 고친다 — 그 테스트는 `MockRestServiceServer`가 factory를 대체하므로 `SimpleClientHttpRequestFactory()`를 넘긴다.

- [ ] **Step 5: 테스트가 통과하는지 확인한다**

Run: `./gradlew test --tests "com.heymoa.analysis.infra.ai.*"`
Expected: PASS (신규 IT + 기존 `HeymoaAiApiTest`)

- [ ] **Step 6: 커밋**

```bash
git add src/main/kotlin/com/heymoa/analysis/infra/ai src/test/kotlin/com/heymoa/analysis/infra/ai
git commit -m "fix: heymoa-ai 호출을 HTTP/1.1로 고정해 본문 유실을 막는다"
```

---

### Task 2: 도구 승인 재개 클라이언트에도 적용

**Files:**
- Modify: `src/main/kotlin/com/heymoa/agentchat/infra/ai/AgentChatApprovalClient.kt`
- Test: `src/test/kotlin/com/heymoa/agentchat/infra/ai/AgentChatApprovalClientIT.kt`

**Interfaces:**
- Consumes: Task 1의 `ClientHttpRequestFactory` 빈

- [ ] **Step 1: 실패하는 테스트를 쓴다**

```kotlin
package com.heymoa.agentchat.infra.ai

import com.heymoa.analysis.infra.ai.AnalysisProperties
import com.heymoa.analysis.infra.ai.HeymoaAiRequestFactory
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.web.client.RestClient
import java.net.URI

/** 승인 재개도 분석과 같은 평문 heymoa-ai 대상이라 같은 결함을 갖는다 (APP-217). */
class AgentChatApprovalClientIT {
    private lateinit var server: MockWebServer

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @AfterEach
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `승인 재개 요청도 본문을 싣는다`() {
        server.enqueue(MockResponse().setResponseCode(204))
        val properties = AnalysisProperties(
            AnalysisProperties.AiProperties(
                baseUrl = URI("http://${server.hostName}:${server.port}"),
                callbackBaseUrl = URI("http://server.test"),
            ),
        )
        val client = AgentChatApprovalClient(
            RestClient.builder(),
            properties,
            HeymoaAiRequestFactory().heymoaAiRequestFactory(),
        )

        assertThat(client.resolve("0HZX2K7M9Q4AB", "0K9GVJT2C4Q1Z", "APPROVE")).isTrue()

        val recorded = server.takeRequest()
        assertThat(recorded.body.readUtf8()).contains("APPROVE")
        assertThat(recorded.getHeader("Upgrade")).isNull()
    }
}
```

- [ ] **Step 2: 테스트가 실패하는지 확인한다**

Run: `./gradlew test --tests "com.heymoa.agentchat.infra.ai.AgentChatApprovalClientIT"`
Expected: FAIL — 생성자 인자 수가 맞지 않는다

- [ ] **Step 3: 클라이언트가 factory를 받게 한다**

`AgentChatApprovalClient`의 생성자에 `requestFactory: ClientHttpRequestFactory`를 추가하고 `.requestFactory(requestFactory)`를 체인에 넣는다. KDoc의 타임아웃 문단 아래에 HTTP/1.1 고정 이유를 한 줄 추가하고 `HeymoaAiRequestFactory`를 링크한다.

```kotlin
@Component
class AgentChatApprovalClient(
    restClientBuilder: RestClient.Builder,
    properties: AnalysisProperties,
    requestFactory: ClientHttpRequestFactory,
) {
    private val restClient = restClientBuilder
        .baseUrl(properties.ai.baseUrl.toString())
        .requestFactory(requestFactory)
        .build()
```

- [ ] **Step 4: 테스트가 통과하는지 확인한다**

Run: `./gradlew test --tests "com.heymoa.agentchat.infra.ai.*"`
Expected: PASS

- [ ] **Step 5: 커밋**

```bash
git add src/main/kotlin/com/heymoa/agentchat/infra/ai/AgentChatApprovalClient.kt src/test/kotlin/com/heymoa/agentchat/infra/ai/AgentChatApprovalClientIT.kt
git commit -m "fix: 도구 승인 재개도 HTTP/1.1 factory를 쓴다"
```

---

### Task 3: 되살아나지 않게 이유를 코드에 남긴다

**Files:**
- Modify: `src/main/kotlin/com/heymoa/agentchat/infra/ai/AgentChatSseClient.kt`
- Modify: `src/test/kotlin/com/heymoa/analysis/infra/ai/HeymoaAiApiTest.kt`

**Interfaces:** 없음 (문서화만)

- [ ] **Step 1: SSE 클라이언트의 factory에 이유를 적는다**

`sseRequestFactory()` 위 주석에 한 문단을 더한다. 지금은 read timeout 이야기만 있어서, 다음 사람이 timeout을 조정하려고 factory를 갈아끼우면 APP-217이 되살아난다.

```kotlin
    /**
     * SSE 전용 factory. read timeout이 일반 REST보다 길어야 해서 auto-config된 것을 안 쓴다.
     *
     * **[SimpleClientHttpRequestFactory]는 HTTP/1.1 전용이고, 그것이 여기서 필수 조건이다
     * (APP-217).** heymoa-ai는 uvicorn(h11)이라 HTTP/2를 못 받는데, JDK `HttpClient`의 기본값은
     * HTTP/2라서 평문 대상에 h2c 업그레이드를 시도하며 본문을 빠뜨린다. factory를 바꾸려면
     * [com.heymoa.analysis.infra.ai.HeymoaAiRequestFactory]처럼 HTTP/1.1을 명시해야 한다.
     */
    private fun sseRequestFactory(): ClientHttpRequestFactory = SimpleClientHttpRequestFactory().apply {
```

- [ ] **Step 2: 기존 단위 테스트에 한계를 적는다**

`HeymoaAiApiTest` 클래스 위에 KDoc을 추가한다.

```kotlin
/**
 * 계약 필드를 지키는 단위 테스트다.
 *
 * **[MockRestServiceServer]는 소켓을 타지 않으므로 프로토콜 수준 결함을 못 잡는다.**
 * 실제로 APP-217(h2c 업그레이드로 본문 유실) 동안 이 테스트는 통과하고 있었다.
 * 소켓이 필요한 검증은 [HeymoaAiApiIT]에 있다.
 */
class HeymoaAiApiTest {
```

- [ ] **Step 3: 전체 검증**

Run: `./gradlew spotlessCheck build`
Expected: PASS

- [ ] **Step 4: 커밋**

```bash
git add src/main/kotlin/com/heymoa/agentchat/infra/ai/AgentChatSseClient.kt src/test/kotlin/com/heymoa/analysis/infra/ai/HeymoaAiApiTest.kt
git commit -m "docs: heymoa-ai 호출에 HTTP/1.1이 필요한 이유를 코드에 남긴다"
```

---

## 배포와 검증

문서·테스트가 아니라 **런타임 동작이 바뀌는 변경**이라 배포 후 프로덕션 확인이 필수다.

- [ ] `dev`에 병합 후 EC2에서 `git pull --ff-only origin dev && ./deploy/app/deploy.sh`
- [ ] CloudWatch `/heymoa/app`에서 `분석 디스패치 실패`가 더 안 나오는지 확인
- [ ] 실제 분석 한 건이 `markRunning` → 콜백 수신까지 가는지 확인
- [ ] heymoa-ai 로그에서 `Unsupported upgrade request` 경고가 멈췄는지 확인
