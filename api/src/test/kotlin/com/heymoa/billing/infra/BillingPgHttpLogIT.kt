package com.heymoa.billing.infra

import com.heymoa.billing.application.ChargeRequest
import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.SecretText
import com.heymoa.billing.infra.fakepg.FakePgBillingProvider
import com.heymoa.billing.infra.fakepg.FakePgProperties
import com.heymoa.billing.infra.toss.TossBillingProperties
import com.heymoa.billing.infra.toss.TossBillingProvider
import com.heymoa.common.infra.http.OutboundCallMetrics
import com.heymoa.common.infra.http.OutboundHttpLoggingInterceptor
import com.heymoa.shared.domain.BillingMode
import com.heymoa.shared.domain.BillingProvider
import com.heymoa.shared.infra.BillingProperties
import com.heymoa.support.log.LogCapture
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.web.client.RestClient
import java.time.Duration

/**
 * 승인 경로 `/v1/billing/{billingKey}` 의 빌링키가 어떤 로그 줄에도 안 남는지 실제 소켓으로 본다. 빌더에는 운영 auto-config 처럼
 * 공용 경계 로그 인터셉터를 미리 걸어 두고, 어댑터가 그것을 빼고 PG 경계 로그(경로 템플릿)를 거는지 확인한다.
 */
class BillingPgHttpLogIT {
    private val server = MockWebServer().apply { start() }
    private val registry = SimpleMeterRegistry()
    private val metrics = OutboundCallMetrics(registry)
    private val baseUrl = server.url("/").toString().trimEnd('/')

    @AfterEach
    fun tearDown() = server.shutdown()

    private fun builder() = RestClient.builder().requestInterceptor(OutboundHttpLoggingInterceptor(metrics))

    @Test
    fun `fake PG 승인 호출의 로그에 빌링키가 없고 경로 템플릿과 지표가 남는다`() {
        val provider = FakePgBillingProvider(
            builder(),
            FakePgProperties(baseUrl = baseUrl, merchantId = "mid-test", readTimeout = Duration.ofMillis(300)),
            BillingProperties(),
            "https://api.heymoa.test",
            metrics,
        )
        server.enqueue(MockResponse().setResponseCode(500))
        // 응답 없음 → 타임아웃 경로의 실패 줄도 본다
        server.enqueue(MockResponse().setBody("{}").setHeadersDelay(2, java.util.concurrent.TimeUnit.SECONDS))

        val lines = capture(FakePgBillingProvider::class) {
            provider.charge(charge(BillingProvider.FAKE))
            provider.charge(charge(BillingProvider.FAKE))
        }

        assertThat(server.takeRequest().path).isEqualTo("/v1/billing/$BILLING_KEY")
        assertThat(lines).noneMatch { it.contains(BILLING_KEY) }
        assertThat(lines).anyMatch {
            it.startsWith("결제 PG 응답 수신:") &&
                it.contains("target=localhost/v1/billing/{billingKey}")
        }
        assertThat(lines).anyMatch { it.startsWith("결제 PG 호출 실패:") }
        assertThat(registry.find(OutboundCallMetrics.CALLS).counters()).isNotEmpty
    }

    @Test
    fun `토스 승인 호출의 로그에 빌링키가 없고 경로 템플릿이 남는다`() {
        val provider = TossBillingProvider(
            builder(),
            TossBillingProperties(
                enabled = true,
                baseUrl = baseUrl,
                secretKey = "test_sk_x",
                clientKey = "test_ck_x",
                merchantId = "mid-test",
            ),
            metrics,
            "https://api.heymoa.test",
        )
        server.enqueue(MockResponse().setResponseCode(500))

        val lines = capture(TossBillingProvider::class) { provider.charge(charge(BillingProvider.TOSS)) }

        assertThat(server.takeRequest().path).isEqualTo("/v1/billing/$BILLING_KEY")
        assertThat(lines).noneMatch { it.contains(BILLING_KEY) }
        assertThat(lines).anyMatch {
            it.startsWith("결제 PG 응답 수신:") &&
                it.contains("target=localhost/v1/billing/{billingKey}")
        }
    }

    private fun capture(adapter: kotlin.reflect.KClass<*>, block: () -> Unit): List<String> {
        val captures =
            listOf(
                LogCapture(OutboundHttpLoggingInterceptor::class),
                LogCapture(BillingPgHttpLog::class),
                LogCapture(adapter),
            )
        try {
            block()
            return captures.flatMap { it.messages() }
        } finally {
            captures.forEach { it.close() }
        }
    }

    private fun charge(provider: BillingProvider) = ChargeRequest(
        ProviderScope(provider, BillingMode.TEST, "mid-test"),
        SecretText(BILLING_KEY),
        "cus_1",
        "order-1",
        "월 구독",
        9_900,
        "idem-1",
    )

    private companion object {
        const val BILLING_KEY = "bk_secret_in_path_42"
    }
}
