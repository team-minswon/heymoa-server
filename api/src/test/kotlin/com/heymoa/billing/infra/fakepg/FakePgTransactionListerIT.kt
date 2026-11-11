package com.heymoa.billing.infra.fakepg

import com.heymoa.billing.application.ListTransactionsRequest
import com.heymoa.billing.application.ProviderUnknownReason
import com.heymoa.billing.application.TransactionPageResult
import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.RemoteTransaction
import com.heymoa.common.infra.http.OutboundCallMetrics
import com.heymoa.shared.domain.BillingMode
import com.heymoa.shared.domain.BillingProvider
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.web.client.RestClient
import java.time.Duration
import java.time.Instant

/** 실제 소켓으로 fake PG 거래 목록 어댑터의 요청 모양과 페이지 분류를 본다. */
class FakePgTransactionListerIT {
    private val server = MockWebServer().apply { start() }

    private val lister = FakePgTransactionLister(
        RestClient.builder(),
        FakePgProperties(
            baseUrl = server.url("/").toString().trimEnd('/'),
            secretKey = "test_sk_fake_a",
            readTimeout = Duration.ofMillis(300),
        ),
        OutboundCallMetrics(SimpleMeterRegistry()),
    )

    private val scope = ProviderScope(BillingProvider.FAKE, BillingMode.TEST, "heymoa-fake")

    @AfterEach
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `거래 배열을 페이지로 읽고 마지막 거래 키를 다음 cursor 로 준다`() {
        server.enqueue(json(200, "[$APPROVAL,$CANCEL]"))

        val result = lister.listTransactions(request(startingAfter = "txn_0"))

        assertThat(result).isEqualTo(
            TransactionPageResult.Page(
                listOf(
                    RemoteTransaction("txn_1", "pay_1", "order-1", "DONE", 9_900, "KRW", Instant.parse(AT_1)),
                    RemoteTransaction("txn_2", "pay_1", "order-1", "CANCELED", 9_900, "KRW", Instant.parse(AT_2)),
                ),
                nextCursor = "txn_2",
                exhausted = false,
            ),
        )
        val sent = server.takeRequest()
        assertThat(sent.method).isEqualTo("GET")
        assertThat(sent.requestUrl!!.encodedPath).isEqualTo("/v1/transactions")
        assertThat(sent.requestUrl!!.queryParameter("startDate")).isEqualTo("2026-11-01T00:00:00Z")
        assertThat(sent.requestUrl!!.queryParameter("endDate")).isEqualTo("2026-11-02T00:00:00Z")
        assertThat(sent.requestUrl!!.queryParameter("limit")).isEqualTo("2")
        assertThat(sent.requestUrl!!.queryParameter("startingAfter")).isEqualTo("txn_0")
        assertThat(sent.getHeader("Authorization")).startsWith("Basic ")
    }

    @Test
    fun `빈 배열만 더 없음이고 짧은 페이지는 끝이 아니다`() {
        server.enqueue(json(200, "[$APPROVAL]"))
        server.enqueue(json(200, "[]"))

        assertThat((lister.listTransactions(request()) as TransactionPageResult.Page).exhausted).isFalse()
        assertThat(lister.listTransactions(request())).isEqualTo(TransactionPageResult.Page(emptyList(), null, true))
        assertThat(server.takeRequest().requestUrl!!.queryParameter("startingAfter")).isNull()
    }

    @Test
    fun `원소 하나라도 해석할 수 없으면 페이지 전체를 못 읽은 것이다`() {
        server.enqueue(json(200, """[$APPROVAL,{"transactionKey":"txn_9","status":"DONE"}]"""))

        assertThat(lister.listTransactions(request()))
            .isEqualTo(TransactionPageResult.Unreadable(ProviderUnknownReason.UNREADABLE_RESPONSE))
    }

    @Test
    fun `없는 cursor 는 확정 거절이고 5xx·끊김·타임아웃은 못 읽음이다`() {
        server.enqueue(json(400, """{"code":"INVALID_STARTING_AFTER","message":"없음"}"""))
        server.enqueue(json(500, """{"code":"FAILED_INTERNAL"}"""))
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        server.enqueue(json(200, "[]").setHeadersDelay(1, java.util.concurrent.TimeUnit.SECONDS))

        assertThat(
            lister.listTransactions(request()),
        ).isEqualTo(TransactionPageResult.Rejected("INVALID_STARTING_AFTER"))
        assertThat(lister.listTransactions(request()))
            .isEqualTo(TransactionPageResult.Unreadable(ProviderUnknownReason.SERVER_ERROR))
        assertThat(lister.listTransactions(request())).isInstanceOf(TransactionPageResult.Unreadable::class.java)
        assertThat(lister.listTransactions(request()))
            .isEqualTo(TransactionPageResult.Unreadable(ProviderUnknownReason.TIMEOUT))
    }

    @Test
    fun `다른 상점의 요청은 보내지 않는다`() {
        val other = ProviderScope(BillingProvider.FAKE, BillingMode.TEST, "other-mid")

        assertThat(lister.listTransactions(request().copy(scope = other)))
            .isInstanceOf(TransactionPageResult.Unreadable::class.java)
        assertThat(server.requestCount).isZero()
    }

    private fun request(startingAfter: String? = null) = ListTransactionsRequest(
        scope,
        Instant.parse("2026-11-01T00:00:00Z"),
        Instant.parse("2026-11-02T00:00:00Z"),
        startingAfter,
        2,
    )

    private fun json(status: Int, body: String) =
        MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)

    private companion object {
        const val AT_1 = "2026-11-01T01:00:00.000Z"
        const val AT_2 = "2026-11-01T02:00:00.000Z"
        const val APPROVAL =
            """{"transactionKey":"txn_1","paymentKey":"pay_1","orderId":"order-1","status":"DONE","amount":9900,"currency":"KRW","transactionAt":"$AT_1"}"""
        const val CANCEL =
            """{"transactionKey":"txn_2","paymentKey":"pay_1","orderId":"order-1","status":"CANCELED","amount":9900,"currency":"KRW","transactionAt":"$AT_2"}"""
    }
}
