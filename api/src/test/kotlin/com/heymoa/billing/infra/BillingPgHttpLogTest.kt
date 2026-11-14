package com.heymoa.billing.infra

import com.heymoa.common.infra.http.OutboundCallMetrics
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.opentelemetry.api.trace.Span
import io.opentelemetry.context.Context
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import io.opentelemetry.sdk.trace.SdkTracerProvider
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.client.ClientHttpRequestExecution
import org.springframework.mock.http.client.MockClientHttpRequest
import org.springframework.mock.http.client.MockClientHttpResponse
import java.io.IOException
import java.net.URI

/**
 * PG 호출 구간에서 계측이 만드는 클라이언트 스팬이 내보내지지 않는가. 에이전트 대신 SDK tracer(기본 샘플러가 에이전트와 같은
 * 부모 기준)로 `execution` 자리에서 스팬을 만들어 계측을 흉내 낸다.
 */
class BillingPgHttpLogTest {
    private val exporter = InMemorySpanExporter.create()
    private val tracer = SdkTracerProvider.builder()
        .addSpanProcessor(SimpleSpanProcessor.create(exporter))
        .build()
        .get("test")
    private val interceptor = BillingPgHttpLog(OutboundCallMetrics(SimpleMeterRegistry()))
    private val request =
        MockClientHttpRequest(HttpMethod.POST, URI.create("https://pg.test/v1/subscribe/BID-SECRET/payments"))

    private val clientSpanThenOk = ClientHttpRequestExecution { _, _ ->
        tracer.spanBuilder("client").startSpan().end()
        MockClientHttpResponse(ByteArray(0), HttpStatus.OK)
    }

    private fun exportedNames() = exporter.finishedSpanItems.map { it.name }

    @Test
    fun `현재 스팬이 없어도 PG 호출 구간의 스팬은 내보내지 않고 구간 뒤의 스팬은 내보낸다`() {
        interceptor.intercept(request, ByteArray(0), clientSpanThenOk)
        tracer.spanBuilder("after").startSpan().end()

        assertThat(exportedNames()).containsExactly("after")
    }

    @Test
    fun `샘플링된 요청 스팬 안에서도 PG 호출 구간의 스팬은 내보내지 않고 현재 스팬이 돌아온다`() {
        val server = tracer.spanBuilder("server").startSpan()
        server.makeCurrent().use {
            interceptor.intercept(request, ByteArray(0), clientSpanThenOk)

            assertThat(Span.current()).isSameAs(server)
        }
        server.end()

        assertThat(exportedNames()).containsExactly("server")
    }

    @Test
    fun `호출이 예외를 던져도 현재 컨텍스트가 원래대로 돌아온다`() {
        val server = tracer.spanBuilder("server").startSpan()
        server.makeCurrent().use {
            val before = Context.current()

            assertThatThrownBy {
                interceptor.intercept(request, ByteArray(0)) { _, _ -> throw IOException("끊김") }
            }.isInstanceOf(IOException::class.java)
            assertThat(Context.current()).isSameAs(before)
        }
        server.end()
    }
}
