package com.heymoa.billing.infra.nicepay

import com.heymoa.billing.application.BillingKeyIssueResult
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
import com.heymoa.billing.application.NetCancelRequest
import com.heymoa.billing.application.NetCancelResult
import com.heymoa.billing.application.ProviderUnknownReason
import com.heymoa.billing.application.TransactionDayResult
import com.heymoa.billing.domain.CardCredentials
import com.heymoa.billing.domain.MaskedCard
import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.RemoteTransaction
import com.heymoa.billing.domain.SecretText
import com.heymoa.billing.domain.TestPaymentNotice
import com.heymoa.billing.infra.BillingPgHttpLog
import com.heymoa.billing.infra.crypto.BillingSecretProperties
import com.heymoa.common.infra.http.OutboundCallMetrics
import com.heymoa.shared.domain.BillingMode
import com.heymoa.shared.domain.BillingProvider
import com.heymoa.shared.infra.BillingProperties
import com.heymoa.support.log.LogCapture
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.core.env.StandardEnvironment
import org.springframework.web.client.RestClient
import tools.jackson.databind.json.JsonMapper
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpConnectTimeoutException
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class NicepayBillingProviderIT {
    private val server = MockWebServer().apply { start() }
    private val provider = provider(server.url("/").toString().trimEnd('/'))
    private val scope = ProviderScope(BillingProvider.NICEPAY, BillingMode.TEST, CLIENT_KEY)
    private val mapper = JsonMapper.builder().build()

    @AfterEach
    fun tearDown() = server.shutdown()

    @Test
    fun `문서의 A2 암호문 예시를 같은 방식으로 풀면 문서의 평문이 나온다`() {
        assertThat(decrypt(DOC_CIPHERTEXT, DOC_KEY)).isEqualTo(DOC_PLAINTEXT)
    }

    @Test
    fun `빌키 발급은 A2 로 암호화한 encData 와 주문번호를 Basic 인증으로 보내고 새 빌키를 받는다`() {
        server.enqueue(json(ISSUED))

        val result = provider.issueBillingKey(issue())

        assertThat(
            result,
        ).isEqualTo(BillingKeyIssueResult.Issued(SecretText(BID), MaskedCard("신한", "****1111", null)))
        val request = server.takeRequest()
        assertThat(request.method).isEqualTo("POST")
        assertThat(request.path).isEqualTo("/v1/subscribe/regist")
        assertThat(request.getHeader("Authorization"))
            .isEqualTo("Basic " + Base64.getEncoder().encodeToString("$CLIENT_KEY:$SECRET_KEY".toByteArray()))
        val body = mapper.readTree(request.body.readUtf8())
        assertThat(body.properties().map { it.key }).containsExactlyInAnyOrder("encData", "orderId", "encMode")
        assertThat(body["orderId"].asString()).isEqualTo(SETUP_ID)
        assertThat(body["encMode"].asString()).isEqualTo("A2")
        assertThat(decrypt(body["encData"].asString(), SECRET_KEY))
            .isEqualTo("cardNo=$CARD_NUMBER&expYear=30&expMonth=12&idNo=800101&cardPw=12")
    }

    @Test
    fun `문서 예시처럼 대문자 필드로 와도 발급을 읽는다`() {
        server.enqueue(json("""{"ResultCode":"0000","BID":"$BID","CardName":"[신한]","orderId":"$SETUP_ID"}"""))

        assertThat(provider.issueBillingKey(issue())).isInstanceOf(BillingKeyIssueResult.Issued::class.java)
    }

    @Test
    fun `카드사 거절 코드만 발급 거절이고 상점 설정 오류·주문번호 중복·5xx 는 결과 불명이다`() {
        server.enqueue(json(failure("3011", SETUP_ID)))
        server.enqueue(json(failure("F117", SETUP_ID)))
        server.enqueue(json(failure("A127", SETUP_ID)))
        server.enqueue(MockResponse().setResponseCode(502))

        val lines = capture {
            assertThat(provider.issueBillingKey(issue())).isEqualTo(BillingKeyIssueResult.Rejected("3011"))
            assertThat(provider.issueBillingKey(issue())).isInstanceOf(BillingKeyIssueResult.Unknown::class.java)
            assertThat(provider.issueBillingKey(issue())).isInstanceOf(BillingKeyIssueResult.Unknown::class.java)
            assertThat(provider.issueBillingKey(issue()))
                .isEqualTo(BillingKeyIssueResult.Unknown(ProviderUnknownReason.SERVER_ERROR))
        }

        assertThat(lines).anyMatch { it.startsWith("나이스페이 상점 설정 오류 응답:") && it.contains("errorCode=F117") }
    }

    @Test
    fun `빌키 승인은 빌키 경로에 일시불로 보내고 paid 만 승인이다`() {
        server.enqueue(json(PAID))

        val result = provider.charge(charge())

        assertThat(result).isEqualTo(ChargeApproved(TID, Instant.parse("2026-11-11T09:41:25Z"), 24_900, RECEIPT_URL))
        val request = server.takeRequest()
        assertThat(request.method).isEqualTo("POST")
        assertThat(request.path).isEqualTo("/v1/subscribe/$BID/payments")
        assertThat(request.body.readUtf8()).isEqualTo(
            """{"orderId":"$ORDER_ID","amount":24900,"goodsName":"월 구독","cardQuota":"0","useShopInterest":false}""",
        )
    }

    @Test
    fun `매출전표 주소는 https 이고 200자 이하일 때만 싣는다`() {
        val long = "https://npg.nicepay.co.kr/" + "a".repeat(200)
        listOf("http://npg.nicepay.co.kr/receipt", "", long).forEach {
            server.enqueue(json(PAID.replace(RECEIPT_URL, it)))
        }

        repeat(3) { assertThat((provider.charge(charge()) as ChargeApproved).receiptUrl).isNull() }
    }

    @Test
    fun `카드사 거절은 확정 거절이고 주문번호 중복 세 코드는 결과 불명이다`() {
        server.enqueue(json(failure("3095")))
        listOf("P015", "U112", "A127").forEach { server.enqueue(json(failure(it))) }

        assertThat(provider.charge(charge())).isEqualTo(ChargeDeclined("3095", retryable = true))
        repeat(3) { assertThat(provider.charge(charge())).isInstanceOf(ChargeUnknown::class.java) }
    }

    @Test
    fun `빌키가 없거나 지워졌다는 승인 실패는 확정 거절이다`() {
        val codes = listOf("U309", "U115", "A124", "A125", "A126", "A223")
        codes.forEach {
            server.enqueue(
                json(
                    PAID.replace("\"resultCode\":\"0000\"", "\"resultCode\":\"$it\"")
                        .replace("\"paid\"", "\"failed\"")
                        .replace("\"failedAt\":\"0\"", "\"failedAt\":\"2026-11-13T10:00:00.000+0900\""),
                ),
            )
        }

        codes.forEach { assertThat(provider.charge(charge())).isEqualTo(ChargeDeclined(it, keyMissing = true)) }
    }

    @Test
    fun `승인의 응답 시간 초과는 결과 불명이고 연결 거부는 보내지 못했음이다`() {
        val slow = provider(server.url("/").toString().trimEnd('/'), readTimeout = Duration.ofMillis(300))
        server.enqueue(json(PAID).setHeadersDelay(2, TimeUnit.SECONDS))
        assertThat(slow.charge(charge())).isEqualTo(ChargeUnknown(ProviderUnknownReason.TIMEOUT))

        val closed = MockWebServer().apply { start() }
        val refused = provider(closed.url("/").toString().trimEnd('/'))
        closed.shutdown()
        assertThat(refused.charge(charge())).isEqualTo(ChargeNotSent(ProviderUnknownReason.CONNECTION))
        assertThat(refused.issueBillingKey(issue())).isInstanceOf(BillingKeyIssueResult.Unknown::class.java)
    }

    @Test
    fun `승인의 연결 시간 초과도 연결을 맺지 못한 것이라 보내지 못했음이다`() {
        // 192.0.2.1 은 문서용 주소(RFC 5737)라 연결이 맺어지지 않습니다. 바깥 경로가 없는 환경은 곧바로 실패하므로 건너뜁니다
        val unroutable = "http://192.0.2.1:81"
        assumeTrue(connectTimesOut(unroutable))
        val timedOut = provider(unroutable, connectTimeout = Duration.ofMillis(300))

        assertThat(timedOut.charge(charge())).isEqualTo(ChargeNotSent(ProviderUnknownReason.CONNECTION))
    }

    @Test
    fun `승인을 보낸 뒤 응답 없이 끊기면 보내지 못했음이 아니라 결과 불명이고 다시 보내지 않는다`() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        server.enqueue(json(PAID))

        val result = provider.charge(charge())

        assertThat(result).isInstanceOf(ChargeUnknown::class.java)
        assertThat(server.takeRequest().path).isEqualTo("/v1/subscribe/$BID/payments")
        assertThat(server.requestCount).isEqualTo(1)
    }

    @Test
    fun `빌키 발급을 보낸 뒤 응답 없이 끊기면 결과 불명이고 다시 보내지 않는다`() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        server.enqueue(json(ISSUED))

        assertThat(provider.issueBillingKey(issue())).isInstanceOf(BillingKeyIssueResult.Unknown::class.java)
        assertThat(server.takeRequest().path).isEqualTo("/v1/subscribe/regist")
        assertThat(server.requestCount).isEqualTo(1)
    }

    @Test
    fun `취소를 보낸 뒤 응답 없이 끊기면 결과 불명이고 취소를 다시 보내지 않는다`() {
        server.enqueue(json(PAID))
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        server.enqueue(json(CANCELLED))

        val result = provider.cancel(CancelRequest(scope, ORDER_ID, APPROVED_AT, 24_900, "USER_REQUESTED", TID))

        assertThat(result).isInstanceOf(CancelUnknown::class.java)
        assertThat(server.takeRequest().path).isEqualTo("/v1/payments/find/$ORDER_ID?orderDate=20261111")
        assertThat(server.takeRequest().path).isEqualTo("/v1/payments/$TID/cancel")
        assertThat(server.requestCount).isEqualTo(2)
    }

    @Test
    fun `승인 응답이 paid 여도 주문번호나 금액이 요청과 다르면 승인으로 읽지 않고 결과 불명이다`() {
        server.enqueue(json(PAID.replace("\"orderId\":\"$ORDER_ID\"", "\"orderId\":\"hm-other\"")))
        server.enqueue(json(PAID.replace("\"amount\":24900", "\"amount\":9900")))

        repeat(2) {
            assertThat(provider.charge(charge()))
                .isEqualTo(ChargeUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE))
        }
        assertThat(server.requestCount).isEqualTo(2)
    }

    @Test
    fun `승인 조회는 주문일자를 KST 로 싣고 자정 경계면 다음 날도 본다`() {
        server.enqueue(json(failure("A118")))
        server.enqueue(json(PAID))
        val sentAt = Instant.parse("2026-11-11T14:59:59Z")

        val result = provider.findCharge(FindChargeRequest(scope, ORDER_ID, sentAt))

        assertThat(result).isEqualTo(ChargeApproved(TID, Instant.parse("2026-11-11T09:41:25Z"), 24_900, RECEIPT_URL))
        assertThat(server.takeRequest().path).isEqualTo("/v1/payments/find/$ORDER_ID?orderDate=20261111")
        assertThat(server.takeRequest().path).isEqualTo("/v1/payments/find/$ORDER_ID?orderDate=20261112")
    }

    @Test
    fun `승인 조회는 전송일과 다음 날에 없으면 전날을 보고 거기 승인이 있으면 승인으로 확정한다`() {
        server.enqueue(notFound())
        server.enqueue(notFound())
        server.enqueue(json(PAID))
        val sentAt = Instant.parse("2026-11-11T15:00:05Z")

        val result = provider.findCharge(FindChargeRequest(scope, ORDER_ID, sentAt))

        assertThat(result).isEqualTo(ChargeApproved(TID, Instant.parse("2026-11-11T09:41:25Z"), 24_900, RECEIPT_URL))
        assertThat(server.takeRequest().path).isEqualTo("/v1/payments/find/$ORDER_ID?orderDate=20261112")
        assertThat(server.takeRequest().path).isEqualTo("/v1/payments/find/$ORDER_ID?orderDate=20261113")
        assertThat(server.takeRequest().path).isEqualTo("/v1/payments/find/$ORDER_ID?orderDate=20261111")
    }

    @Test
    fun `승인 조회는 세 날짜 모두 404 U107 일 때만 없음이고 하나라도 다른 답이면 결과 불명이다`() {
        repeat(3) { server.enqueue(notFound()) }
        assertThat(
            provider.findCharge(FindChargeRequest(scope, ORDER_ID, SENT_AT)),
        ).isEqualTo(ChargeLookupResult.NotFound)

        server.enqueue(notFound())
        server.enqueue(notFound())
        server.enqueue(MockResponse().setResponseCode(500))
        assertThat(provider.findCharge(FindChargeRequest(scope, ORDER_ID, SENT_AT)))
            .isEqualTo(ChargeUnknown(ProviderUnknownReason.SERVER_ERROR))

        server.enqueue(notFound("U104"))
        server.enqueue(notFound())
        server.enqueue(json(failure("U107")))
        assertThat(
            provider.findCharge(FindChargeRequest(scope, ORDER_ID, SENT_AT)),
        ).isInstanceOf(ChargeUnknown::class.java)
        assertThat(server.requestCount).isEqualTo(9)
    }

    @Test
    fun `승인 조회는 없음과 불명이 섞여도 유효한 승인이 있으면 승인이다`() {
        server.enqueue(MockResponse().setResponseCode(500))
        server.enqueue(notFound())
        server.enqueue(json(PAID))

        assertThat(provider.findCharge(FindChargeRequest(scope, ORDER_ID, SENT_AT)))
            .isEqualTo(ChargeApproved(TID, Instant.parse("2026-11-11T09:41:25Z"), 24_900, RECEIPT_URL))
    }

    @Test
    fun `승인 조회의 failed 는 확정 실패이고 세 날 모두 못 찾으면 결과 불명이다`() {
        server.enqueue(json(PAID.replace("\"paid\"", "\"failed\"")))
        assertThat(provider.findCharge(FindChargeRequest(scope, ORDER_ID, SENT_AT)))
            .isEqualTo(ChargeDeclined("PAYMENT_FAILED"))

        repeat(3) { server.enqueue(json(failure("A118"))) }
        assertThat(
            provider.findCharge(FindChargeRequest(scope, ORDER_ID, SENT_AT)),
        ).isInstanceOf(ChargeUnknown::class.java)
        assertThat(server.requestCount).isEqualTo(4)
    }

    @Test
    fun `전액 취소는 주문번호 조회로 얻은 tid 로 보내고 취소된 거래를 완료로 읽는다`() {
        server.enqueue(json(PAID))
        server.enqueue(json(CANCELLED))

        val result = provider.cancel(CancelRequest(scope, ORDER_ID, APPROVED_AT, 24_900, "USER_REQUESTED", TID))

        assertThat(result).isEqualTo(CancelCompleted(CANCEL_TID, Instant.parse("2026-11-12T01:00:00Z")))
        assertThat(server.takeRequest().path).isEqualTo("/v1/payments/find/$ORDER_ID?orderDate=20261111")
        val cancel = server.takeRequest()
        assertThat(cancel.path).isEqualTo("/v1/payments/$TID/cancel")
        assertThat(cancel.body.readUtf8()).isEqualTo("""{"reason":"USER_REQUESTED","orderId":"$ORDER_ID"}""")
    }

    @Test
    fun `샌드박스처럼 취소 응답에 cancelledTid 가 없거나 null 이면 cancels 의 마지막 tid 를 취소 거래 키로 읽는다`() {
        // 샌드박스 실제 호출에서 취소 응답의 cancelledTid 는 null 이었습니다
        val noKey = CANCELLED.replace("\"cancelledTid\":\"$CANCEL_TID\",", "")
            .replace("\"cancelledAt\":\"2026-11-12T10:00:00.000+0900\",", "")
            .replace(
                """"cancels":[""",
                """"cancels":[{"tid":"$OTHER_TID","cancelledAt":"2026-11-11T19:00:00.000+0900"},""",
            )
        listOf(CANCELLED.replace("\"cancelledTid\":\"$CANCEL_TID\"", "\"cancelledTid\":null"), noKey).forEach {
            server.enqueue(json(PAID))
            server.enqueue(json(it))
        }

        repeat(2) {
            assertThat(provider.cancel(CancelRequest(scope, ORDER_ID, APPROVED_AT, 24_900, "USER_REQUESTED", TID)))
                .isEqualTo(CancelCompleted(CANCEL_TID, Instant.parse("2026-11-12T01:00:00Z")))
        }
        assertThat(server.requestCount).isEqualTo(4)
    }

    @Test
    fun `취소 응답을 모르면 조회로 확정하고 아직 결제 상태면 결과 불명이다`() {
        server.enqueue(json(PAID))
        server.enqueue(MockResponse().setResponseCode(500))
        server.enqueue(json(PAID))

        assertThat(provider.cancel(CancelRequest(scope, ORDER_ID, APPROVED_AT, 24_900, "USER_REQUESTED", TID)))
            .isInstanceOf(CancelUnknown::class.java)
    }

    @Test
    fun `승인 조회가 전액 취소된 거래를 찾으면 취소 표시를, 부분 취소된 거래면 부분 취소 표시를 단 승인이다`() {
        server.enqueue(json(CANCELLED))
        server.enqueue(json(PAID.replace("\"paid\"", "\"partialCancelled\"")))

        assertThat(provider.findCharge(FindChargeRequest(scope, ORDER_ID, SENT_AT)))
            .isEqualTo(ChargeApproved(TID, APPROVED_AT, 24_900, canceled = true))
        val partial = provider.findCharge(FindChargeRequest(scope, ORDER_ID, SENT_AT)) as ChargeApproved
        assertThat(partial.partiallyCanceled).isTrue()
        assertThat(partial.canceled).isFalse()
    }

    @Test
    fun `망취소는 주문번호만 Basic 인증으로 보내고 샌드박스의 세 답을 취소·이미 취소·없음으로 읽는다`() {
        server.enqueue(json(CANCELLED))
        server.enqueue(json(failure("2015")))
        server.enqueue(notFound())
        val request = NetCancelRequest(scope, ORDER_ID)

        assertThat(provider.netCancel(request)).isEqualTo(NetCancelResult.Canceled)
        assertThat(provider.netCancel(request)).isEqualTo(NetCancelResult.AlreadyCanceled)
        assertThat(provider.netCancel(request)).isEqualTo(NetCancelResult.NotFound)
        val sent = server.takeRequest()
        assertThat(sent.method).isEqualTo("POST")
        assertThat(sent.path).isEqualTo("/v1/payments/netcancel")
        assertThat(sent.getHeader("Authorization"))
            .isEqualTo("Basic " + Base64.getEncoder().encodeToString("$CLIENT_KEY:$SECRET_KEY".toByteArray()))
        assertThat(sent.body.readUtf8()).isEqualTo("""{"orderId":"$ORDER_ID"}""")
    }

    @Test
    fun `망취소의 시간 초과·5xx·유효 시간 초과·다른 코드는 결과 불명이다`() {
        val slow = provider(server.url("/").toString().trimEnd('/'), readTimeout = Duration.ofMillis(200))
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        server.enqueue(MockResponse().setResponseCode(500))
        server.enqueue(json(failure("2020")))
        server.enqueue(notFound("U104"))
        val request = NetCancelRequest(scope, ORDER_ID)

        assertThat(slow.netCancel(request)).isEqualTo(NetCancelResult.Unknown(ProviderUnknownReason.TIMEOUT))
        assertThat(provider.netCancel(request)).isEqualTo(NetCancelResult.Unknown(ProviderUnknownReason.SERVER_ERROR))
        assertThat(provider.netCancel(request)).isInstanceOf(NetCancelResult.Unknown::class.java)
        assertThat(provider.netCancel(request)).isInstanceOf(NetCancelResult.Unknown::class.java)
    }

    @Test
    fun `이미 전액 취소된 결제의 취소는 취소를 보내지 않고 완료로 확정한다`() {
        server.enqueue(json(CANCELLED))

        assertThat(provider.cancel(CancelRequest(scope, ORDER_ID, APPROVED_AT, 24_900, "CANCELED_AT_PG", TID)))
            .isEqualTo(CancelCompleted(CANCEL_TID, Instant.parse("2026-11-12T01:00:00Z")))
        assertThat(server.requestCount).isEqualTo(1)
    }

    @Test
    fun `취소 직전 다시 조회한 거래 번호가 기록된 결제 키와 다르면 취소를 보내지 않고 결과 불명이다`() {
        server.enqueue(json(PAID.replace("\"tid\":\"$TID\"", "\"tid\":\"$OTHER_TID\"")))
        server.enqueue(json(CANCELLED.replace("\"tid\":\"$TID\"", "\"tid\":\"$OTHER_TID\"")))

        repeat(2) {
            assertThat(provider.cancel(CancelRequest(scope, ORDER_ID, APPROVED_AT, 24_900, "USER_REQUESTED", TID)))
                .isInstanceOf(CancelUnknown::class.java)
        }
        repeat(2) {
            assertThat(server.takeRequest().path).isEqualTo("/v1/payments/find/$ORDER_ID?orderDate=20261111")
        }
        assertThat(server.requestCount).isEqualTo(2)
    }

    @Test
    fun `취소 조회와 취소 응답 뒤 확인 조회도 거래 번호가 기록된 결제 키와 다르면 완료로 읽지 않는다`() {
        val foreign = CANCELLED.replace("\"tid\":\"$TID\"", "\"tid\":\"$OTHER_TID\"")
        server.enqueue(json(foreign))
        server.enqueue(json(PAID))
        server.enqueue(json(failure("2015")))
        server.enqueue(json(foreign))

        assertThat(provider.findCancel(FindCancelRequest(scope, ORDER_ID, APPROVED_AT, 24_900, TID)))
            .isInstanceOf(CancelUnknown::class.java)
        assertThat(provider.cancel(CancelRequest(scope, ORDER_ID, APPROVED_AT, 24_900, "USER_REQUESTED", TID)))
            .isInstanceOf(CancelUnknown::class.java)
        assertThat(server.requestCount).isEqualTo(4)
    }

    @Test
    fun `조회 뒤 그 사이 취소돼 취소가 이미 취소로 거절되면 조회로 완료를 확정한다`() {
        server.enqueue(json(PAID))
        server.enqueue(json(failure("2015")))
        server.enqueue(json(CANCELLED))

        assertThat(provider.cancel(CancelRequest(scope, ORDER_ID, APPROVED_AT, 24_900, "USER_REQUESTED", TID)))
            .isEqualTo(CancelCompleted(CANCEL_TID, Instant.parse("2026-11-12T01:00:00Z")))
        assertThat(server.requestCount).isEqualTo(3)
    }

    @Test
    fun `취소 조회는 결제 상태면 아직 취소 아님, 전액 취소면 완료다`() {
        server.enqueue(json(PAID))
        server.enqueue(json(CANCELLED))
        val request = FindCancelRequest(scope, ORDER_ID, APPROVED_AT, 24_900, TID)

        assertThat(provider.findCancel(request)).isEqualTo(CancelLookupResult.NotFound)
        assertThat(provider.findCancel(request)).isInstanceOf(CancelCompleted::class.java)
    }

    @Test
    fun `빌키 삭제는 expire 경로로 보내고 이미 없는 빌키도 지운 것과 같다`() {
        server.enqueue(json("""{"resultCode":"0000","bid":"$BID"}"""))
        server.enqueue(json(failure("A126")))
        server.enqueue(json(failure("9002")))
        val request = DeleteBillingKeyRequest(scope, SecretText(BID))

        assertThat(provider.deleteBillingKey(request)).isEqualTo(DeleteBillingKeyResult.Deleted)
        assertThat(provider.deleteBillingKey(request)).isEqualTo(DeleteBillingKeyResult.Deleted)
        assertThat(provider.deleteBillingKey(request)).isInstanceOf(DeleteBillingKeyResult.Unknown::class.java)
        val sent = server.takeRequest()
        assertThat(sent.path).isEqualTo("/v1/subscribe/$BID/expire")
        assertThat(mapper.readTree(sent.body.readUtf8())["orderId"].asString()).isNotBlank()
    }

    @Test
    fun `로그에 카드번호·비밀번호·빌키·키·encData 가 남지 않는다`() {
        server.enqueue(json(ISSUED))
        server.enqueue(json(PAID))

        val lines = capture {
            provider.issueBillingKey(issue())
            provider.charge(charge())
        }
        val encData = mapper.readTree(server.takeRequest().body.readUtf8())["encData"].asString()

        assertThat(lines).isNotEmpty
        assertThat(lines).noneMatch {
            it.contains(CARD_NUMBER) || it.contains("cardPw") || it.contains(BID) || it.contains(SECRET_KEY) ||
                it.contains(encData)
        }
        assertThat(lines).anyMatch { it.contains("target=localhost/v1/subscribe/{bid}/payments") }
    }

    @Test
    fun `샌드박스는 시험 결제 안내를 선언하고 다른 상점의 요청은 보내지 않는다`() {
        assertThat(provider.merchantScope).isEqualTo(scope)
        assertThat(provider.testPaymentNotice(scope)).isEqualTo(TestPaymentNotice.SIMULATED_NO_CHARGE)
        val other = scope.copy(merchantId = "other")
        assertThat(provider.charge(charge().copy(scope = other))).isInstanceOf(ChargeUnknown::class.java)
        assertThat(
            provider.issueBillingKey(issue().copy(scope = other)),
        ).isInstanceOf(BillingKeyIssueResult.Unknown::class.java)
        assertThat(server.requestCount).isZero()
    }

    @Test
    fun `호스트는 모드로 정한다`() {
        assertThat(NicepayProperties(mode = BillingMode.TEST).host).isEqualTo("https://sandbox-api.nicepay.co.kr")
        assertThat(NicepayProperties(mode = BillingMode.LIVE).host).isEqualTo("https://api.nicepay.co.kr")
    }

    @Test
    fun `빌링키 암호화 설정이 비어 있으면 기동을 멈춘다`() {
        assertThatThrownBy { provider(server.url("/").toString(), secret = BillingSecretProperties()) }
            .hasMessageContaining("billing.secret")
    }

    @Test
    fun `prod 에서 모든 공간을 연 채 TEST 모드면 기동을 멈추고 공간 몇 개만 연 TEST 와 LIVE 는 뜬다`() {
        val prod = StandardEnvironment().apply { setActiveProfiles("prod") }
        val all = BillingProperties(enforcedWorkspaceIds = setOf(BillingProperties.ALL_WORKSPACES))
        val url = server.url("/").toString()

        assertThatThrownBy { provider(url, billing = all, environment = prod) }
            .hasMessageContaining("billing.nicepay.mode")
        provider(url, billing = BillingProperties(enforcedWorkspaceIds = setOf("0R1Q3TMN6P4QY")), environment = prod)
        provider(url, mode = BillingMode.LIVE, billing = all, environment = prod)
        provider(url, billing = all)
    }

    @Test
    fun `거래 목록은 그날을 Basic 인증으로 읽고 paid 는 승인, cancelled 는 승인과 전액 취소로 옮긴다`() {
        server.enqueue(json(listed(row(1, "paid", TID), row(2, "cancelled", OTHER_TID))))

        val result = provider.listTransactions(scope, DAY)

        val at = Instant.parse("2026-11-11T15:00:00Z")
        assertThat(result).isEqualTo(
            TransactionDayResult.Complete(
                listOf(
                    RemoteTransaction("$TID:paid", TID, ORDER_ID, "DONE", 24_900, "KRW", at),
                    RemoteTransaction("$OTHER_TID:paid", OTHER_TID, "hm2", "DONE", 24_900, "KRW", at),
                    RemoteTransaction(OTHER_TID, OTHER_TID, "hm2", "CANCELED", 24_900, "KRW", at),
                ),
            ),
        )
        val request = server.takeRequest()
        assertThat(request.method).isEqualTo("GET")
        assertThat(request.path).isEqualTo("/v1/transactions?date=20261112&limit=500")
        assertThat(request.getHeader("Authorization"))
            .isEqualTo("Basic " + Base64.getEncoder().encodeToString("$CLIENT_KEY:$SECRET_KEY".toByteArray()))
    }

    @Test
    fun `승인한 날 목록에 날을 넘겨 취소된 줄이 오면 승인은 조회한 날로 두어 지문이 그대로이고 취소만 취소일이다`() {
        server.enqueue(json(listed(row(1, "cancelled", OTHER_TID, at = "2026-11-18T00:00:00"))))

        val result = provider.listTransactions(scope, DAY)

        assertThat(result.transactions).containsExactly(
            RemoteTransaction(
                "$OTHER_TID:paid",
                OTHER_TID,
                "hm2",
                "DONE",
                24_900,
                "KRW",
                Instant.parse("2026-11-11T15:00:00Z"),
            ),
            RemoteTransaction(
                OTHER_TID,
                OTHER_TID,
                "hm2",
                "CANCELED",
                24_900,
                "KRW",
                Instant.parse("2026-11-17T15:00:00Z"),
            ),
        )
    }

    @Test
    fun `조회결과 없음은 그날 거래가 없는 것이고 다 읽은 것이다`() {
        server.enqueue(json(EMPTY_DAY))

        assertThat(provider.listTransactions(scope, DAY)).isEqualTo(TransactionDayResult.Complete(emptyList()))
    }

    @Test
    fun `다음 쪽이 있으면 startingSequence 로 이어 읽어 그날을 다 읽는다`() {
        val paged = provider(server.url("/").toString().trimEnd('/'), listPageSize = 1)
        server.enqueue(json(listed(row(1, "paid", TID), hasMore = true, next = 2)))
        server.enqueue(json(listed(row(2, "cancelled", OTHER_TID))))

        val result = paged.listTransactions(scope, DAY)

        assertThat(result).isInstanceOf(TransactionDayResult.Complete::class.java)
        assertThat(result.transactions.map { it.remoteKey })
            .containsExactly("$TID:paid", "$OTHER_TID:paid", OTHER_TID)
        assertThat(server.takeRequest().path).isEqualTo("/v1/transactions?date=20261112&limit=1")
        assertThat(server.takeRequest().path).isEqualTo("/v1/transactions?date=20261112&limit=1&startingSequence=2")
    }

    @Test
    fun `다음 쪽 번호가 앞으로 가지 않으면 멈추고 받은 줄은 넘기되 덜 읽음이다`() {
        val paged = provider(server.url("/").toString().trimEnd('/'), listPageSize = 1)
        server.enqueue(json(listed(row(1, "paid", TID), hasMore = true, next = 0)))
        server.enqueue(json(listed(row(1, "paid", TID), hasMore = true, next = 2)))
        server.enqueue(json(listed(row(2, "paid", OTHER_TID), hasMore = true, next = 2)))

        val stuck = List(2) { paged.listTransactions(scope, DAY) }

        assertThat((stuck[0] as TransactionDayResult.Incomplete).reason).isEqualTo("NO_PROGRESS")
        assertThat(stuck[0].transactions.map { it.remoteKey }).containsExactly("$TID:paid")
        assertThat((stuck[1] as TransactionDayResult.Incomplete).reason).isEqualTo("NO_PROGRESS")
        assertThat(stuck[1].transactions.map { it.remoteKey }).containsExactly("$TID:paid", "$OTHER_TID:paid")
        assertThat(server.requestCount).isEqualTo(3)
    }

    @Test
    fun `쪽 수 상한을 넘기면 그날은 덜 읽음이다`() {
        val paged = provider(server.url("/").toString().trimEnd('/'), listPageSize = 1)
        repeat(21) { server.enqueue(json(listed(row(it + 1, "paid", "$TID$it"), hasMore = true, next = it + 2))) }

        val result = paged.listTransactions(scope, DAY)

        assertThat((result as TransactionDayResult.Incomplete).reason).isEqualTo("PAGE_LIMIT")
        assertThat(result.transactions).hasSize(20)
        assertThat(server.requestCount).isEqualTo(20)
    }

    @Test
    fun `둘째 쪽이 실패하면 첫 쪽 줄은 넘기되 덜 읽음이다`() {
        val paged = provider(server.url("/").toString().trimEnd('/'), listPageSize = 1)
        server.enqueue(json(listed(row(1, "paid", TID), hasMore = true, next = 2)))
        server.enqueue(MockResponse().setResponseCode(503))

        val result = paged.listTransactions(scope, DAY)

        assertThat((result as TransactionDayResult.Incomplete).reason).isEqualTo("SERVER_ERROR")
        assertThat(result.transactions.map { it.remoteKey }).containsExactly("$TID:paid")
        server.takeRequest()
        assertThat(server.takeRequest().path).contains("startingSequence=2")
    }

    @Test
    fun `오류 코드·5xx·시간 초과·해석 불가는 거래 없음이 아니라 덜 읽음이다`() {
        server.enqueue(json("""{"resultCode":"U100","resultMsg":"실패","pagination":null,"transactions":null}"""))
        server.enqueue(json("""{"resultCode":"9999","resultMsg":"조회결과 없음.","pagination":{"count":3}}"""))
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(json("""{"resultCode":"0000","pagination":{"count":1,"hasMore":false},"transactions":null}"""))
        server.enqueue(json(listed(row(1, "paid", TID).replace("\"amount\":24900", "\"amount\":\"24900\""))))
        server.enqueue(json("not json"))

        val reasons = List(6) { (provider.listTransactions(scope, DAY) as TransactionDayResult.Incomplete).reason }

        assertThat(reasons).containsExactly(
            "U100",
            "9999",
            "SERVER_ERROR",
            "UNREADABLE_RESPONSE",
            "UNREADABLE_RESPONSE",
            "UNREADABLE_RESPONSE",
        )

        val slow = provider(server.url("/").toString().trimEnd('/'), readTimeout = Duration.ofMillis(300))
        server.enqueue(json(EMPTY_DAY).setHeadersDelay(2, TimeUnit.SECONDS))
        assertThat(slow.listTransactions(scope, DAY)).isEqualTo(TransactionDayResult.Incomplete("TIMEOUT"))
    }

    @Test
    fun `모르는 상태는 승인·취소로 세지 않고 원문 그대로 넘기며 상태와 건수만 경고한다`() {
        server.enqueue(json(listed(row(1, "partialCancelled", TID), row(2, "failed", OTHER_TID))))

        lateinit var result: TransactionDayResult
        val lines = capture { result = provider.listTransactions(scope, DAY) }

        assertThat(result).isInstanceOf(TransactionDayResult.Complete::class.java)
        assertThat(result.transactions.map { it.remoteKey to it.status })
            .containsExactly("$TID:partialCancelled" to "partialCancelled", "$OTHER_TID:failed" to "failed")
        assertThat(lines).contains(
            "나이스페이 거래 조회 모르는 상태: status=partialCancelled, count=1",
            "나이스페이 거래 조회 모르는 상태: status=failed, count=1",
        )
        assertThat(lines).noneMatch { it.contains(ORDER_ID) || it.contains(TID) }
    }

    @Test
    fun `다른 상점의 거래 목록은 부르지 않는다`() {
        val other = ProviderScope(BillingProvider.NICEPAY, BillingMode.LIVE, CLIENT_KEY)

        assertThat(provider.listTransactions(other, DAY)).isEqualTo(TransactionDayResult.Incomplete("SCOPE_MISMATCH"))
        assertThat(server.requestCount).isZero()
    }

    @Test
    fun `거래 목록 포트는 설정을 켤 때만 생긴다`() {
        val runner = ApplicationContextRunner()
            .withBean(NicepayBillingProvider::class.java, { provider })
            .withUserConfiguration(NicepayTransactionLister::class.java)

        runner.withPropertyValues("billing.nicepay.client-key=$CLIENT_KEY")
            .run { assertThat(it).doesNotHaveBean(NicepayTransactionLister::class.java) }
        runner.withPropertyValues("billing.nicepay.transaction-list=true")
            .run { assertThat(it).doesNotHaveBean(NicepayTransactionLister::class.java) }
        runner.withPropertyValues("billing.nicepay.client-key=$CLIENT_KEY", "billing.nicepay.transaction-list=true")
            .run {
                assertThat(it).hasSingleBean(NicepayTransactionLister::class.java)
                assertThat(it.getBean(NicepayTransactionLister::class.java).merchantScope).isEqualTo(scope)
            }
    }

    private fun row(sequence: Int, status: String, tid: String, at: String = "2026-11-12T00:00:00") =
        """{"sequence":$sequence,"originalTid":"$tid","tid":"$tid",""" +
            """"orderId":"${if (tid == TID) ORDER_ID else "hm2"}",""" +
            """"currency":"KRW","amount":24900,"method":"card","useEscrow":false,"transactionStatus":"$status",""" +
            """"transactionAt":"$at"}"""

    private fun listed(vararg rows: String, hasMore: Boolean = false, next: Int = if (hasMore) rows.size + 1 else 0) =
        """{"resultCode":"0000","resultMsg":"Success","pagination":{"count":${rows.size},"hasMore":$hasMore,""" +
            """"nextSequence":$next},"transactions":[${rows.joinToString(",")}]}"""

    private fun connectTimesOut(baseUrl: String): Boolean = try {
        HttpClient.newBuilder().connectTimeout(Duration.ofMillis(300)).build()
            .send(HttpRequest.newBuilder(URI.create(baseUrl)).build(), HttpResponse.BodyHandlers.discarding())
        false
    } catch (e: HttpConnectTimeoutException) {
        true
    } catch (e: IOException) {
        false
    }

    private fun provider(
        baseUrl: String,
        readTimeout: Duration = Duration.ofSeconds(5),
        connectTimeout: Duration = Duration.ofSeconds(5),
        mode: BillingMode = BillingMode.TEST,
        secret: BillingSecretProperties = BillingSecretProperties("test-billing-secret-key", "deadbeefcafebabe"),
        billing: BillingProperties = BillingProperties(),
        environment: StandardEnvironment = StandardEnvironment(),
        listPageSize: Int = 500,
    ) = NicepayBillingProvider(
        RestClient.builder(),
        NicepayProperties(CLIENT_KEY, SECRET_KEY, mode, baseUrl, connectTimeout, readTimeout),
        OutboundCallMetrics(SimpleMeterRegistry()),
        secret,
        billing,
        environment,
        listPageSize,
    )

    private fun capture(block: () -> Unit): List<String> {
        val captures = listOf(LogCapture(NicepayBillingProvider::class), LogCapture(BillingPgHttpLog::class))
        try {
            block()
            return captures.flatMap { it.messages() }
        } finally {
            captures.forEach { it.close() }
        }
    }

    private fun decrypt(hex: String, key: String): String {
        val keyBytes = key.toByteArray()
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), IvParameterSpec(keyBytes.copyOf(16)))
        return String(cipher.doFinal(hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()))
    }

    private fun issue() =
        IssueBillingKeyRequest(scope, SETUP_ID, CardCredentials(CARD_NUMBER, "12", "30", "800101", "12"))

    private fun charge() = ChargeRequest(scope, SecretText(BID), ORDER_ID, "월 구독", 24_900)

    private fun json(body: String) =
        MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body)

    private fun notFound(code: String = "U107") =
        MockResponse().setResponseCode(404).setHeader("Content-Type", "application/json")
            .setBody("""{"resultCode":"$code","resultMsg":"거래 없음"}""")

    private fun failure(code: String, orderId: String = ORDER_ID) =
        """{"resultCode":"$code","resultMsg":"실패","orderId":"$orderId"}"""

    private companion object {
        const val CLIENT_KEY = "af0d116236df437f831483ee9c500bc4"
        const val SECRET_KEY = "433a8421be754b34989048cf148a5ffc"
        const val SETUP_ID = "0HZX2K7M9Q4AD"
        const val ORDER_ID = "hm0123456789abcdef"
        const val BID = "BIKYnictest00m1104191651325596"
        const val TID = "nictest00m01011104191651325596"
        const val CANCEL_TID = "nictest00m01011104191651325597"
        const val OTHER_TID = "nictest00m01011104191651325598"
        val DAY: LocalDate = LocalDate.of(2026, 11, 12)
        const val EMPTY_DAY =
            """{"resultCode":"9999","resultMsg":"조회결과 없음.",""" +
                """"pagination":{"count":0,"hasMore":false,"nextSequence":0},"transactions":null}"""
        const val RECEIPT_URL = "https://npg.nicepay.co.kr/issue/IssueLoader.do?type=0&TID=$TID"
        const val CARD_NUMBER = "4111111111111111"
        val SENT_AT: Instant = Instant.parse("2026-11-11T09:41:00Z")
        val APPROVED_AT: Instant = Instant.parse("2026-11-11T09:41:25Z")

        const val ISSUED =
            """{"resultCode":"0000","resultMsg":"빌키가 정상적으로 생성되었습니다.","tid":"$TID","orderId":"$SETUP_ID",""" +
                """"bid":"$BID","authDate":"2026-11-11T18:41:00.000+0900","cardCode":"06","cardName":"[신한]"}"""
        const val PAID =
            """{"resultCode":"0000","resultMsg":"정상 처리되었습니다.","tid":"$TID","orderId":"$ORDER_ID",""" +
                """"status":"paid","paidAt":"2026-11-11T18:41:25.000+0900","failedAt":"0","cancelledAt":"0",""" +
                """"amount":24900,"balanceAmt":24900,"goodsName":"월 구독","receiptUrl":"$RECEIPT_URL"}"""
        const val CANCELLED =
            """{"resultCode":"0000","resultMsg":"정상 처리되었습니다.","tid":"$TID","cancelledTid":"$CANCEL_TID",""" +
                """"orderId":"$ORDER_ID","status":"cancelled","paidAt":"2026-11-11T18:41:25.000+0900",""" +
                """"cancelledAt":"2026-11-12T10:00:00.000+0900","amount":24900,"balanceAmt":0,""" +
                """"cancels":[{"tid":"$CANCEL_TID","amount":24900,"cancelledAt":"2026-11-12T10:00:00.000+0900"}]}"""

        const val DOC_KEY = "2dcc2a0d63bf469490bb19a201be3735"
        const val DOC_PLAINTEXT = "cardNo=1234567890123456&expYear=25&expMonth=12&idNo=800101&cardPw=12"
        const val DOC_CIPHERTEXT =
            "6ecfe97e521bc67c3053d74a9dbdba53033d343fc9e8e38e730964b22ef2e4a5" +
                "9607171b00a9da977141b3f79fffa1e80a16c08bc58666b479f554a966a36341" +
                "4347e62f2621f8df220c7a4a545592d0"
    }
}
