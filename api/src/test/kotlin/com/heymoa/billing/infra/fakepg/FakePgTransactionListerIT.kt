package com.heymoa.billing.infra.fakepg

import com.heymoa.billing.application.TransactionDayResult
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
import java.time.LocalDate

/** 실제 소켓으로 fake PG 거래 목록 어댑터가 한 날을 페이지째 넘겨 읽는지, 도중에 못 읽으면 읽은 데까지와 덜 읽음을 주는지 본다. */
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
    fun `한 날을 여러 페이지로 끝까지 읽어 최신순 그대로 전부를 주고 다음 페이지는 마지막 키로 묻는다`() {
        server.enqueue(json(200, page("$CANCEL", hasMore = true, lastKey = "txn_2")))
        server.enqueue(json(200, page(APPROVAL, hasMore = false, lastKey = "txn_1")))

        val result = lister.listTransactions(scope, DAY)

        assertThat(result).isEqualTo(TransactionDayResult.Complete(listOf(CANCELED, APPROVED)))
        val first = server.takeRequest()
        assertThat(first.method).isEqualTo("GET")
        assertThat(first.requestUrl!!.encodedPath).isEqualTo("/v1/transactions")
        assertThat(first.requestUrl!!.queryParameter("date")).isEqualTo("20261101")
        assertThat(first.requestUrl!!.queryParameter("lastKey")).isNull()
        assertThat(first.getHeader("Authorization")).startsWith("Basic ")
        assertThat(server.takeRequest().requestUrl!!.queryParameter("lastKey")).isEqualTo("txn_2")
    }

    @Test
    fun `읽는 도중 못 읽으면 읽은 데까지와 덜 읽음을 준다`() {
        server.enqueue(json(200, page(CANCEL, hasMore = true, lastKey = "txn_2")))
        server.enqueue(json(500, """{"code":"FAILED_INTERNAL"}"""))

        assertThat(lister.listTransactions(scope, DAY))
            .isEqualTo(TransactionDayResult.Incomplete("SERVER_ERROR", listOf(CANCELED)))
    }

    @Test
    fun `원소 하나라도 해석할 수 없거나 더 있다는데 다음 키가 없으면 덜 읽음이다`() {
        server.enqueue(json(200, page("""$APPROVAL,{"transactionKey":"txn_9","status":"DONE"}""", hasMore = false)))
        server.enqueue(json(200, page(APPROVAL, hasMore = true, lastKey = null)))

        assertThat(lister.listTransactions(scope, DAY))
            .isEqualTo(TransactionDayResult.Incomplete("UNREADABLE_RESPONSE"))
        assertThat(lister.listTransactions(scope, DAY))
            .isEqualTo(TransactionDayResult.Incomplete("NO_LAST_KEY", listOf(APPROVED)))
    }

    @Test
    fun `없는 다음 키 거절·끊김·타임아웃은 덜 읽음이다`() {
        server.enqueue(json(400, """{"code":"INVALID_LAST_KEY","message":"없음"}"""))
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        server.enqueue(json(200, page("", hasMore = false)).setHeadersDelay(1, java.util.concurrent.TimeUnit.SECONDS))

        assertThat(lister.listTransactions(scope, DAY)).isEqualTo(TransactionDayResult.Incomplete("INVALID_LAST_KEY"))
        assertThat(lister.listTransactions(scope, DAY)).isInstanceOf(TransactionDayResult.Incomplete::class.java)
        assertThat(lister.listTransactions(scope, DAY)).isEqualTo(TransactionDayResult.Incomplete("TIMEOUT"))
    }

    @Test
    fun `다음 키가 돌면 페이지 상한에서 덜 읽음으로 멈춘다`() {
        repeat(100) { server.enqueue(json(200, page(APPROVAL, hasMore = true, lastKey = "txn_1"))) }

        val result = lister.listTransactions(scope, DAY)

        assertThat((result as TransactionDayResult.Incomplete).reason).isEqualTo("PAGE_LIMIT")
        assertThat(server.requestCount).isEqualTo(100)
    }

    @Test
    fun `다른 상점의 요청은 보내지 않는다`() {
        val other = ProviderScope(BillingProvider.FAKE, BillingMode.TEST, "other-mid")

        assertThat(lister.listTransactions(other, DAY)).isInstanceOf(TransactionDayResult.Incomplete::class.java)
        assertThat(server.requestCount).isZero()
    }

    private fun page(rows: String, hasMore: Boolean, lastKey: String? = null) =
        """{"transactions":[$rows],"hasMore":$hasMore,"lastKey":${lastKey?.let { "\"$it\"" } ?: "null"}}"""

    private fun json(status: Int, body: String) =
        MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)

    private companion object {
        val DAY: LocalDate = LocalDate.parse("2026-11-01")
        const val AT_1 = "2026-11-01T01:00:00.000Z"
        const val AT_2 = "2026-11-01T02:00:00.000Z"
        const val APPROVAL =
            """{"transactionKey":"txn_1","paymentKey":"pay_1","orderId":"order-1","status":"DONE","amount":9900,"currency":"KRW","transactionAt":"$AT_1"}"""
        const val CANCEL =
            """{"transactionKey":"txn_2","paymentKey":"pay_1","orderId":"order-1","status":"CANCELED","amount":9900,"currency":"KRW","transactionAt":"$AT_2"}"""
        val APPROVED = RemoteTransaction("txn_1", "pay_1", "order-1", "DONE", 9_900, "KRW", Instant.parse(AT_1))
        val CANCELED = RemoteTransaction("txn_2", "pay_1", "order-1", "CANCELED", 9_900, "KRW", Instant.parse(AT_2))
    }
}
