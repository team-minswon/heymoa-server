package com.heymoa.billing.infra.toss

import com.heymoa.billing.application.BillingProviderRegistry
import com.heymoa.billing.application.CancelCompleted
import com.heymoa.billing.application.CancelLookupResult
import com.heymoa.billing.application.CancelRejected
import com.heymoa.billing.application.CancelRequest
import com.heymoa.billing.application.CancelUnknown
import com.heymoa.billing.application.ChargeApproved
import com.heymoa.billing.application.ChargeDeclined
import com.heymoa.billing.application.ChargeLookupResult
import com.heymoa.billing.application.ChargeRequest
import com.heymoa.billing.application.ChargeUnknown
import com.heymoa.billing.application.DeleteBillingKeyRequest
import com.heymoa.billing.application.DeleteBillingKeyResult
import com.heymoa.billing.application.FindCancelRequest
import com.heymoa.billing.application.FindChargeRequest
import com.heymoa.billing.application.IssueBillingKeyRequest
import com.heymoa.billing.application.IssueBillingKeyResult
import com.heymoa.billing.application.ProviderUnknownReason
import com.heymoa.billing.application.StartRegistrationRequest
import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.SecretText
import com.heymoa.common.infra.http.OutboundCallMetrics
import com.heymoa.shared.domain.BillingMode
import com.heymoa.shared.domain.BillingProvider
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.web.client.RestClient
import tools.jackson.databind.json.JsonMapper
import java.time.Duration
import java.time.Instant
import java.util.Base64

/** 공식 문서의 응답 필드 모양으로 stub 을 만들고 실제 나간 요청과 결과 분류를 본다. 실제 토스 호출은 없다. */
class TossBillingProviderIT {
    private val server = MockWebServer().apply { start() }
    private val mapper = JsonMapper.builder().build()
    private val scope = ProviderScope(BillingProvider.TOSS, BillingMode.TEST, "mid-test")

    @AfterEach
    fun tearDown() = server.shutdown()

    private fun props(
        mode: BillingMode = BillingMode.TEST,
        testCode: String? = null,
        readTimeout: Duration = Duration.ofSeconds(5),
    ) = TossBillingProperties(
        enabled = true,
        baseUrl = server.url("/").toString().trimEnd('/'),
        secretKey = SECRET,
        clientKey = "test_ck_public",
        merchantId = "mid-test",
        mode = mode,
        readTimeout = readTimeout,
        testCode = testCode,
    )

    private fun provider(properties: TossBillingProperties = props()) = TossBillingProvider(
        RestClient.builder(),
        properties,
        OutboundCallMetrics(SimpleMeterRegistry()),
        "https://api.heymoa.test",
    )

    private fun json(status: Int = 200, body: String) = server.enqueue(
        MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body),
    )

    private fun error(status: Int, code: String) = json(status, """{"code":"$code","message":"m"}""")

    private fun take(): RecordedRequest = server.takeRequest()

    private fun payment(
        status: String = "DONE",
        orderId: String = ORDER_ID,
        total: Long = 9900,
        cancels: String = "null",
    ) = """{"paymentKey":"pk_1","orderId":"$orderId","status":"$status","totalAmount":$total,
        "approvedAt":"2026-11-11T10:00:00+09:00","cancels":$cancels}"""

    private fun cancels(vararg amounts: Long, status: String = "DONE") =
        amounts.withIndex().joinToString(prefix = "[", postfix = "]") {
            """{"cancelAmount":${it.value},"cancelReason":"r","canceledAt":"2026-11-12T10:00:00+09:00","transactionKey":"tx_${it.index}","cancelStatus":"$status"}"""
        }

    private fun charge(attempt: String = "k-1") = ChargeRequest(
        scope,
        SecretText(BILLING_KEY),
        CUSTOMER_KEY,
        ORDER_ID,
        "HeyMoa 월 구독",
        9900,
        attempt,
    )

    private fun issue() = IssueBillingKeyRequest(scope, CUSTOMER_KEY, SecretText(AUTH_KEY), "issue-1")

    private fun cancelRequest(amount: Long = 9900) = CancelRequest(scope, "pk_1", amount, "고객 요청", "cancel-1")

    // ── startRegistration ──

    @Test
    fun `빌링키 삭제는 DELETE 경로로 보내고 빈 본문 200 만 Deleted, 그 밖은 문서에 코드가 없어 Unknown 이다`() {
        json(200, "")
        error(404, "NOT_FOUND_BILLING_KEY")
        val request = DeleteBillingKeyRequest(scope, SecretText("bk_secret"))

        assertThat(provider().deleteBillingKey(request)).isEqualTo(DeleteBillingKeyResult.Deleted)
        assertThat(provider().deleteBillingKey(request)).isInstanceOf(DeleteBillingKeyResult.Unknown::class.java)
        val sent = take()
        assertThat(sent.method).isEqualTo("DELETE")
        assertThat(sent.path).isEqualTo("/v1/billing/bk_secret")
        assertThat(sent.getHeader("Authorization"))
            .isEqualTo("Basic " + Base64.getEncoder().encodeToString("$SECRET:".toByteArray()))
    }

    @Test
    fun `등록 시작 값에 공개 값만 있고 시크릿은 없다`() {
        val start = provider().startRegistration(
            StartRegistrationRequest(scope, "setup1", CUSTOMER_KEY, SecretText("state-raw")),
        )

        assertThat(start.redirectUrl).isNull()
        assertThat(
            start.parameters,
        ).containsEntry("clientKey", "test_ck_public").containsEntry("customerKey", CUSTOMER_KEY)
        assertThat(
            start.parameters["successUrl"],
        ).startsWith(
            "https://api.heymoa.test/v1/billing/returns/success?",
        ).contains("setupId=setup1", "state=state-raw")
        assertThat(start.parameters["failUrl"]).startsWith("https://api.heymoa.test/v1/billing/returns/fail?")
        assertThat(start.parameters.values.joinToString()).doesNotContain(SECRET)
    }

    // ── 발급 ──

    @Test
    fun `발급 성공은 빌링키·카드 정보를 돌려주고 요청이 계약대로 나간다`() {
        json(
            body = """{"billingKey":"$BILLING_KEY","customerKey":"$CUSTOMER_KEY","mId":"mid-test",
            "card":{"issuerCode":"11","number":"43301234****123*","cardType":"신용"}}""",
        )

        val result = provider().issueBillingKey(issue())

        assertThat(result).isInstanceOf(IssueBillingKeyResult.Issued::class.java)
        result as IssueBillingKeyResult.Issued
        assertThat(result.billingKey.reveal()).isEqualTo(BILLING_KEY)
        assertThat(result.maskedCard?.issuer).isEqualTo("11")
        val request = take()
        assertThat(request.method).isEqualTo("POST")
        assertThat(request.path).isEqualTo("/v1/billing/authorizations/issue")
        assertThat(
            request.getHeader("Authorization"),
        ).isEqualTo("Basic " + Base64.getEncoder().encodeToString("$SECRET:".toByteArray()))
        assertThat(request.getHeader("Idempotency-Key")).isEqualTo("issue-1")
        assertThat(request.getHeader("TossPayments-Test-Code")).isNull()
        val body = mapper.readTree(request.body.readUtf8())
        assertThat(body.path("authKey").asString()).isEqualTo(AUTH_KEY)
        assertThat(body.path("customerKey").asString()).isEqualTo(CUSTOMER_KEY)
    }

    @Test
    fun `발급 거절은 허용 목록 코드만 Rejected 이고 모르는 코드는 Unknown 이다`() {
        error(400, "INVALID_CARD_NUMBER")
        error(400, "SOMETHING_NEW")
        error(400, "INVALID_BILL_KEY_REQUEST")

        assertThat(provider().issueBillingKey(issue())).isEqualTo(IssueBillingKeyResult.Rejected("INVALID_CARD_NUMBER"))
        assertThat(provider().issueBillingKey(issue())).isInstanceOf(IssueBillingKeyResult.Unknown::class.java)
        assertThat(provider().issueBillingKey(issue())).isInstanceOf(IssueBillingKeyResult.Unknown::class.java)
    }

    @Test
    fun `발급 응답의 customerKey 가 다르면 Unknown 이다`() {
        json(body = """{"billingKey":"$BILLING_KEY","customerKey":"other-customer-key-0000000000"}""")

        assertThat(provider().issueBillingKey(issue())).isInstanceOf(IssueBillingKeyResult.Unknown::class.java)
    }

    // ── 승인 ──

    @Test
    fun `승인 성공은 DONE·주문번호·금액이 맞을 때 Approved 이고 요청이 계약대로 나간다`() {
        json(body = payment())

        val result = provider().charge(charge())

        assertThat(result).isEqualTo(ChargeApproved("pk_1", Instant.parse("2026-11-11T01:00:00Z"), 9900))
        val request = take()
        assertThat(request.path).isEqualTo("/v1/billing/$BILLING_KEY")
        assertThat(request.getHeader("Idempotency-Key")).isEqualTo("k-1")
        assertThat(request.getHeader("TossPayments-Test-Code")).isNull()
        val body = mapper.readTree(request.body.readUtf8())
        assertThat(body.path("customerKey").asString()).isEqualTo(CUSTOMER_KEY)
        assertThat(body.path("amount").asLong()).isEqualTo(9900)
        assertThat(body.path("orderId").asString()).isEqualTo(ORDER_ID)
        assertThat(body.path("orderName").asString()).isEqualTo("HeyMoa 월 구독")
    }

    @Test
    fun `같은 attempt 를 두 번 부르면 같은 Idempotency-Key 와 본문이 나간다`() {
        json(body = payment())
        json(body = payment())
        val p = provider()

        p.charge(charge("same"))
        p.charge(charge("same"))

        val first = take()
        val second = take()
        assertThat(second.getHeader("Idempotency-Key")).isEqualTo(first.getHeader("Idempotency-Key")).isEqualTo("same")
        assertThat(second.body.readUtf8()).isEqualTo(first.body.readUtf8())
    }

    @Test
    fun `카드 거절 허용 목록 코드는 Declined 이다`() {
        error(403, "REJECT_CARD_PAYMENT")

        assertThat(provider().charge(charge())).isEqualTo(ChargeDeclined("REJECT_CARD_PAYMENT"))
    }

    @Test
    fun `허용 목록에 없는 4xx 와 처리 중·서버 오류는 Unknown 이다`() {
        error(400, "DUPLICATED_ORDER_ID")
        error(409, "IDEMPOTENT_REQUEST_PROCESSING")
        error(500, "FAILED_INTERNAL_SYSTEM_PROCESSING")
        error(500, "UNKNOWN_PAYMENT_ERROR")
        error(429, "FORBIDDEN_CONSECUTIVE_REQUEST")
        json(500, "<html>bad gateway</html>")
        val p = provider()

        repeat(6) { assertThat(p.charge(charge())).isInstanceOf(ChargeUnknown::class.java) }
    }

    @Test
    fun `5xx 는 SERVER_ERROR 해석 불가 본문의 200 은 UNREADABLE_RESPONSE 이다`() {
        error(500, "FAILED_CARD_COMPANY_RESPONSE")
        json(body = "not json")
        val p = provider()

        assertThat(p.charge(charge())).isEqualTo(ChargeUnknown(ProviderUnknownReason.SERVER_ERROR))
        assertThat(p.charge(charge())).isEqualTo(ChargeUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE))
    }

    @Test
    fun `읽기 타임아웃은 TIMEOUT 이고 연결 종료는 CONNECTION 이다`() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))

        assertThat(provider(props(readTimeout = Duration.ofMillis(300))).charge(charge()))
            .isEqualTo(ChargeUnknown(ProviderUnknownReason.TIMEOUT))
        assertThat(provider().charge(charge())).isEqualTo(ChargeUnknown(ProviderUnknownReason.CONNECTION))
    }

    @Test
    fun `금액이나 주문번호가 다르거나 DONE 이 아니면 Unknown 이다`() {
        json(body = payment(total = 100))
        json(body = payment(orderId = "other-order"))
        json(body = payment(status = "IN_PROGRESS"))
        val p = provider()

        repeat(3) { assertThat(p.charge(charge())).isInstanceOf(ChargeUnknown::class.java) }
    }

    @Test
    fun `Test-Code 는 설정이 있을 때 승인 요청에만 붙는다`() {
        json(body = payment())
        json(body = payment())
        json(body = payment())

        provider(props(testCode = "REJECT_CARD_PAYMENT")).charge(charge())
        provider(props(testCode = "REJECT_CARD_PAYMENT")).findCharge(FindChargeRequest(scope, ORDER_ID, null))
        provider(props(testCode = " ")).charge(charge())

        assertThat(take().getHeader("TossPayments-Test-Code")).isEqualTo("REJECT_CARD_PAYMENT")
        assertThat(take().getHeader("TossPayments-Test-Code")).isNull()
        assertThat(take().getHeader("TossPayments-Test-Code")).isNull()
    }

    @Test
    fun `LIVE 설정이나 라이브 키면 기동에 실패한다`() {
        assertThatThrownBy { provider(props(mode = BillingMode.LIVE)) }.hasMessageContaining("TEST")
        assertThatThrownBy { provider(props().copy(secretKey = "live_sk_x")) }.hasMessageContaining("테스트 키")
    }

    // ── 조회 ──

    @Test
    fun `승인 조회 DONE 과 취소된 상태는 승인 사실이 있다`() {
        json(body = payment("DONE"))
        json(body = payment("CANCELED", cancels = cancels(9900)))
        json(body = payment("PARTIAL_CANCELED", cancels = cancels(100)))
        val p = provider()

        repeat(3) {
            assertThat(p.findCharge(FindChargeRequest(scope, ORDER_ID, null))).isInstanceOf(ChargeApproved::class.java)
        }
        assertThat(take().path).isEqualTo("/v1/payments/orders/$ORDER_ID")
    }

    @Test
    fun `승인 조회 404 는 NotFound 이고 ABORTED 는 Declined 이며 진행 중은 Unknown 이다`() {
        error(404, "NOT_FOUND_PAYMENT")
        json(body = payment("ABORTED"))
        json(body = payment("WAITING_FOR_DEPOSIT"))
        json(404, """{"code":"NEW_404"}""")
        val p = provider()
        val find = FindChargeRequest(scope, ORDER_ID, null)

        assertThat(p.findCharge(find)).isEqualTo(ChargeLookupResult.NotFound)
        assertThat(p.findCharge(find)).isEqualTo(ChargeDeclined("ABORTED"))
        assertThat(p.findCharge(find)).isInstanceOf(ChargeUnknown::class.java)
        assertThat(p.findCharge(find)).isInstanceOf(ChargeUnknown::class.java)
    }

    // ── 취소 ──

    @Test
    fun `취소 성공은 마지막 cancels 항목으로 완료되고 요청이 계약대로 나간다`() {
        json(body = payment("CANCELED", cancels = cancels(9900)))

        val result = provider().cancel(cancelRequest())

        assertThat(result).isEqualTo(CancelCompleted("tx_0", Instant.parse("2026-11-12T01:00:00Z")))
        val request = take()
        assertThat(request.path).isEqualTo("/v1/payments/pk_1/cancel")
        assertThat(request.getHeader("Idempotency-Key")).isEqualTo("cancel-1")
        val body = mapper.readTree(request.body.readUtf8())
        assertThat(body.path("cancelReason").asString()).isEqualTo("고객 요청")
        assertThat(body.path("cancelAmount").asLong()).isEqualTo(9900)
    }

    @Test
    fun `이미 취소됨은 조회로 전액 취소가 확인될 때만 성공이다`() {
        error(400, "ALREADY_CANCELED_PAYMENT")
        json(body = payment("CANCELED", cancels = cancels(9900)))
        error(400, "ALREADY_CANCELED_PAYMENT")
        json(body = payment("DONE"))
        val p = provider()

        assertThat(p.cancel(cancelRequest())).isInstanceOf(CancelCompleted::class.java)
        assertThat(p.cancel(cancelRequest())).isInstanceOf(CancelUnknown::class.java)
    }

    @Test
    fun `부분 취소 상태와 금액 불일치와 거절 코드를 가른다`() {
        json(body = payment("PARTIAL_CANCELED", cancels = cancels(100)))
        json(body = payment("CANCELED", cancels = cancels(5000)))
        error(403, "NOT_CANCELABLE_PAYMENT")
        error(500, "FAILED_REFUND_PROCESS")
        val p = provider()

        assertThat(p.cancel(cancelRequest())).isInstanceOf(CancelUnknown::class.java)
        assertThat(p.cancel(cancelRequest())).isInstanceOf(CancelUnknown::class.java)
        assertThat(p.cancel(cancelRequest())).isEqualTo(CancelRejected("NOT_CANCELABLE_PAYMENT"))
        assertThat(p.cancel(cancelRequest())).isEqualTo(CancelUnknown(ProviderUnknownReason.SERVER_ERROR))
    }

    @Test
    fun `취소 조회는 CANCELED 만 완료로 보고 DONE·404 는 NotFound 부분 취소는 Unknown 이다`() {
        json(body = payment("CANCELED", cancels = cancels(9900)))
        json(body = payment("DONE"))
        error(404, "NOT_FOUND_PAYMENT")
        json(body = payment("PARTIAL_CANCELED", cancels = cancels(100)))
        val p = provider()
        val find = FindCancelRequest(scope, "pk_1", 9900)

        assertThat(p.findCancel(find)).isEqualTo(CancelCompleted("tx_0", Instant.parse("2026-11-12T01:00:00Z")))
        assertThat(p.findCancel(find)).isEqualTo(CancelLookupResult.NotFound)
        assertThat(p.findCancel(find)).isEqualTo(CancelLookupResult.NotFound)
        assertThat(p.findCancel(find)).isInstanceOf(CancelUnknown::class.java)
        assertThat(take().path).isEqualTo("/v1/payments/pk_1")
    }

    @Test
    fun `취소 조회 응답의 취소 금액이 기대와 다르면 결과 불명이다`() {
        // 최초 cancel() 이 Unknown 으로 둔 모순 응답을 복구 조회가 완료로 확정하면 안 된다
        json(body = payment("CANCELED", cancels = cancels(5000)))
        json(body = payment("CANCELED", cancels = cancels(4000, 5900)))
        val p = provider()
        val find = FindCancelRequest(scope, "pk_1", 9900)

        assertThat(p.findCancel(find)).isInstanceOf(CancelUnknown::class.java)
        assertThat(p.findCancel(find)).isInstanceOf(CancelUnknown::class.java)
    }

    // ── codex 리뷰 2회차(APP-1558) ──

    @Test
    fun `429·409·408 은 허용 목록 코드가 실려 와도 결과 불명이다`() {
        val p = provider()
        listOf(429, 409, 408).forEach { status ->
            error(status, "REJECT_CARD_PAYMENT")
            assertThat(p.charge(charge())).isInstanceOf(ChargeUnknown::class.java)
            error(status, "INVALID_CARD_NUMBER")
            assertThat(p.issueBillingKey(issue())).isInstanceOf(IssueBillingKeyResult.Unknown::class.java)
            error(status, "NOT_CANCELABLE_PAYMENT")
            assertThat(p.cancel(cancelRequest())).isInstanceOf(CancelUnknown::class.java)
            error(status, "ALREADY_CANCELED_PAYMENT")
            assertThat(p.cancel(cancelRequest())).isInstanceOf(CancelUnknown::class.java)
        }
    }

    @Test
    fun `허용 코드라도 문서의 HTTP 상태와 다르면 결과 불명이다`() {
        error(400, "REJECT_CARD_PAYMENT")
        error(403, "INVALID_CARD_NUMBER")

        assertThat(provider().charge(charge())).isInstanceOf(ChargeUnknown::class.java)
        assertThat(provider().issueBillingKey(issue())).isInstanceOf(IssueBillingKeyResult.Unknown::class.java)
    }

    @Test
    fun `승인 조회의 실패 상태는 주문번호가 맞을 때만 확정이고 다르거나 없으면 불명이다`() {
        json(body = payment("ABORTED", orderId = "other-order"))
        json(body = """{"paymentKey":"pk_1","status":"EXPIRED"}""")
        json(body = payment("EXPIRED"))
        val p = provider()
        val find = FindChargeRequest(scope, ORDER_ID, null)

        assertThat(p.findCharge(find)).isInstanceOf(ChargeUnknown::class.java)
        assertThat(p.findCharge(find)).isInstanceOf(ChargeUnknown::class.java)
        assertThat(p.findCharge(find)).isEqualTo(ChargeDeclined("EXPIRED"))
    }

    @Test
    fun `취소 조회는 결제키가 다른 응답을 확정으로 쓰지 않는다`() {
        json(body = payment("CANCELED", cancels = cancels(9900)).replace("pk_1", "pk_other"))
        json(body = payment("DONE").replace("pk_1", "pk_other"))
        json(body = payment("CANCELED", cancels = cancels(9900)).replace("pk_1", "pk_other"))
        val p = provider()

        assertThat(p.findCancel(FindCancelRequest(scope, "pk_1", 9900))).isInstanceOf(CancelUnknown::class.java)
        assertThat(p.findCancel(FindCancelRequest(scope, "pk_1", 9900))).isInstanceOf(CancelUnknown::class.java)
        assertThat(p.cancel(cancelRequest())).isInstanceOf(CancelUnknown::class.java)
    }

    @Test
    fun `문서의 무효과 업무 거절 코드는 상태와 함께 확정 거절이다`() {
        val p = provider()
        listOf(
            400 to "NOT_REGISTERED_CARD_COMPANY",
            403 to "EXCEED_MAX_AUTH_COUNT",
            400 to "BELOW_MINIMUM_AMOUNT",
            403 to "KYC_BLOCKED",
        )
            .forEach { (status, code) ->
                error(status, code)
                assertThat(p.charge(charge())).isEqualTo(ChargeDeclined(code))
            }
        listOf(
            403 to "EXCEED_MAX_AUTH_COUNT",
            403 to "REJECT_CARD_COMPANY",
            400 to "INVALID_CARD_PASSWORD",
            400 to "INVALID_BIRTH_DAY_FORMAT",
        )
            .forEach { (status, code) ->
                error(status, code)
                assertThat(p.issueBillingKey(issue())).isEqualTo(IssueBillingKeyResult.Rejected(code))
            }
        listOf(
            403 to "NOT_ALLOWED_PARTIAL_REFUND",
            403 to "NOT_CANCELABLE_PAYMENT_FOR_DORMANT_USER",
            400 to "EXCEED_CANCEL_AMOUNT_DISCOUNT_AMOUNT",
        )
            .forEach { (status, code) ->
                error(status, code)
                assertThat(p.cancel(cancelRequest())).isEqualTo(CancelRejected(code))
            }
    }

    @Test
    fun `다른 scope 의 요청은 전송 없이 결과 불명이다`() {
        val other = ProviderScope(BillingProvider.TOSS, BillingMode.TEST, "other-merchant")
        val p = provider()

        assertThat(
            p.issueBillingKey(issue().copy(scope = other)),
        ).isInstanceOf(IssueBillingKeyResult.Unknown::class.java)
        assertThat(p.charge(charge().copy(scope = other))).isInstanceOf(ChargeUnknown::class.java)
        assertThat(p.findCharge(FindChargeRequest(other, ORDER_ID, null))).isInstanceOf(ChargeUnknown::class.java)
        assertThat(p.cancel(cancelRequest().copy(scope = other))).isInstanceOf(CancelUnknown::class.java)
        assertThat(p.findCancel(FindCancelRequest(other, "pk_1", 9900))).isInstanceOf(CancelUnknown::class.java)
        assertThat(server.requestCount).isZero()
    }

    @Test
    fun `새 계약의 상점 범위는 설정의 상점이고 요청 검증도 같은 값을 본다`() {
        val p = provider()
        assertThat(p.merchantScope).isEqualTo(scope)
        assertThat(BillingProviderRegistry(listOf(p)).contractScopeFor(BillingProvider.TOSS)).isEqualTo(scope)
    }

    @Test
    fun `상점 id 가 비면 어댑터가 뜨지 않는다`() {
        assertThatThrownBy { provider(props().copy(merchantId = "")) }.hasMessageContaining("billing.toss.merchant-id")
    }

    @Test
    fun `재전송 기간은 설정값이다`() {
        assertThat(provider().retryPolicy(scope).window).isEqualTo(Duration.ofDays(14))
    }

    private companion object {
        const val SECRET = "test_sk_dummy_secret"
        const val CUSTOMER_KEY = "customer-key-0123456789abcd"
        const val BILLING_KEY = "bk_dummy_billing"
        const val AUTH_KEY = "auth_dummy"
        const val ORDER_ID = "order-000001"
    }
}
