package com.heymoa.billing.infra.fakepg

import com.heymoa.billing.application.BillingKeyIssueResult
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
import com.heymoa.billing.application.ChargeNotSent
import com.heymoa.billing.application.ChargeRequest
import com.heymoa.billing.application.ChargeResult
import com.heymoa.billing.application.ChargeUnknown
import com.heymoa.billing.application.DeleteBillingKeyRequest
import com.heymoa.billing.application.DeleteBillingKeyResult
import com.heymoa.billing.application.FindCancelRequest
import com.heymoa.billing.application.FindChargeRequest
import com.heymoa.billing.application.IssueBillingKeyRequest
import com.heymoa.billing.application.NetCancelRequest
import com.heymoa.billing.application.NetCancelResult
import com.heymoa.billing.application.ProviderUnknownReason
import com.heymoa.billing.domain.MaskedCard
import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.SecretText
import com.heymoa.billing.domain.TestPaymentNotice
import com.heymoa.billing.infra.BillingPgHttpLog
import com.heymoa.billing.infra.BillingPgHttpLog.Companion.withBillingPgHttpLog
import com.heymoa.billing.infra.receiptUrlOrNull
import com.heymoa.common.infra.http.OutboundCallMetrics
import com.heymoa.shared.domain.BillingMode
import com.heymoa.shared.domain.BillingProvider
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.core.env.Environment
import org.springframework.core.env.StandardEnvironment
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.stereotype.Component
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Component
@ConditionalOnProperty("billing.fake.enabled", havingValue = "true")
class FakePgBillingProvider(
    restClientBuilder: RestClient.Builder,
    private val properties: FakePgProperties,
    metrics: OutboundCallMetrics,
    environment: Environment = StandardEnvironment(),
) : BillingProviderPort {
    private val log = LoggerFactory.getLogger(javaClass)
    private val mapper = JsonMapper.builder().build()

    // HTTP/1.1 평문 상대라 JDK HttpClient(h2c 업그레이드 시도) 대신 Simple 팩토리를 씁니다
    private val restClient = restClientBuilder
        .withBillingPgHttpLog(metrics)
        .baseUrl(properties.baseUrl)
        .requestFactory(
            SimpleClientHttpRequestFactory().apply {
                setConnectTimeout(properties.connectTimeout)
                setReadTimeout(properties.readTimeout)
            },
        )
        .build()

    override val provider = BillingProvider.FAKE

    init {
        require(!environment.matchesProfiles("prod")) { "billing.fake.enabled 는 prod 프로필에서 켤 수 없습니다" }
        require(properties.merchantId.isNotBlank()) { "billing.fake.merchant-id 가 비어 있습니다" }
    }

    override val merchantScope = ProviderScope(BillingProvider.FAKE, BillingMode.TEST, properties.merchantId)

    private fun foreign(op: String, requestScope: ProviderScope): Boolean {
        if (requestScope == merchantScope) return false
        log.warn("fake PG 호출 생략: op={}, reason={}, requestMode={}", op, "SCOPE_MISMATCH", requestScope.mode)
        return true
    }

    override fun testPaymentNotice(scope: ProviderScope) = TestPaymentNotice.SIMULATED_NO_CHARGE

    override fun issueBillingKey(request: IssueBillingKeyRequest): BillingKeyIssueResult {
        if (foreign(
                "issue",
                request.scope,
            )
        ) {
            return BillingKeyIssueResult.Unknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        }
        val card = request.card
        return exec(
            "issue",
            request.orderId,
            HttpMethod.POST,
            "/v1/billing/issue",
            mapOf(
                "orderId" to request.orderId,
                "cardNo" to card.number,
                "expYear" to card.expiryYear,
                "expMonth" to card.expiryMonth,
                "idNo" to card.identity,
                "cardPw" to card.passwordPrefix,
            ),
            BillingKeyIssueResult::Unknown,
        ) { http ->
            val json = http.json
            when {
                http.status == 200 && json.text("orderId") == request.orderId && json.text("billingKey") != null ->
                    BillingKeyIssueResult.Issued(
                        SecretText(json.text("billingKey")!!),
                        MaskedCard(json.text("cardName"), "****" + card.last4, null),
                    )

                http.status == 403 && http.code == CARD_REJECTED -> BillingKeyIssueResult.Rejected(CARD_REJECTED)

                else -> null
            }
        }
    }

    override fun charge(request: ChargeRequest): ChargeResult {
        if (foreign("charge", request.scope)) return ChargeUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        val body = buildMap {
            put("amount", request.amountKrw)
            put("orderId", request.orderId)
            put("orderName", request.orderName)
        }
        val outcome = send(HttpMethod.POST, "/v1/billing/{billingKey}", body, request.billingKey.reveal())
        if (outcome is Failed && outcome.notSent) {
            log.info(
                "fake PG 응답 분류 완료: op={}, orderId={}, status={}, result={}",
                "charge",
                request.orderId,
                null,
                "ChargeNotSent",
            )
            return ChargeNotSent(outcome.reason)
        }
        return classify("charge", request.orderId, outcome, ::ChargeUnknown) { http ->
            val json = http.json
            when {
                http.status == 200 && json.text("orderId") == request.orderId &&
                    json.text("status") == "DONE" && json.long("totalAmount") == request.amountKrw ->
                    approved(json)

                http.code != null && CHARGE_DECLINES[http.code] == http.status ->
                    ChargeDeclined(http.code!!, keyMissing = http.code == NOT_FOUND_BILLING_KEY)

                else -> null
            }
        }
    }

    override fun findCharge(request: FindChargeRequest): ChargeLookupResult {
        if (foreign("findCharge", request.scope)) return ChargeUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        val sentOn = LocalDate.ofInstant(request.dispatchedAt, KST)
        val found = mutableListOf<ChargeLookupResult>()
        for (day in listOf(sentOn, sentOn.plusDays(1), sentOn.minusDays(1))) {
            val result = findChargeOn(request.orderId, day)
            if (result is ChargeApproved || result is ChargeDeclined) return result
            found += result
        }
        return found.firstOrNull { it is ChargeUnknown } ?: ChargeLookupResult.NotFound
    }

    private fun findChargeOn(orderId: String, payDate: LocalDate): ChargeLookupResult = exec(
        "findCharge",
        orderId,
        HttpMethod.GET,
        "/v1/payments/orders/{orderId}?payDate=${payDate.format(PAY_DATE)}",
        null,
        ::ChargeUnknown,
        orderId,
    ) { http ->
        val json = http.json
        when {
            http.status == 404 && http.code == NOT_FOUND_PAYMENT -> ChargeLookupResult.NotFound

            http.status == 200 && json.text("orderId") == orderId && json.text("status") in APPROVED_STATUSES ->
                approved(json)?.copy(canceled = json.text("status") == "CANCELED")

            else -> null
        }
    }

    override fun cancel(request: CancelRequest): CancelResult = if (foreign("cancel", request.scope)) {
        CancelUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
    } else {
        exec(
            "cancel",
            request.orderId,
            HttpMethod.POST,
            "/v1/payments/orders/{orderId}/cancel",
            mapOf(
                "payDate" to payDateOf(request.approvedAt),
                "cancelAmount" to request.amountKrw,
                "cancelReason" to request.reasonCode,
            ),
            ::CancelUnknown,
            request.orderId,
        ) { http ->
            when {
                http.status == 200 && http.json.text("orderId") == request.orderId ->
                    canceled(http.json, request.amountKrw)

                http.status == 409 && http.code == CANCEL_UNAVAILABLE ->
                    findCancel(
                        FindCancelRequest(
                            request.scope,
                            request.orderId,
                            request.approvedAt,
                            request.amountKrw,
                            request.paymentKey,
                        ),
                    )
                        as? CancelCompleted

                else -> null
            }
        }
    }

    override fun netCancel(request: NetCancelRequest): NetCancelResult = if (foreign("netCancel", request.scope)) {
        NetCancelResult.Unknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
    } else {
        exec<NetCancelResult>(
            "netCancel",
            request.orderId,
            HttpMethod.POST,
            "/v1/payments/netcancel",
            mapOf("orderId" to request.orderId),
            NetCancelResult::Unknown,
        ) { http ->
            when {
                http.status == 200 && http.json.text("orderId") == request.orderId &&
                    http.json.text("status") == "CANCELED" -> NetCancelResult.Canceled

                http.status == 409 && http.code == ALREADY_CANCELED -> NetCancelResult.AlreadyCanceled

                http.status == 404 && http.code == NOT_FOUND_PAYMENT -> NetCancelResult.NotFound

                else -> null
            }
        }
    }

    override fun findCancel(request: FindCancelRequest): CancelLookupResult =
        if (foreign("findCancel", request.scope)) {
            CancelUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        } else {
            exec(
                "findCancel",
                request.orderId,
                HttpMethod.GET,
                "/v1/payments/orders/{orderId}?payDate=${payDateOf(request.approvedAt)}",
                null,
                ::CancelUnknown,
                request.orderId,
            ) { http ->
                val json = http.json
                when {
                    http.status == 404 && http.code == NOT_FOUND_PAYMENT -> CancelLookupResult.NotFound

                    http.status == 200 && json.text("orderId") == request.orderId ->
                        if (json.text("status") ==
                            "CANCELED"
                        ) {
                            canceled(json, request.amountKrw)
                        } else {
                            CancelLookupResult.NotFound
                        }

                    else -> null
                }
            }
        }

    private fun approved(json: JsonNode?): ChargeApproved? {
        val paymentKey = json.text("paymentKey") ?: return null
        val amount = json.long("totalAmount") ?: return null
        val approvedAt = json.instant("approvedAt") ?: return null
        return ChargeApproved(paymentKey, approvedAt, amount, receiptUrlOrNull(json.text("receiptUrl")))
    }

    private fun canceled(json: JsonNode?, expectedAmount: Long): CancelCompleted? {
        if (json.text("status") != "CANCELED") return null
        val last =
            json?.path("cancels")?.takeIf { it.isArray && it.size() > 0 }?.let { it[it.size() - 1] } ?: return null
        if (last.long("cancelAmount") != expectedAmount) return null
        return CancelCompleted(last.text("transactionKey") ?: return null, last.instant("canceledAt") ?: return null)
    }

    override fun deleteBillingKey(request: DeleteBillingKeyRequest): DeleteBillingKeyResult =
        if (foreign("deleteBillingKey", request.scope)) {
            DeleteBillingKeyResult.Unknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        } else {
            exec(
                "deleteBillingKey",
                null,
                HttpMethod.DELETE,
                "/v1/billing/{billingKey}",
                null,
                DeleteBillingKeyResult::Unknown,
                request.billingKey.reveal(),
            ) { http ->
                if (http.status == 200 || (http.status == 404 && http.code == NOT_FOUND_BILLING_KEY)) {
                    DeleteBillingKeyResult.Deleted
                } else {
                    null
                }
            }
        }

    private fun <T : Any> exec(
        op: String,
        orderId: String?,
        method: HttpMethod,
        path: String,
        body: Map<String, Any>?,
        unknown: (ProviderUnknownReason) -> T,
        pathVariable: String? = null,
        map: (Http) -> T?,
    ): T = classify(op, orderId, send(method, path, body, pathVariable), unknown, map)

    private fun <T : Any> classify(
        op: String,
        orderId: String?,
        outcome: Outcome,
        unknown: (ProviderUnknownReason) -> T,
        map: (Http) -> T?,
    ): T {
        val reason = (outcome as? Failed)?.reason
        val http = outcome as? Http
        val mapped = http?.let(map)
        val result = mapped ?: unknown(reason ?: unknownReason(op, http!!))
        log.info(
            "fake PG 응답 분류 완료: op={}, orderId={}, status={}, result={}",
            op,
            orderId,
            http?.status,
            result.javaClass.simpleName,
        )
        return result
    }

    private fun unknownReason(op: String, http: Http): ProviderUnknownReason {
        if (http.code in REQUEST_CHANGED_CODES) {
            log.warn("fake PG 요청 불일치 감지: op={}, status={}, reason={}", op, http.status, http.code)
        }
        return if (http.status >= 500) {
            ProviderUnknownReason.SERVER_ERROR
        } else {
            ProviderUnknownReason.UNREADABLE_RESPONSE
        }
    }

    private fun send(method: HttpMethod, path: String, body: Map<String, Any>?, pathVariable: String?): Outcome = try {
        val spec = restClient.method(method)
            .uri(path, *listOfNotNull(pathVariable).toTypedArray())
            .attribute(BillingPgHttpLog.PATH_TEMPLATE, path)
            .headers { it.setBasicAuth(properties.secretKey, "") }
        if (body != null) spec.contentType(MediaType.APPLICATION_JSON).body(mapper.writeValueAsString(body))
        spec.exchange { _, response -> Http(response.statusCode.value(), parse(response.body.readAllBytes())) }
    } catch (e: ResourceAccessException) {
        val causes = generateSequence<Throwable>(e) { it.cause }.toList()
        when {
            causes.any { it is ConnectException } -> Failed(CONNECTION, notSent = true)
            causes.any { it is SocketTimeoutException } -> Failed(TIMEOUT)
            else -> Failed(CONNECTION)
        }
    } catch (e: RestClientException) {
        Failed(ProviderUnknownReason.UNREADABLE_RESPONSE)
    }

    private fun parse(bytes: ByteArray): JsonNode? = try {
        mapper.readTree(bytes).takeIf { it.isObject }
    } catch (e: JacksonException) {
        null
    }

    private sealed interface Outcome

    private class Http(val status: Int, val json: JsonNode?) : Outcome {
        val code: String? get() = json.text("code")?.takeIf(CODE_FORMAT::matches)
    }

    private class Failed(val reason: ProviderUnknownReason, val notSent: Boolean = false) : Outcome

    private companion object {
        const val CARD_REJECTED = "REJECT_CARD_PAYMENT"
        const val NOT_FOUND_PAYMENT = "NOT_FOUND_PAYMENT"
        const val CANCEL_UNAVAILABLE = "CANCEL_UNAVAILABLE"
        const val ALREADY_CANCELED = "ALREADY_CANCELED_PAYMENT"

        const val NOT_FOUND_BILLING_KEY = "NOT_FOUND_BILLING_KEY"

        val CHARGE_DECLINES = mapOf(
            CARD_REJECTED to 403,
            "INVALID_REQUEST" to 400,
            "NOT_FOUND_BILLING_KEY" to 404,
        )

        val REQUEST_CHANGED_CODES = setOf("DUPLICATED_ORDER_ID")
        val APPROVED_STATUSES = setOf("DONE", "CANCELED")
        val CODE_FORMAT = Regex("[A-Z0-9_]{1,64}")
        val TIMEOUT = ProviderUnknownReason.TIMEOUT
        val CONNECTION = ProviderUnknownReason.CONNECTION

        val KST: ZoneId = ZoneId.of("Asia/Seoul")
        val PAY_DATE: DateTimeFormatter = DateTimeFormatter.BASIC_ISO_DATE

        fun payDateOf(at: Instant): String = LocalDate.ofInstant(at, KST).format(PAY_DATE)
    }
}

private fun JsonNode?.text(field: String): String? =
    this?.path(field)?.takeIf { it.isString }?.asString()?.takeIf { it.isNotEmpty() }

private fun JsonNode?.long(field: String): Long? = this?.path(field)?.takeIf { it.isIntegralNumber }?.asLong()

private fun JsonNode?.instant(field: String): Instant? =
    text(field)?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }
