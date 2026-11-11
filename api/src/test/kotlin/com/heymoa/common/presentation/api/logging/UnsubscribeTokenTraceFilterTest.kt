package com.heymoa.common.presentation.api.logging

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import io.opentelemetry.sdk.trace.SdkTracerProvider
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor
import org.springframework.mock.web.MockFilterChain
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse

/** 에이전트가 서버 스팬에 실은 `url.query` 를 수신거부 경로에서만 덮어쓰는가. 에이전트 대신 SDK 스팬을 현재 스팬으로 둔다. */
class UnsubscribeTokenTraceFilterTest :
    DescribeSpec({
        val exporter = InMemorySpanExporter.create()
        val tracer = SdkTracerProvider.builder().addSpanProcessor(
            SimpleSpanProcessor.create(exporter),
        ).build().get("test")
        val filter = UnsubscribeTokenTraceFilter()

        fun queryAfter(path: String): String? {
            exporter.reset()
            val span = tracer.spanBuilder("server").startSpan()
                .setAttribute(UnsubscribeTokenTraceFilter.URL_QUERY, "t=1.secret.sig")
            span.makeCurrent().use {
                filter.doFilter(
                    MockHttpServletRequest("POST", path).apply { queryString = "t=1.secret.sig" },
                    MockHttpServletResponse(),
                    MockFilterChain(),
                )
            }
            span.end()
            return exporter.finishedSpanItems.single().attributes.get(UnsubscribeTokenTraceFilter.URL_QUERY)
        }

        it("수신거부 경로의 스팬에는 토큰 대신 REDACTED 가 남는다") {
            queryAfter("/v1/mail/unsubscribe") shouldBe "t=REDACTED"
        }

        it("결제 카드 인증 callback 경로의 스팬에는 authKey·state 대신 REDACTED 가 남는다") {
            queryAfter("/v1/billing/returns/success") shouldBe "REDACTED"
            queryAfter("/v1/billing/returns/fail") shouldBe "REDACTED"
        }

        it("다른 경로의 쿼리는 건드리지 않는다") {
            queryAfter("/v1/notes") shouldBe "t=1.secret.sig"
        }
    })
