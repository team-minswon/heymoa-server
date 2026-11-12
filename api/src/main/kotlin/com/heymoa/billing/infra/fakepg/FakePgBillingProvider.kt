package com.heymoa.billing.infra.fakepg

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
import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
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
import org.springframework.web.util.UriComponentsBuilder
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

/**
 * 독립 프로세스 fake PG 에 HTTP 로 붙는 [BillingProviderPort] 어댑터(APP-1557).
 *
 * **분류가 전부다.** 2xx + 요청과 맞는 본문만 확정 성공, PG 가 명시한 업무 거절(카드 거절·발급 거절)만 확정 거절, 조회 404 는 NotFound 이고
 * 그 밖의 모든 것(타임아웃·응답 도중 종료·5xx·409 처리 중·해석 불가·요청과 다른 성공 응답)은 Unknown 이다. 승인의 연결 수립 실패만
 * [ChargeNotSent] 다(요청이 나가지 않았다). 예외는 밖으로 던지지 않는다.
 *
 * fake 서버는 페이플처럼 군다(D04): 승인·취소에 멱등키가 없고, 조회·취소는 주문번호 + 결제일자(KST)로 찾는다. 멱등키는 카드 발급에만 싣는다
 * — 포트가 준 것을 그대로 보낸다(여기서 새로 만들면 재전송이 새 요청이 된다). 발급은 다음 묶음(2b)에서 바뀐다.
 *
 * 로그에는 orderId·상태 코드·분류 결과만 남긴다(시크릿·authKey·billingKey·응답 본문 금지). 외부 호출 경계 로그는 [BillingPgHttpLog] 가
 * 경로 템플릿으로 남긴다.
 */
@Component
@ConditionalOnProperty("billing.fake.enabled", havingValue = "true")
class FakePgBillingProvider(
    restClientBuilder: RestClient.Builder,
    private val properties: FakePgProperties,
    private val billing: BillingProperties,
    @Value("\${app.api.base-url}") private val apiBaseUrl: String,
    metrics: OutboundCallMetrics,
    environment: Environment = StandardEnvironment(),
) : BillingProviderPort {
    private val log = LoggerFactory.getLogger(javaClass)
    private val mapper = JsonMapper.builder().build()

    // HTTP/1.1 평문 상대라 JDK HttpClient(h2c 업그레이드 시도) 대신 다른 평문 어댑터와 같은 Simple 팩토리를 쓴다
    // 승인 경로에 빌링키가 실려 공용 경계 로그 대신 경로 템플릿만 남기는 PG 경계 로그를 건다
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
        // 시험용 결제 서버가 운영에서 켜지면 조용히 무시하지 않고 기동을 멈춘다(실제 돈이 오가는 자리에 가짜 승인이 들어가지 않게)
        require(!environment.matchesProfiles("prod")) { "billing.fake.enabled 는 prod 프로필에서 켤 수 없습니다" }
        require(properties.merchantId.isNotBlank()) { "billing.fake.merchant-id 가 비어 있습니다" }
    }

    /** 새 contract 의 scope 이자 요청 검증의 기준. 둘이 같은 한 값을 본다. */
    override val merchantScope = ProviderScope(BillingProvider.FAKE, BillingMode.TEST, properties.merchantId)

    /** 요청의 scope 가 이 어댑터의 상점이 아니면 외부로 보내지 않는다(호출부가 결과 불명으로 돌려준다 — 확정 실패로 만들지 않는다). */
    private fun foreign(op: String, requestScope: ProviderScope): Boolean {
        if (requestScope == merchantScope) return false
        log.warn("fake PG 호출 생략: op={}, reason={}, requestMode={}", op, "SCOPE_MISMATCH", requestScope.mode)
        return true
    }

    override fun retryPolicy(scope: ProviderScope) = MutationRetryPolicy(billing.fake.mutationRetryWindow)

    /**
     * fake 인증 페이지 주소를 조립한다(외부 호출 없음). successUrl·failUrl 은 이 서버의 공개 callback 이고 setupId·state 원문이 실린다.
     * 값은 모두 URI 변수로 넣어 엄격하게 인코딩한다 — callback 주소의 `?`·`&` 가 인증 페이지 query 를 깨지 않게.
     */
    override fun startRegistration(request: StartRegistrationRequest): RegistrationStart {
        val customerKey = requireNotNull(request.customerKey) { "fake PG 등록에는 customerKey 가 필요합니다" }
        val redirectUrl = UriComponentsBuilder.fromUriString(
            properties.browserBaseUrl?.takeIf {
                it.isNotBlank()
            } ?: properties.baseUrl,
        )
            .path("/authorize")
            .queryParam("customerKey", "{customerKey}")
            .queryParam("successUrl", "{successUrl}")
            .queryParam("failUrl", "{failUrl}")
            .encode()
            .buildAndExpand(
                mapOf(
                    "customerKey" to customerKey,
                    "successUrl" to BillingCallbackUrls.success(apiBaseUrl, request),
                    "failUrl" to BillingCallbackUrls.fail(apiBaseUrl, request),
                ),
            )
            .toUriString()
        return RegistrationStart(redirectUrl, mapOf("customerKey" to customerKey))
    }

    override fun issueBillingKey(request: IssueBillingKeyRequest): IssueBillingKeyResult {
        if (foreign(
                "issue",
                request.scope,
            )
        ) {
            return IssueBillingKeyResult.Unknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        }
        val authKey = request.authKey?.reveal()
        val customerKey = request.customerKey
        if (authKey == null || customerKey == null) return IssueBillingKeyResult.Rejected("MISSING_AUTH_KEY")
        return exec(
            "issue",
            null,
            HttpMethod.POST,
            "/v1/billing/authorizations/issue",
            mapOf("authKey" to authKey, "customerKey" to customerKey),
            request.idempotencyKey,
            IssueBillingKeyResult::Unknown,
        ) { http ->
            val json = http.json
            val code = http.code
            when {
                http.status == 200 && json.text("billingKey") != null && json.text("customerKey") == customerKey -> {
                    val card = json?.path("card")
                    IssueBillingKeyResult.Issued(
                        SecretText(json.text("billingKey")!!),
                        customerKey,
                        MaskedCard(card.text("issuerCode"), card.text("number"), card.text("cardType")),
                    )
                }

                http.status == 400 && code in ISSUE_REJECT_CODES -> IssueBillingKeyResult.Rejected(code!!)

                else -> null
            }
        }
    }

    override fun charge(request: ChargeRequest): ChargeResult {
        if (foreign("charge", request.scope)) return ChargeUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        val body = buildMap {
            request.customerKey?.let { put("customerKey", it) }
            put("amount", request.amountKrw)
            put("orderId", request.orderId)
            put("orderName", request.orderName)
        }
        val outcome = send(HttpMethod.POST, "/v1/billing/{billingKey}", body, null, request.billingKey.reveal())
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

                // 같은 주문번호의 두 번째 승인(DUPLICATED_ORDER_ID)은 원 결과를 주지 않는다. 원 거래의 성패를 모르니 Unknown 이다
                http.code != null && CHARGE_DECLINES[http.code] == http.status -> ChargeDeclined(http.code!!)

                else -> null
            }
        }
    }

    /**
     * 주문번호 + 날짜(KST)로 찾는다. 응답을 못 받은 승인은 PG 가 어느 날짜로 잡았는지 모르니 전송 시각의 날짜와 그 다음 날을 차례로 본다
     * (자정 경계). 두 날짜 중 하나라도 확정 사실이면 그것이고, 둘 다 못 찾으면 NotFound, 못 찾음과 불명이 섞이면 불명이다.
     */
    override fun findCharge(request: FindChargeRequest): ChargeLookupResult {
        if (foreign("findCharge", request.scope)) return ChargeUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        val sentOn = LocalDate.ofInstant(request.dispatchedAt, KST)
        val first = findChargeOn(request.orderId, sentOn)
        if (first is ChargeApproved || first is ChargeDeclined) return first
        val second = findChargeOn(request.orderId, sentOn.plusDays(1))
        if (second is ChargeApproved || second is ChargeDeclined) return second
        return if (first is ChargeUnknown) first else second
    }

    private fun findChargeOn(orderId: String, payDate: LocalDate): ChargeLookupResult = exec(
        "findCharge",
        orderId,
        HttpMethod.GET,
        "/v1/payments/orders/{orderId}?payDate=${payDate.format(PAY_DATE)}",
        null,
        null,
        ::ChargeUnknown,
        orderId,
    ) { http ->
        val json = http.json
        when {
            http.status == 404 && http.code == NOT_FOUND_PAYMENT -> ChargeLookupResult.NotFound

            // 승인된 뒤 취소돼도 승인 사실은 그대로다. 취소는 findCancel 의 몫이다
            http.status == 200 && json.text("orderId") == orderId && json.text("status") in APPROVED_STATUSES ->
                approved(json)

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
            null,
            ::CancelUnknown,
            request.orderId,
        ) { http ->
            when {
                http.status == 200 && http.json.text("orderId") == request.orderId ->
                    canceled(http.json, request.amountKrw)

                // 「이미 취소」와 「못 찾음」이 같은 코드다(페이플 PAYC0007). 응답으로 판정하지 않고 조회로 확정한다 — 취소돼 있으면 완료, 아니면 Unknown
                http.status == 409 && http.code == CANCEL_UNAVAILABLE ->
                    findCancel(FindCancelRequest(request.scope, request.orderId, request.approvedAt, request.amountKrw))
                        as? CancelCompleted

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
        return ChargeApproved(paymentKey, approvedAt, amount)
    }

    /** 마지막 취소 거래를 취소 사실로 본다. 금액이 [expectedAmount] 와 다른 응답은 취소·조회 모두 해석하지 않는다. */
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
                null,
                DeleteBillingKeyResult::Unknown,
                request.billingKey.reveal(),
            ) { http ->
                // 이미 없는 키도 PG 에 남은 것이 없다는 뜻이라 지운 것과 같다
                if (http.status == 200 || (http.status == 404 && http.code == NOT_FOUND_BILLING_KEY)) {
                    DeleteBillingKeyResult.Deleted
                } else {
                    null
                }
            }
        }

    /**
     * 요청을 보내고 [map] 으로 분류한다. [map] 이 null 을 주면(정의한 성공·거절·NotFound 가 아니면) Unknown 이다.
     * [pathVariable] 은 경로의 `{…}` 자리에 인코딩돼 들어간다(빌링키·주문번호가 URL 을 깨지 않게).
     */
    private fun <T : Any> exec(
        op: String,
        orderId: String?,
        method: HttpMethod,
        path: String,
        body: Map<String, Any>?,
        idempotencyKey: String?,
        unknown: (ProviderUnknownReason) -> T,
        pathVariable: String? = null,
        map: (Http) -> T?,
    ): T = classify(op, orderId, send(method, path, body, idempotencyKey, pathVariable), unknown, map)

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
        // 우리 요청이 원 요청과 달라졌다는 프로그래밍 오류 신호. 성공·거절로 바꾸지 않고 눈에 띄게만 남긴다
        if (http.code in REQUEST_CHANGED_CODES) {
            log.warn("fake PG 요청 불일치 감지: op={}, status={}, reason={}", op, http.status, http.code)
        }
        return if (http.status >= 500 || http.code == STILL_PROCESSING) {
            ProviderUnknownReason.SERVER_ERROR
        } else {
            ProviderUnknownReason.UNREADABLE_RESPONSE
        }
    }

    private fun send(
        method: HttpMethod,
        path: String,
        body: Map<String, Any>?,
        idempotencyKey: String?,
        pathVariable: String?,
    ): Outcome = try {
        val spec = restClient.method(method)
            .uri(path, *listOfNotNull(pathVariable).toTypedArray())
            .attribute(BillingPgHttpLog.PATH_TEMPLATE, path)
            .headers {
                it.setBasicAuth(properties.secretKey, "")
                idempotencyKey?.let { key -> it.set(IDEMPOTENCY_KEY, key) }
            }
        if (body != null) spec.contentType(MediaType.APPLICATION_JSON).body(mapper.writeValueAsString(body))
        spec.exchange { _, response -> Http(response.statusCode.value(), parse(response.body.readAllBytes())) }
    } catch (e: ResourceAccessException) {
        val causes = generateSequence<Throwable>(e) { it.cause }.toList()
        when {
            // 연결을 맺지 못했다 — 요청 바이트가 나가지 않았으니 PG 에 닿지 않은 것이 확실하다(연결 시간 초과는 가리지 못해 아래 TIMEOUT 이다)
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
        const val IDEMPOTENCY_KEY = "Idempotency-Key"
        const val CARD_REJECTED = "REJECT_CARD_PAYMENT"
        const val NOT_FOUND_PAYMENT = "NOT_FOUND_PAYMENT"
        const val CANCEL_UNAVAILABLE = "CANCEL_UNAVAILABLE"

        // 발급 멱등키가 처리 중일 때(발급만 멱등키를 쓴다)
        const val STILL_PROCESSING = "IDEMPOTENT_REQUEST_PROCESSING"
        const val NOT_FOUND_BILLING_KEY = "NOT_FOUND_BILLING_KEY"

        // fake 서버가 장부를 바꾸기 전에 내는 거절만 확정 거절이다. ALREADY_USED_AUTH_KEY 는 앞선 발급이 성공했을 수 있어 Unknown 이다
        val ISSUE_REJECT_CODES = setOf("INVALID_CARD_COMPANY", "INVALID_AUTH_KEY", "INVALID_REQUEST")

        // 승인 거절 코드와 그 상태. 모두 fake 서버가 효과 전에 낸다. DUPLICATED_ORDER_ID(409)는 앞선 승인이 있을 수 있고
        // 401 UNAUTHORIZED_KEY 는 설정 오류라 카드 거절로 확정하지 않는다(둘 다 Unknown)
        val CHARGE_DECLINES = mapOf(
            CARD_REJECTED to 403,
            "INVALID_CUSTOMER_KEY" to 400,
            "INVALID_REQUEST" to 400,
            "NOT_FOUND_BILLING_KEY" to 404,
        )

        // 발급 멱등키 본문 불일치와, 시도마다 한 번만 보내는 승인이 같은 주문번호로 두 번 나갔다는 신호
        val REQUEST_CHANGED_CODES = setOf("IDEMPOTENT_REQUEST_BODY_MISMATCH", "DUPLICATED_ORDER_ID")
        val APPROVED_STATUSES = setOf("DONE", "CANCELED")
        val CODE_FORMAT = Regex("[A-Z0-9_]{1,64}")
        val TIMEOUT = ProviderUnknownReason.TIMEOUT
        val CONNECTION = ProviderUnknownReason.CONNECTION

        /** PG 의 결제일자는 한국 날짜다. 날짜로 바꾸는 것은 포트가 아니라 어댑터의 일이다(D04 3번). */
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
