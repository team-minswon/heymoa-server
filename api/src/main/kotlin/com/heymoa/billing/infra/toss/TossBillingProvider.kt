package com.heymoa.billing.infra.toss

import com.heymoa.billing.application.BillingProviderPort
import com.heymoa.billing.application.CancelCompleted
import com.heymoa.billing.application.CancelLookupResult
import com.heymoa.billing.application.CancelRejected
import com.heymoa.billing.application.CancelRequest
import com.heymoa.billing.application.CancelResult
import com.heymoa.billing.application.CancelUnknown
import com.heymoa.billing.application.ChargeApproved
import com.heymoa.billing.application.ChargeDeclined
import com.heymoa.billing.application.ChargeLookupResult
import com.heymoa.billing.application.ChargeRequest
import com.heymoa.billing.application.ChargeResult
import com.heymoa.billing.application.ChargeUnknown
import com.heymoa.billing.application.DeleteBillingKeyRequest
import com.heymoa.billing.application.DeleteBillingKeyResult
import com.heymoa.billing.application.FindCancelRequest
import com.heymoa.billing.application.FindChargeRequest
import com.heymoa.billing.application.IssueBillingKeyRequest
import com.heymoa.billing.application.IssueBillingKeyResult
import com.heymoa.billing.application.MutationRetryPolicy
import com.heymoa.billing.application.ProviderUnknownReason
import com.heymoa.billing.application.RegistrationStart
import com.heymoa.billing.application.StartRegistrationRequest
import com.heymoa.billing.domain.MaskedCard
import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.SecretText
import com.heymoa.billing.infra.BillingCallbackUrls
import com.heymoa.billing.infra.BillingPgHttpLog
import com.heymoa.billing.infra.BillingPgHttpLog.Companion.withBillingPgHttpLog
import com.heymoa.common.infra.http.OutboundCallMetrics
import com.heymoa.shared.domain.BillingMode
import com.heymoa.shared.domain.BillingProvider
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.io.IOException
import java.net.http.HttpClient
import java.net.http.HttpTimeoutException
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Base64

/**
 * 토스페이먼츠 자동결제(빌링) 어댑터(APP-1558). 이번 범위는 TEST 모드 요청·응답 매핑이고, 실제 토스 테스트 상점 호출은 아직 없다.
 * 계약 근거와 확인 못 한 것은 같은 패키지의 README.md.
 *
 * 포트 약속대로 던지지 않는다. 결과를 모르는 모든 경우(타임아웃·연결 종료·5xx·429·409·허용 목록 밖 코드·해석 불가 본문·금액/주문번호
 * 불일치)는 Unknown 이다. 로그에는 orderId·상태 코드·분류·토스 에러 코드만 싣는다 — 경로에 빌링키가 들어가므로 기본 외부 호출 로그
 * 인터셉터는 이 클라이언트에서 빼고 [BillingPgHttpLog] 가 경로 템플릿으로 경계 로그를 남긴다.
 */
@Component
@ConditionalOnProperty("billing.toss.enabled", havingValue = "true")
class TossBillingProvider(
    restClientBuilder: RestClient.Builder,
    private val properties: TossBillingProperties,
    metrics: OutboundCallMetrics,
    @Value("\${app.api.base-url}") private val apiBaseUrl: String,
) : BillingProviderPort {
    private val log = LoggerFactory.getLogger(javaClass)
    private val mapper = JsonMapper.builder().build()

    init {
        require(properties.mode == BillingMode.TEST) {
            "토스 결제는 이번 범위에서 TEST 만 엽니다: billing.toss.mode=${properties.mode}"
        }
        require(properties.secretKey.startsWith("test_")) { "billing.toss.secret-key 는 테스트 키(test_sk_…)여야 합니다" }
        require(properties.clientKey.startsWith("test_")) { "billing.toss.client-key 는 테스트 키(test_ck_…)여야 합니다" }
        require(properties.merchantId.isNotBlank()) { "billing.toss.merchant-id 가 비어 있습니다" }
    }

    override val provider = BillingProvider.TOSS

    /** 새 contract 의 scope 이자 요청 검증의 기준. 둘이 같은 한 값을 본다. */
    override val merchantScope = ProviderScope(BillingProvider.TOSS, properties.mode, properties.merchantId)

    private val testCode: String? = properties.testCode?.takeIf { it.isNotBlank() }

    private val client: RestClient = restClientBuilder
        .withBillingPgHttpLog(metrics)
        .baseUrl(properties.baseUrl)
        .requestFactory(
            JdkClientHttpRequestFactory(
                HttpClient.newBuilder().version(
                    HttpClient.Version.HTTP_1_1,
                ).connectTimeout(properties.connectTimeout).build(),
            ).apply { setReadTimeout(properties.readTimeout) },
        )
        .defaultHeader(
            HttpHeaders.AUTHORIZATION,
            "Basic " + Base64.getEncoder().encodeToString("${properties.secretKey}:".toByteArray()),
        )
        .build()

    override fun retryPolicy(scope: ProviderScope): MutationRetryPolicy =
        MutationRetryPolicy(properties.mutationRetryWindow)

    override fun startRegistration(request: StartRegistrationRequest): RegistrationStart {
        val parameters = linkedMapOf(
            "clientKey" to properties.clientKey,
            "method" to "CARD",
            // callback intake 는 provider 와 무관하게 하나다(fake 어댑터와 같은 조립)
            "successUrl" to BillingCallbackUrls.success(apiBaseUrl, request),
            "failUrl" to BillingCallbackUrls.fail(apiBaseUrl, request),
        )
        request.customerKey?.let { parameters["customerKey"] = it }
        return RegistrationStart(redirectUrl = null, parameters = parameters)
    }

    /** 요청의 scope 가 이 어댑터의 상점이 아니면 외부로 보내지 않는다 — 다른 상점의 거래를 이 상점 키로 조회·환불하지 않게. */
    private fun foreign(op: String, requestScope: ProviderScope): Boolean {
        if (requestScope == merchantScope) return false
        log.warn(
            "토스 호출 생략: op={}, reason={}, requestProvider={}, requestMode={}",
            op,
            "SCOPE_MISMATCH",
            requestScope.provider,
            requestScope.mode,
        )
        return true
    }

    override fun issueBillingKey(request: IssueBillingKeyRequest): IssueBillingKeyResult {
        if (foreign("빌링키 발급", request.scope)) {
            return IssueBillingKeyResult.Unknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        }
        val authKey = request.authKey
        val customerKey = request.customerKey
        if (authKey == null || customerKey == null) {
            log.warn("토스 빌링키 발급 생략: reason={}", "MISSING_AUTH_INPUT")
            return IssueBillingKeyResult.Rejected("MISSING_AUTH_INPUT")
        }
        val reply = call(
            "빌링키 발급",
            null,
            HttpMethod.POST,
            "/v1/billing/authorizations/issue",
            emptyArray(),
            request.idempotencyKey,
            mapOf("authKey" to authKey.reveal(), "customerKey" to customerKey),
        )
        val result: IssueBillingKeyResult = when (reply) {
            is Reply.Lost -> IssueBillingKeyResult.Unknown(reply.reason)

            is Reply.Got -> when {
                reply.status == 200 -> issued(reply.json, customerKey)
                reply.matches(TossErrorCodes.ISSUE_REJECTED) -> IssueBillingKeyResult.Rejected(reply.code!!)
                else -> IssueBillingKeyResult.Unknown(reply.unknownReason())
            }
        }
        record("빌링키 발급", null, reply, result::class.simpleName, result is IssueBillingKeyResult.Unknown)
        return result
    }

    private fun issued(json: JsonNode?, customerKey: String): IssueBillingKeyResult {
        val billingKey = json.text("billingKey")
        if (billingKey.isNullOrEmpty()) return IssueBillingKeyResult.Unknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        // 응답의 customerKey 가 요청과 다르면 남의 빌링키일 수 있다. 저장하지 않고 Unknown 으로 격리한다.
        if (json.text("customerKey") != customerKey) {
            log.warn("토스 빌링키 발급 응답 고객키 불일치")
            return IssueBillingKeyResult.Unknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        }
        val card = json?.path("card")
        return IssueBillingKeyResult.Issued(
            SecretText(billingKey),
            customerKey,
            card?.let { MaskedCard(it.text("issuerCode"), it.text("number"), it.text("cardType")) },
        )
    }

    override fun charge(request: ChargeRequest): ChargeResult {
        if (foreign("자동결제 승인", request.scope)) return ChargeUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        val customerKey = request.customerKey
        if (customerKey == null) {
            log.warn("토스 승인 생략: orderId={}, reason={}", request.orderId, "MISSING_CUSTOMER_KEY")
            return ChargeUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        }
        val reply = call(
            "자동결제 승인",
            request.orderId,
            HttpMethod.POST,
            "/v1/billing/{billingKey}",
            arrayOf(request.billingKey.reveal()),
            request.idempotencyKey,
            mapOf(
                "customerKey" to customerKey,
                "amount" to request.amountKrw,
                "orderId" to request.orderId,
                "orderName" to request.orderName,
            ),
            withTestCode = true,
        )
        val result: ChargeResult = when (reply) {
            is Reply.Lost -> ChargeUnknown(reply.reason)

            is Reply.Got -> when {
                reply.status == 200 && reply.json.text("status") == "DONE" ->
                    approvedOrNull(reply.json, request.orderId, request.amountKrw)
                        ?: ChargeUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)

                reply.matches(TossErrorCodes.CHARGE_DECLINED) -> ChargeDeclined(reply.code!!)

                else -> ChargeUnknown(reply.unknownReason())
            }
        }
        record("자동결제 승인", request.orderId, reply, result::class.simpleName, result is ChargeUnknown)
        return result
    }

    /** 주문번호·결제키·승인 시각·금액이 다 있고 [orderId]·[amountKrw](있으면)와 맞을 때만 승인 사실로 읽는다. */
    private fun approvedOrNull(json: JsonNode?, orderId: String, amountKrw: Long?): ChargeApproved? {
        val total = json.long("totalAmount")
        val paymentKey = json.text("paymentKey")
        val approvedAt = json.instant("approvedAt")
        val matches = json.text("orderId") == orderId && (amountKrw == null || total == amountKrw)
        if (!matches || total == null || paymentKey.isNullOrEmpty() || approvedAt == null) {
            log.warn("토스 승인 응답 불일치·누락: orderId={}", orderId)
            return null
        }
        return ChargeApproved(paymentKey, approvedAt, total)
    }

    override fun findCharge(request: FindChargeRequest): ChargeLookupResult {
        if (foreign("승인 조회", request.scope)) return ChargeUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        val reply =
            call("승인 조회", request.orderId, HttpMethod.GET, "/v1/payments/orders/{orderId}", arrayOf(request.orderId))
        val result: ChargeLookupResult = when (reply) {
            is Reply.Lost -> ChargeUnknown(reply.reason)

            is Reply.Got -> when {
                reply.status == 200 -> when (reply.json.text("status")) {
                    // 취소돼도 승인 사실은 있다. 취소 여부는 findCancel 이 본다.
                    "DONE", "CANCELED", "PARTIAL_CANCELED" ->
                        approvedOrNull(reply.json, request.orderId, null)
                            ?: ChargeUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)

                    "ABORTED", "EXPIRED" ->
                        if (reply.json.text("orderId") == request.orderId) {
                            ChargeDeclined(reply.json.text("status")!!)
                        } else {
                            log.warn("토스 승인 조회 응답 주문번호 불일치·누락: orderId={}", request.orderId)
                            ChargeUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
                        }

                    // READY·IN_PROGRESS·WAITING_FOR_DEPOSIT·모르는 값
                    else -> ChargeUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
                }

                reply.status == 404 && reply.code in TossErrorCodes.PAYMENT_NOT_FOUND -> ChargeLookupResult.NotFound

                else -> ChargeUnknown(reply.unknownReason())
            }
        }
        record("승인 조회", request.orderId, reply, result::class.simpleName, result is ChargeUnknown)
        return result
    }

    override fun cancel(request: CancelRequest): CancelResult {
        if (foreign("결제 취소", request.scope)) return CancelUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        val reply = call(
            "결제 취소",
            null,
            HttpMethod.POST,
            "/v1/payments/{paymentKey}/cancel",
            arrayOf(request.paymentKey),
            request.idempotencyKey,
            mapOf("cancelReason" to request.reasonCode, "cancelAmount" to request.amountKrw),
        )
        val result: CancelResult = when (reply) {
            is Reply.Lost -> CancelUnknown(reply.reason)

            is Reply.Got -> when {
                reply.status == 200 -> completedOrNull(reply.json, request.paymentKey, request.amountKrw)
                    ?: CancelUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)

                reply.matches(TossErrorCodes.CANCEL_REJECTED) -> CancelRejected(reply.code!!)

                reply.matches(TossErrorCodes.ALREADY_CANCELED) -> alreadyCanceled(request)

                else -> CancelUnknown(reply.unknownReason())
            }
        }
        record("결제 취소", null, reply, result::class.simpleName, result is CancelUnknown)
        return result
    }

    /** 이미 취소됐다는 응답은 조회로 전액 취소를 확인할 수 있을 때만 성공이다. */
    private fun alreadyCanceled(request: CancelRequest): CancelResult {
        val reply = call("취소 확인 조회", null, HttpMethod.GET, "/v1/payments/{paymentKey}", arrayOf(request.paymentKey))
        return (reply as? Reply.Got)?.takeIf { it.status == 200 }
            ?.let { completedOrNull(it.json, request.paymentKey, request.amountKrw) }
            ?: CancelUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
    }

    override fun findCancel(request: FindCancelRequest): CancelLookupResult {
        if (foreign("취소 조회", request.scope)) return CancelUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        val reply = call("취소 조회", null, HttpMethod.GET, "/v1/payments/{paymentKey}", arrayOf(request.paymentKey))
        val result: CancelLookupResult = when (reply) {
            is Reply.Lost -> CancelUnknown(reply.reason)

            is Reply.Got -> when {
                reply.status == 200 -> when (reply.json.text("status")) {
                    "CANCELED" -> completedOrNull(reply.json, request.paymentKey, request.amountKrw)
                        ?: CancelUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)

                    "DONE" -> if (reply.json.text("paymentKey") == request.paymentKey) {
                        CancelLookupResult.NotFound
                    } else {
                        CancelUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
                    }

                    // 취소 사실이 아직 없다. 실패 확정은 아니다.
                    else -> CancelUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE) // PARTIAL_CANCELED 등은 격리 대상
                }

                reply.status == 404 && reply.code in TossErrorCodes.PAYMENT_NOT_FOUND -> CancelLookupResult.NotFound

                else -> CancelUnknown(reply.unknownReason())
            }
        }
        record("취소 조회", null, reply, result::class.simpleName, result is CancelUnknown)
        return result
    }

    /**
     * 빌링키 삭제 `DELETE /v1/billing/{billingKey}`(토스 코어 API 문서, 2026-11-11 확인: 성공은 빈 본문 200). 실패 응답은 `code`·`message`
     * 에러 객체라고만 돼 있고 이 경로의 에러 코드·HTTP 상태 목록이 문서에 없어, 200 이 아니면 모두 Unknown 으로 두고 다시 시도한다.
     * 경로에 빌링키가 들어가므로 로그는 [BillingPgHttpLog] 의 경로 템플릿만 남는다.
     */
    override fun deleteBillingKey(request: DeleteBillingKeyRequest): DeleteBillingKeyResult {
        if (foreign("빌링키 삭제", request.scope)) {
            return DeleteBillingKeyResult.Unknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        }
        val reply =
            call("빌링키 삭제", null, HttpMethod.DELETE, "/v1/billing/{billingKey}", arrayOf(request.billingKey.reveal()))
        val result: DeleteBillingKeyResult = when (reply) {
            is Reply.Lost -> DeleteBillingKeyResult.Unknown(reply.reason)

            is Reply.Got -> if (reply.status == 200) {
                DeleteBillingKeyResult.Deleted
            } else {
                DeleteBillingKeyResult.Unknown(reply.unknownReason())
            }
        }
        record("빌링키 삭제", null, reply, result::class.simpleName, result is DeleteBillingKeyResult.Unknown)
        return result
    }

    /** status CANCELED·결제키 일치·마지막 cancels 항목 완료·금액이 [amountKrw] 와 같을 때만 완료다(취소·조회 공통). */
    private fun completedOrNull(json: JsonNode?, paymentKey: String, amountKrw: Long): CancelCompleted? {
        val last = json?.path("cancels")?.takeIf { it.isArray && it.size() > 0 }?.let { it[it.size() - 1] }
        val transactionKey = last.text("transactionKey")
        val canceledAt = last.instant("canceledAt")
        val ok = json.text("status") == "CANCELED" &&
            json.text("paymentKey") == paymentKey &&
            last != null &&
            (last.text("cancelStatus") ?: "DONE") == "DONE" &&
            last.long("cancelAmount") == amountKrw
        if (!ok || transactionKey.isNullOrEmpty() || canceledAt == null) {
            log.warn("토스 취소 응답 불일치·누락")
            return null
        }
        return CancelCompleted(transactionKey, canceledAt)
    }

    // ───────────── HTTP ─────────────

    private sealed interface Reply {
        class Got(val status: Int, val json: JsonNode?) : Reply {
            val code: String? get() = json.text("code")

            /** 코드와 문서의 HTTP 상태가 둘 다 맞을 때만. 429·409·408·5xx 는 어떤 코드가 실려도 여기서 걸러진다. */
            fun matches(allowed: Map<String, Int>): Boolean = code?.let { allowed[it] } == status

            fun unknownReason(): ProviderUnknownReason = if (status >= 500 || status == 429 || status == 409) {
                ProviderUnknownReason.SERVER_ERROR
            } else {
                ProviderUnknownReason.UNREADABLE_RESPONSE
            }
        }

        class Lost(val reason: ProviderUnknownReason) : Reply
    }

    private fun call(
        op: String,
        orderId: String?,
        method: HttpMethod,
        path: String,
        vars: Array<String>,
        idempotencyKey: String? = null,
        body: Any? = null,
        withTestCode: Boolean = false,
    ): Reply {
        log.info("토스 호출 시작: op={}, orderId={}", op, orderId)
        return try {
            client.method(method)
                .uri(path, *vars)
                .attribute(BillingPgHttpLog.PATH_TEMPLATE, path)
                .headers { headers ->
                    idempotencyKey?.let { headers.set("Idempotency-Key", it) }
                    if (withTestCode && testCode != null) headers.set("TossPayments-Test-Code", testCode)
                }
                .apply { if (body != null) contentType(MediaType.APPLICATION_JSON).body(body) }
                .accept(MediaType.APPLICATION_JSON)
                .exchange { _, response -> Reply.Got(response.statusCode.value(), parse(response.body.readAllBytes())) }
        } catch (e: RestClientException) {
            Reply.Lost(lostReason(e))
        } catch (e: RuntimeException) {
            Reply.Lost(ProviderUnknownReason.UNREADABLE_RESPONSE)
        }
    }

    private fun lostReason(e: Throwable): ProviderUnknownReason {
        generateSequence(e) { it.cause }.take(8).forEach {
            if (it is HttpTimeoutException ||
                it is java.net.SocketTimeoutException
            ) {
                return ProviderUnknownReason.TIMEOUT
            }
        }
        return if (generateSequence(e) { it.cause }.take(8).any { it is IOException }) {
            ProviderUnknownReason.CONNECTION
        } else {
            ProviderUnknownReason.UNREADABLE_RESPONSE
        }
    }

    private fun parse(bytes: ByteArray): JsonNode? = if (bytes.isEmpty()) {
        null
    } else {
        runCatching {
            mapper.readTree(bytes)
        }.getOrNull()
    }

    private fun record(op: String, orderId: String?, reply: Reply, result: String?, unknown: Boolean) {
        val status = (reply as? Reply.Got)?.status
        val code = (reply as? Reply.Got)?.code
        if (unknown) {
            log.warn(
                "토스 결과 미확정: op={}, orderId={}, statusCode={}, tossCode={}, result={}",
                op,
                orderId,
                status,
                code,
                result,
            )
        } else {
            log.info(
                "토스 결과 분류: op={}, orderId={}, statusCode={}, tossCode={}, result={}",
                op,
                orderId,
                status,
                code,
                result,
            )
        }
    }
}

private fun JsonNode?.text(field: String): String? = this?.path(field)?.takeIf { it.isString }?.asString()

private fun JsonNode?.long(field: String): Long? =
    this?.path(field)?.takeIf { it.isIntegralNumber && it.canConvertToLong() }?.longValue()

private fun JsonNode?.instant(field: String): Instant? =
    text(field)?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }
