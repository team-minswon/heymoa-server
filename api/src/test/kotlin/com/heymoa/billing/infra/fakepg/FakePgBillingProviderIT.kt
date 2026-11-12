package com.heymoa.billing.infra.fakepg

import com.heymoa.billing.application.BillingProviderRegistry
import com.heymoa.billing.application.CancelCompleted
import com.heymoa.billing.application.CancelLookupResult
import com.heymoa.billing.application.CancelRequest
import com.heymoa.billing.application.CancelUnknown
import com.heymoa.billing.application.ChargeApproved
import com.heymoa.billing.application.ChargeDeclined
import com.heymoa.billing.application.ChargeLookupResult
import com.heymoa.billing.application.ChargeNotSent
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
import com.heymoa.shared.infra.BillingProperties
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.core.env.StandardEnvironment
import org.springframework.web.client.RestClient
import org.springframework.web.util.UriComponentsBuilder
import java.net.URLDecoder
import java.time.Duration
import java.time.Instant
import java.util.Base64

/** 실제 소켓으로 fake PG 어댑터의 요청 모양과 결과 분류를 본다(실제 fake 서버는 부르지 않는다). */
class FakePgBillingProviderIT {
    private val server = MockWebServer().apply { start() }

    private val provider = FakePgBillingProvider(
        RestClient.builder(),
        FakePgProperties(
            baseUrl = server.url("/").toString().trimEnd('/'),
            secretKey = "test_sk_fake_a",
            readTimeout = Duration.ofMillis(300),
        ),
        BillingProperties(),
        "https://api.heymoa.test",
        OutboundCallMetrics(SimpleMeterRegistry()),
    )

    private val scope = ProviderScope(BillingProvider.FAKE, BillingMode.TEST, "heymoa-fake")

    @AfterEach
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `승인 성공은 요청 모양을 지키고 Approved 로 매핑한다`() {
        server.enqueue(json(200, PAYMENT_DONE))

        val result = provider.charge(charge())

        assertThat(result).isEqualTo(ChargeApproved("pay_1", Instant.parse("2026-11-01T00:00:00.123Z"), 9_900))
        val request = server.takeRequest()
        assertThat(request.method).isEqualTo("POST")
        assertThat(request.path).isEqualTo("/v1/billing/bk_secret")
        assertThat(request.getHeader("Authorization"))
            .isEqualTo("Basic " + Base64.getEncoder().encodeToString("test_sk_fake_a:".toByteArray()))
        // 승인에는 멱등키가 없다(시도마다 한 번만 보낸다)
        assertThat(request.getHeader("Idempotency-Key")).isNull()
        assertThat(request.body.readUtf8())
            .isEqualTo("""{"customerKey":"cus_1","amount":9900,"orderId":"order-1","orderName":"월 구독"}""")
    }

    @Test
    fun `연결을 맺지 못한 승인은 보내지 못했음이고 조회·취소는 결과 불명이다`() {
        val closed = MockWebServer().apply { start() }
        val baseUrl = closed.url("/").toString().trimEnd('/')
        closed.shutdown()
        val refused = FakePgBillingProvider(
            RestClient.builder(),
            FakePgProperties(baseUrl = baseUrl, secretKey = "test_sk_fake_a"),
            BillingProperties(),
            "https://api.heymoa.test",
            OutboundCallMetrics(SimpleMeterRegistry()),
        )

        assertThat(refused.charge(charge())).isEqualTo(ChargeNotSent(ProviderUnknownReason.CONNECTION))
        assertThat(refused.findCharge(find())).isEqualTo(ChargeUnknown(ProviderUnknownReason.CONNECTION))
        assertThat(refused.cancel(cancel())).isEqualTo(CancelUnknown(ProviderUnknownReason.CONNECTION))
    }

    @Test
    fun `빌링키 삭제는 DELETE 로 보내고 200 과 없는 키는 Deleted, 그 밖은 Unknown 이다`() {
        server.enqueue(json(200, "{}"))
        server.enqueue(json(404, """{"code":"NOT_FOUND_BILLING_KEY"}"""))
        server.enqueue(json(500, """{"code":"FAKE_PG_INTERNAL"}"""))
        val request = DeleteBillingKeyRequest(scope, SecretText("bk_secret"))

        assertThat(provider.deleteBillingKey(request)).isEqualTo(DeleteBillingKeyResult.Deleted)
        assertThat(provider.deleteBillingKey(request)).isEqualTo(DeleteBillingKeyResult.Deleted)
        assertThat(provider.deleteBillingKey(request)).isInstanceOf(DeleteBillingKeyResult.Unknown::class.java)
        val sent = server.takeRequest()
        assertThat(sent.method).isEqualTo("DELETE")
        assertThat(sent.path).isEqualTo("/v1/billing/bk_secret")
        assertThat(sent.bodySize).isZero()
    }

    @Test
    fun `카드 거절은 확정 거절이다`() {
        server.enqueue(json(403, """{"code":"REJECT_CARD_PAYMENT","message":"거절"}"""))

        assertThat(provider.charge(charge())).isEqualTo(ChargeDeclined("REJECT_CARD_PAYMENT"))
    }

    @Test
    fun `fake 서버가 장부 변경 전에 내는 승인 4xx 는 확정 거절이고 상태가 다르거나 인증 오류면 Unknown 이다`() {
        server.enqueue(json(400, """{"code":"INVALID_CUSTOMER_KEY"}"""))
        server.enqueue(json(404, """{"code":"NOT_FOUND_BILLING_KEY"}"""))
        server.enqueue(json(400, """{"code":"INVALID_REQUEST"}"""))
        server.enqueue(json(404, """{"code":"INVALID_CUSTOMER_KEY"}"""))
        server.enqueue(json(401, """{"code":"UNAUTHORIZED_KEY"}"""))

        assertThat(provider.charge(charge())).isEqualTo(ChargeDeclined("INVALID_CUSTOMER_KEY"))
        assertThat(provider.charge(charge())).isEqualTo(ChargeDeclined("NOT_FOUND_BILLING_KEY"))
        assertThat(provider.charge(charge())).isEqualTo(ChargeDeclined("INVALID_REQUEST"))
        assertThat(provider.charge(charge())).isInstanceOf(ChargeUnknown::class.java)
        assertThat(provider.charge(charge())).isInstanceOf(ChargeUnknown::class.java)
    }

    @Test
    fun `등록 시작은 외부 호출 없이 fake 인증 페이지 주소에 이 서버의 callback 주소를 싣는다`() {
        val state = "st-+/=&?x"
        val result = provider.startRegistration(
            StartRegistrationRequest(scope, "0HZX2K7M9Q4AD", "cus_1", SecretText(state)),
        )

        val redirect = UriComponentsBuilder.fromUriString(requireNotNull(result.redirectUrl)).build()
        assertThat(redirect.toUriString()).startsWith(server.url("/authorize").toString())
        val query = redirect.queryParams.toSingleValueMap().mapValues { URLDecoder.decode(it.value, Charsets.UTF_8) }
        assertThat(query["customerKey"]).isEqualTo("cus_1")
        val success = UriComponentsBuilder.fromUriString(query.getValue("successUrl")).build()
        assertThat(success.toUriString()).startsWith("https://api.heymoa.test/v1/billing/returns/success?")
        assertThat(URLDecoder.decode(success.queryParams.getFirst("state"), Charsets.UTF_8)).isEqualTo(state)
        assertThat(success.queryParams.getFirst("setupId")).isEqualTo("0HZX2K7M9Q4AD")
        assertThat(query.getValue("failUrl")).startsWith("https://api.heymoa.test/v1/billing/returns/fail?setupId=")
        assertThat(result.parameters).containsExactlyEntriesOf(mapOf("customerKey" to "cus_1"))
        assertThat(server.requestCount).isZero()
    }

    @Test
    fun `응답 없이 연결이 끊기면 Unknown 이다`() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))

        val result = provider.charge(charge())

        assertThat(result).isInstanceOf(ChargeUnknown::class.java)
        assertThat(
            (result as ChargeUnknown).reason,
        ).isIn(ProviderUnknownReason.CONNECTION, ProviderUnknownReason.TIMEOUT)
    }

    @Test
    fun `읽기 타임아웃은 Unknown TIMEOUT 이다`() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))

        assertThat(provider.charge(charge())).isEqualTo(ChargeUnknown(ProviderUnknownReason.TIMEOUT))
    }

    @Test
    fun `500 은 Unknown SERVER_ERROR 이다`() {
        server.enqueue(json(500, """{"code":"FAKE_PG_FAULT"}"""))

        assertThat(provider.charge(charge())).isEqualTo(ChargeUnknown(ProviderUnknownReason.SERVER_ERROR))
    }

    @Test
    fun `해석할 수 없는 본문은 Unknown 이다`() {
        server.enqueue(json(200, "<html>ok</html>"))

        assertThat(provider.charge(charge())).isEqualTo(ChargeUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE))
    }

    @Test
    fun `같은 주문번호의 중복 거절은 원 거래의 성패를 모르니 거절이 아닌 Unknown 이다`() {
        server.enqueue(json(409, """{"code":"DUPLICATED_ORDER_ID"}"""))

        assertThat(provider.charge(charge())).isEqualTo(ChargeUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE))
    }

    @Test
    fun `성공 응답의 금액이나 주문번호가 요청과 다르면 Unknown 이다`() {
        server.enqueue(json(200, PAYMENT_DONE.replace("9900", "100")))
        server.enqueue(json(200, PAYMENT_DONE.replace("order-1", "order-2")))

        assertThat(provider.charge(charge())).isInstanceOf(ChargeUnknown::class.java)
        assertThat(provider.charge(charge())).isInstanceOf(ChargeUnknown::class.java)
    }

    @Test
    fun `조회는 전송 시각의 KST 날짜를 먼저 보고 못 찾으면 다음 날을 본다`() {
        server.enqueue(json(404, """{"code":"NOT_FOUND_PAYMENT"}"""))
        server.enqueue(json(200, PAYMENT_DONE))

        assertThat(provider.findCharge(find())).isInstanceOf(ChargeApproved::class.java)
        // 2026-11-11T14:59:59Z 는 KST 11일 23:59:59 — 자정 경계라 다음 날로 잡혔을 수 있다
        assertThat(server.takeRequest().path).isEqualTo("/v1/payments/orders/order-1?payDate=20261111")
        assertThat(server.takeRequest().path).isEqualTo("/v1/payments/orders/order-1?payDate=20261112")
    }

    @Test
    fun `조회는 첫 날짜에서 찾으면 다음 날을 보지 않고 200 은 DONE 과 CANCELED 모두 승인이다`() {
        server.enqueue(json(200, PAYMENT_DONE))
        server.enqueue(json(200, PAYMENT_DONE.replace("DONE", "CANCELED")))

        assertThat(provider.findCharge(find())).isInstanceOf(ChargeApproved::class.java)
        assertThat(provider.findCharge(find())).isInstanceOf(ChargeApproved::class.java)
        assertThat(server.requestCount).isEqualTo(2)
    }

    @Test
    fun `두 날짜 모두 못 찾으면 NotFound 이고 한 날짜라도 불명이면 Unknown 이다`() {
        server.enqueue(json(404, """{"code":"NOT_FOUND_PAYMENT"}"""))
        server.enqueue(json(404, """{"code":"NOT_FOUND_PAYMENT"}"""))
        server.enqueue(json(500, """{"code":"FAKE_PG_FAULT"}"""))
        server.enqueue(json(404, """{"code":"NOT_FOUND_PAYMENT"}"""))
        server.enqueue(json(404, """{"code":"NOT_FOUND_PAYMENT"}"""))
        server.enqueue(json(500, """{"code":"FAKE_PG_FAULT"}"""))

        assertThat(provider.findCharge(find())).isEqualTo(ChargeLookupResult.NotFound)
        assertThat(provider.findCharge(find())).isEqualTo(ChargeUnknown(ProviderUnknownReason.SERVER_ERROR))
        assertThat(provider.findCharge(find())).isEqualTo(ChargeUnknown(ProviderUnknownReason.SERVER_ERROR))
    }

    @Test
    fun `발급 성공은 빌링키와 카드 표시값을 돌려주고 authKey 를 본문으로 보낸다`() {
        server.enqueue(
            json(
                200,
                """{"billingKey":"bk_1","customerKey":"cus_1","card":{"number":"1234****5678","issuerCode":"11"}}""",
            ),
        )

        val result = provider.issueBillingKey(issue())

        assertThat(result).isInstanceOf(IssueBillingKeyResult.Issued::class.java)
        result as IssueBillingKeyResult.Issued
        assertThat(result.billingKey.reveal()).isEqualTo("bk_1")
        assertThat(result.maskedCard?.number).isEqualTo("1234****5678")
        val request = server.takeRequest()
        assertThat(request.path).isEqualTo("/v1/billing/authorizations/issue")
        assertThat(request.getHeader("Idempotency-Key")).isEqualTo("idem-issue")
        assertThat(request.body.readUtf8()).isEqualTo("""{"authKey":"fake-auth-approve-1","customerKey":"cus_1"}""")
    }

    @Test
    fun `발급 거절은 Rejected 이고 500 은 Unknown 이다`() {
        server.enqueue(json(400, """{"code":"INVALID_CARD_COMPANY","message":"거절"}"""))
        server.enqueue(json(502, "bad gateway"))

        assertThat(provider.issueBillingKey(issue())).isEqualTo(IssueBillingKeyResult.Rejected("INVALID_CARD_COMPANY"))
        assertThat(provider.issueBillingKey(issue()))
            .isEqualTo(IssueBillingKeyResult.Unknown(ProviderUnknownReason.SERVER_ERROR))
    }

    @Test
    fun `취소 성공은 마지막 취소 거래로 매핑한다`() {
        server.enqueue(json(200, PAYMENT_DONE.replace("DONE", "CANCELED").replace("\"cancels\":[]", CANCELS)))

        val result = provider.cancel(cancel())

        assertThat(result).isEqualTo(CancelCompleted("txn_1", Instant.parse("2026-11-02T00:00:00.000Z")))
        // 주문번호 + 원 승인 시각의 KST 날짜 + 금액. 멱등키는 없다
        val request = server.takeRequest()
        assertThat(request.path).isEqualTo("/v1/payments/orders/order-1/cancel")
        assertThat(request.getHeader("Idempotency-Key")).isNull()
        assertThat(request.body.readUtf8())
            .isEqualTo("""{"payDate":"20261101","cancelAmount":9900,"cancelReason":"USER_REQUEST"}""")
    }

    @Test
    fun `이미 취소이거나 못 찾음 거절은 거절로 닫지 않고 조회로 취소가 확인될 때만 성공이다`() {
        server.enqueue(json(409, """{"code":"CANCEL_UNAVAILABLE"}"""))
        server.enqueue(json(200, PAYMENT_DONE.replace("DONE", "CANCELED").replace("\"cancels\":[]", CANCELS)))
        server.enqueue(json(409, """{"code":"CANCEL_UNAVAILABLE"}"""))
        server.enqueue(json(200, PAYMENT_DONE))
        server.enqueue(json(409, """{"code":"CANCEL_UNAVAILABLE"}"""))
        server.enqueue(json(404, """{"code":"NOT_FOUND_PAYMENT"}"""))

        assertThat(provider.cancel(cancel())).isInstanceOf(CancelCompleted::class.java)
        assertThat(provider.cancel(cancel())).isInstanceOf(CancelUnknown::class.java)
        assertThat(provider.cancel(cancel())).isInstanceOf(CancelUnknown::class.java)
        server.takeRequest()
        assertThat(server.takeRequest().path).isEqualTo("/v1/payments/orders/order-1?payDate=20261101")
    }

    @Test
    fun `취소 조회는 취소 전이거나 그 날짜에 없으면 NotFound 이다`() {
        server.enqueue(json(200, PAYMENT_DONE))
        server.enqueue(json(404, """{"code":"NOT_FOUND_PAYMENT"}"""))
        val find = FindCancelRequest(scope, "order-1", APPROVED_AT, 9_900)

        assertThat(provider.findCancel(find)).isEqualTo(CancelLookupResult.NotFound)
        assertThat(provider.findCancel(find)).isEqualTo(CancelLookupResult.NotFound)
        assertThat(server.takeRequest().path).isEqualTo("/v1/payments/orders/order-1?payDate=20261101")
    }

    @Test
    fun `취소 조회 응답의 취소 금액이 기대와 다르면 결과 불명이다`() {
        server.enqueue(
            json(
                200,
                PAYMENT_DONE.replace("DONE", "CANCELED").replace("\"cancels\":[]", CANCELS.replace("9900", "5000")),
            ),
        )

        assertThat(
            provider.findCancel(FindCancelRequest(scope, "order-1", APPROVED_AT, 9_900)),
        ).isInstanceOf(CancelUnknown::class.java)
    }

    @Test
    fun `카드 발급의 재전송 기간은 설정값을 그대로 돌려준다`() {
        assertThat(provider.retryPolicy(scope).window).isEqualTo(Duration.ofDays(14))
    }

    @Test
    fun `429·409 에 거절 코드가 실려 와도 결과 불명이다`() {
        server.enqueue(json(429, """{"code":"REJECT_CARD_PAYMENT"}"""))
        server.enqueue(json(409, """{"code":"REJECT_CARD_PAYMENT"}"""))

        assertThat(provider.charge(charge())).isInstanceOf(ChargeUnknown::class.java)
        assertThat(provider.charge(charge())).isInstanceOf(ChargeUnknown::class.java)
    }

    @Test
    fun `다른 scope 의 요청은 전송 없이 결과 불명이다`() {
        val other = ProviderScope(BillingProvider.FAKE, BillingMode.TEST, "other-merchant")

        assertThat(
            provider.issueBillingKey(issue().copy(scope = other)),
        ).isInstanceOf(IssueBillingKeyResult.Unknown::class.java)
        assertThat(provider.charge(charge().copy(scope = other))).isInstanceOf(ChargeUnknown::class.java)
        assertThat(
            provider.findCharge(find().copy(scope = other)),
        ).isInstanceOf(ChargeUnknown::class.java)
        assertThat(provider.cancel(cancel().copy(scope = other))).isInstanceOf(CancelUnknown::class.java)
        assertThat(
            provider.findCancel(FindCancelRequest(other, "order-1", APPROVED_AT, 9_900)),
        ).isInstanceOf(CancelUnknown::class.java)
        assertThat(server.requestCount).isZero()
    }

    @Test
    fun `새 계약의 상점 범위는 설정의 상점이고 요청 검증도 같은 값을 본다`() {
        assertThat(provider.merchantScope).isEqualTo(scope)
        assertThat(BillingProviderRegistry(listOf(provider)).contractScopeFor(BillingProvider.FAKE)).isEqualTo(scope)

        server.enqueue(json(200, PAYMENT_DONE))
        assertThat(
            provider.charge(charge().copy(scope = provider.merchantScope!!)),
        ).isInstanceOf(ChargeApproved::class.java)
    }

    @Test
    fun `상점 id 가 비면 어댑터가 뜨지 않는다`() {
        assertThatThrownBy {
            FakePgBillingProvider(
                RestClient.builder(),
                FakePgProperties(baseUrl = server.url("/").toString(), merchantId = " "),
                BillingProperties(),
                "https://api.heymoa.test",
                OutboundCallMetrics(SimpleMeterRegistry()),
            )
        }.hasMessageContaining("billing.fake.merchant-id")
    }

    @Test
    fun `prod 프로필에서 켜지면 기동을 멈춘다`() {
        assertThatThrownBy {
            FakePgBillingProvider(
                RestClient.builder(),
                FakePgProperties(baseUrl = server.url("/").toString(), merchantId = "mid-test"),
                BillingProperties(),
                "https://api.heymoa.test",
                OutboundCallMetrics(SimpleMeterRegistry()),
                StandardEnvironment().apply { setActiveProfiles("prod") },
            )
        }.hasMessageContaining("prod")
    }

    private fun charge() = ChargeRequest(scope, SecretText("bk_secret"), "cus_1", "order-1", "월 구독", 9_900)

    private fun find() = FindChargeRequest(scope, "order-1", Instant.parse("2026-11-11T14:59:59Z"))

    private fun issue() = IssueBillingKeyRequest(scope, "cus_1", SecretText("fake-auth-approve-1"), "idem-issue")

    private fun cancel() = CancelRequest(scope, "order-1", APPROVED_AT, 9_900, "USER_REQUEST")

    private fun json(status: Int, body: String) =
        MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)

    private companion object {
        val APPROVED_AT: Instant = Instant.parse("2026-11-01T00:00:00.123Z")
        const val PAYMENT_DONE =
            """{"paymentKey":"pay_1","orderId":"order-1","status":"DONE","totalAmount":9900,""" +
                """"approvedAt":"2026-11-01T00:00:00.123Z","currency":"KRW","cancels":[]}"""
        const val CANCELS =
            """"cancels":[{"transactionKey":"txn_1","canceledAt":"2026-11-02T00:00:00.000Z","cancelAmount":9900}]"""
    }
}
