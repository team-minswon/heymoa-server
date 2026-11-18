package com.heymoa.billing.infra.nicepay

import com.heymoa.billing.application.BillingKeyIssueResult
import com.heymoa.billing.application.BillingProviderPort
import com.heymoa.billing.application.CancelCompleted
import com.heymoa.billing.application.CancelLookupResult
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
import com.heymoa.billing.application.TransactionDayResult
import com.heymoa.billing.domain.MaskedCard
import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.RemoteTransaction
import com.heymoa.billing.domain.SecretText
import com.heymoa.billing.domain.TestPaymentNotice
import com.heymoa.billing.infra.BillingPgHttpLog
import com.heymoa.billing.infra.BillingPgHttpLog.Companion.withBillingPgHttpLog
import com.heymoa.billing.infra.crypto.BillingSecretProperties
import com.heymoa.billing.infra.receiptUrlOrNull
import com.heymoa.common.infra.http.OutboundCallMetrics
import com.heymoa.shared.domain.BillingMode
import com.heymoa.shared.domain.BillingProvider
import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression
import org.springframework.core.env.Environment
import org.springframework.core.env.StandardEnvironment
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.stereotype.Component
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.net.ConnectException
import java.net.http.HttpClient
import java.net.http.HttpTimeoutException
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.UUID

/**
 * 나이스페이(포스타트) 신 API `/v1` 어댑터입니다. HTTP 클라이언트는 JDK `HttpClient`(HTTP/1.1)이고 POST 를 다시 보내지 않습니다.
 * `HttpURLConnection` 은 POST 를 몰래 한 번 다시 보낼 수 있어(`sun.net.http.retryPost`) 쓰지 않습니다.
 */
@Component
@ConditionalOnExpression("'\${billing.nicepay.client-key:}' != ''")
class NicepayBillingProvider(
    restClientBuilder: RestClient.Builder,
    private val properties: NicepayProperties,
    metrics: OutboundCallMetrics,
    secret: BillingSecretProperties,
    billing: BillingProperties,
    environment: Environment = StandardEnvironment(),
    private val listPageSize: Int = LIST_PAGE_SIZE,
) : BillingProviderPort {
    private val log = LoggerFactory.getLogger(javaClass)
    private val mapper = JsonMapper.builder().build()
    private val authorization = "Basic " + Base64.getEncoder()
        .encodeToString("${properties.clientKey}:${properties.secretKey}".toByteArray())

    private val restClient = restClientBuilder
        .withBillingPgHttpLog(metrics)
        .baseUrl(properties.host)
        .requestFactory(
            JdkClientHttpRequestFactory(
                HttpClient.newBuilder()
                    .version(HttpClient.Version.HTTP_1_1)
                    .connectTimeout(properties.connectTimeout)
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .build(),
            ).apply { setReadTimeout(properties.readTimeout) },
        )
        .build()

    override val provider = BillingProvider.NICEPAY

    init {
        require(properties.secretKey.toByteArray().size == NicepayEncData.KEY_BYTES) {
            "billing.nicepay.secret-key 는 32바이트여야 합니다"
        }
        require(secret.configured) { "billing.nicepay 를 켜면 billing.secret.key·salt 가 있어야 합니다" }
        require(
            !(
                environment.matchesProfiles("prod") && properties.mode == BillingMode.TEST &&
                    BillingProperties.ALL_WORKSPACES in billing.enforcedWorkspaceIds
                ),
        ) { "prod 프로필에서 billing.enforced-workspace-ids 가 `*` 이면 billing.nicepay.mode 는 LIVE 여야 합니다" }
    }

    override val merchantScope = ProviderScope(BillingProvider.NICEPAY, properties.mode, properties.clientKey)

    override fun testPaymentNotice(scope: ProviderScope): TestPaymentNotice? =
        TestPaymentNotice.SIMULATED_NO_CHARGE.takeIf { properties.mode == BillingMode.TEST }

    private fun foreign(op: String, requestScope: ProviderScope): Boolean {
        if (requestScope == merchantScope) return false
        log.warn("나이스페이 호출 생략: op={}, reason={}, requestMode={}", op, "SCOPE_MISMATCH", requestScope.mode)
        return true
    }

    override fun issueBillingKey(request: IssueBillingKeyRequest): BillingKeyIssueResult {
        if (foreign(
                "issue",
                request.scope,
            )
        ) {
            return BillingKeyIssueResult.Unknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        }
        val body = mapOf(
            "encData" to NicepayEncData.encrypt(request.card, properties.secretKey),
            "orderId" to request.orderId,
            "encMode" to NicepayEncData.MODE,
        )
        return classify(
            "issue",
            request.orderId,
            send(HttpMethod.POST, "/v1/subscribe/regist", body),
            BillingKeyIssueResult::Unknown,
        ) {
            val bid = it.json.field("bid")
            when {
                it.success && bid != null && it.orderIdIs(request.orderId) -> BillingKeyIssueResult.Issued(
                    SecretText(bid),
                    // 발급 응답만 카드사 이름을 `[KB국민]` 처럼 대괄호로 감싸 줍니다. 승인 응답과 관리자 화면은 대괄호가 없습니다
                    MaskedCard(
                        it.json.field("cardName")?.removeSurrounding("[", "]"),
                        "****" + request.card.last4,
                        null,
                    ),
                )

                it.status == OK && it.resultCode in ISSUE_DECLINES -> BillingKeyIssueResult.Rejected(it.resultCode!!)

                else -> null
            }
        }
    }

    override fun charge(request: ChargeRequest): ChargeResult {
        if (foreign("charge", request.scope)) return ChargeUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        val body = mapOf(
            "orderId" to request.orderId,
            "amount" to request.amountKrw,
            "goodsName" to request.orderName,
            "cardQuota" to "0",
            "useShopInterest" to false,
        )
        val outcome = send(HttpMethod.POST, "/v1/subscribe/{bid}/payments", body, request.billingKey.reveal())
        if (outcome is Failed && outcome.notSent) {
            log.info("나이스페이 응답 분류 완료: op={}, orderId={}, result={}", "charge", request.orderId, "ChargeNotSent")
            return ChargeNotSent(outcome.reason)
        }
        return classify<ChargeResult>("charge", request.orderId, outcome, ::ChargeUnknown) {
            when {
                it.success && it.orderIdIs(request.orderId) && it.json.field("status") == "paid" &&
                    it.json.long("amount") == request.amountKrw -> approved(it.json)

                // 주문번호 중복(A127 등)은 앞선 전송이 닿았다는 뜻일 수 있어 결과 불명으로 두고 조회로 확정합니다
                it.status == OK && it.resultCode in CHARGE_DECLINES && it.orderIdIs(request.orderId) ->
                    ChargeDeclined(
                        it.resultCode!!,
                        keyMissing = it.resultCode in KEY_MISSING,
                        retryable = it.resultCode in RETRYABLE_DECLINES,
                    )

                else -> null
            }
        }
    }

    /**
     * 응답을 못 받은 승인은 나이스페이가 어느 날로 잡았는지 몰라 전송 날짜, 다음 날, 전날을 차례로 봅니다(자정 경계와 서버 시계 차이).
     * 세 날짜 모두 HTTP 404 + [ORDER_NOT_FOUND] 일 때만 NotFound 이고, 이것도 승인이 없다는 증거는 아닙니다(늦게 잡힐 수 있습니다).
     */
    override fun findCharge(request: FindChargeRequest): ChargeLookupResult {
        if (foreign("findCharge", request.scope)) return ChargeUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        val sentOn = LocalDate.ofInstant(request.dispatchedAt, KST)
        var unknown: ChargeUnknown? = null
        for (day in listOf(sentOn, sentOn.plusDays(1), sentOn.minusDays(1))) {
            val found =
                classify<ChargeLookupResult>(
                    "findCharge",
                    request.orderId,
                    find(request.orderId, day),
                    ::ChargeUnknown,
                ) {
                    if (it.status == NOT_FOUND &&
                        it.resultCode == ORDER_NOT_FOUND
                    ) {
                        return@classify ChargeLookupResult.NotFound
                    }
                    if (!it.success || !it.orderIdIs(request.orderId)) return@classify null
                    when (it.json.field("status")) {
                        "paid" -> approved(it.json)
                        "partialCancelled" -> approved(it.json)?.copy(partiallyCanceled = true)
                        "cancelled" -> approved(it.json)?.copy(canceled = true)
                        "failed" -> ChargeDeclined(PAYMENT_FAILED)
                        else -> null
                    }
                }
            when (found) {
                is ChargeApproved, is ChargeDeclined -> return found
                is ChargeUnknown -> unknown = unknown ?: found
                ChargeLookupResult.NotFound -> Unit
            }
        }
        return unknown ?: ChargeLookupResult.NotFound
    }

    override fun cancel(request: CancelRequest): CancelResult {
        if (foreign("cancel", request.scope)) return CancelUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        val original = when (val found = findOrder(request.orderId, request.approvedAt)) {
            is Found -> found
            is NotFound -> return CancelUnknown(found.reason)
        }
        val tid = original.json.field("tid")
        if (foreignTid(request.orderId, tid, request.paymentKey)) return CancelUnknown(UNREADABLE)
        canceled(original.json, request.amountKrw)?.let { return it }
        if (original.json.field("status") != "paid" || original.json.long("balanceAmt") != request.amountKrw) {
            return CancelUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        }
        val body = mapOf("reason" to request.reasonCode, "orderId" to request.orderId)
        val outcome = send(HttpMethod.POST, "/v1/payments/{tid}/cancel", body, tid)
        return classify<CancelResult>("cancel", request.orderId, outcome, ::CancelUnknown) {
            (if (it.success && it.orderIdIs(request.orderId)) canceled(it.json, request.amountKrw) else null)
                ?: findCancel(
                    FindCancelRequest(
                        request.scope,
                        request.orderId,
                        request.approvedAt,
                        request.amountKrw,
                        request.paymentKey,
                    ),
                ) as? CancelCompleted
        }
    }

    override fun findCancel(request: FindCancelRequest): CancelLookupResult {
        if (foreign("findCancel", request.scope)) return CancelUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        val found = when (val order = findOrder(request.orderId, request.approvedAt)) {
            is Found -> order
            is NotFound -> return CancelUnknown(order.reason)
        }
        if (foreignTid(request.orderId, found.json.field("tid"), request.paymentKey)) return CancelUnknown(UNREADABLE)
        return canceled(found.json, request.amountKrw)
            ?: if (found.json.field("status") == "paid") CancelLookupResult.NotFound else CancelUnknown(UNREADABLE)
    }

    private fun foreignTid(orderId: String, tid: String?, expected: String): Boolean {
        if (tid == expected) return false
        log.warn("나이스페이 취소 대상 거래 불일치: orderId={}, reason={}", orderId, "TID_MISMATCH")
        return true
    }

    /**
     * 샌드박스의 망취소 응답: 승인된 주문은 200 `0000`, 같은 주문을 또 보내면 200 [ALREADY_CANCELED], 승인된 적 없는 주문은 404 [ORDER_NOT_FOUND] 입니다.
     */
    override fun netCancel(request: NetCancelRequest): NetCancelResult {
        if (foreign("netCancel", request.scope)) return NetCancelResult.Unknown(UNREADABLE)
        val outcome = send(HttpMethod.POST, "/v1/payments/netcancel", mapOf("orderId" to request.orderId))
        return classify<NetCancelResult>("netCancel", request.orderId, outcome, NetCancelResult::Unknown) {
            val sameOrder = it.json.field("orderId").let { orderId -> orderId == null || orderId == request.orderId }
            when {
                it.success && sameOrder && it.json.field("status") == "cancelled" -> NetCancelResult.Canceled
                it.status == OK && it.resultCode == ALREADY_CANCELED -> NetCancelResult.AlreadyCanceled
                it.status == NOT_FOUND && it.resultCode == ORDER_NOT_FOUND -> NetCancelResult.NotFound
                else -> null
            }
        }
    }

    override fun deleteBillingKey(request: DeleteBillingKeyRequest): DeleteBillingKeyResult {
        if (foreign("deleteBillingKey", request.scope)) {
            return DeleteBillingKeyResult.Unknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        }
        // 빌키 삭제도 상점 거래 번호(`orderId`)가 필수라 매번 새로 만듭니다
        val body = mapOf("orderId" to "del" + UUID.randomUUID().toString().replace("-", ""))
        val outcome = send(HttpMethod.POST, "/v1/subscribe/{bid}/expire", body, request.billingKey.reveal())
        return classify("deleteBillingKey", null, outcome, DeleteBillingKeyResult::Unknown) {
            // A126 「이미 삭제된 빌키이거나 존재하지 않은 빌키」도 대행사에 남은 것이 없다는 뜻입니다
            if (it.success || (it.status == OK && it.resultCode == KEY_GONE)) DeleteBillingKeyResult.Deleted else null
        }
    }

    /**
     * 신 API 문서에 없는 주소라 응답 모양은 샌드박스에서 본 것이 근거입니다. 거래 없는 날은 `9999` + `transactions=null` 입니다.
     * 한 줄은 원거래 하나의 지금 상태라 `cancelled` 는 승인과 전액 취소 둘로 펼칩니다. 승인의 원격 키는 `tid + ":paid"` 입니다(취소와 같은 키면 지문 충돌로 격리됩니다).
     * 목록은 승인일로 묶이고 `transactionAt` 은 날짜만 오며 취소된 줄은 취소일로 바뀌어(2026-11-18 샌드박스), 승인은 조회한 날, 취소는 그 날짜의 0시(KST)입니다.
     */
    fun listTransactions(scope: ProviderScope, day: LocalDate): TransactionDayResult {
        if (foreign("listTransactions", scope)) return TransactionDayResult.Incomplete("SCOPE_MISMATCH")
        val read = mutableListOf<RemoteTransaction>()
        var last: Http? = null
        var pages = 0
        val result = run {
            var sequence: Long? = null
            while (pages < MAX_LIST_PAGES) {
                pages++
                // startingSequence 는 영문 매뉴얼 저장소(nicepay-manual-eng)의 베타 문서에만 있는 인자입니다
                val path = "/v1/transactions?date={date}&limit=$listPageSize" +
                    (sequence?.let { "&startingSequence=$it" } ?: "")
                val outcome = send(HttpMethod.GET, path, null, day.format(ORDER_DATE))
                val http = outcome as? Http
                    ?: return@run TransactionDayResult.Incomplete((outcome as Failed).reason.name, read.toList())
                last = http
                val page = when (val fetched = page(http, day)) {
                    is Page -> fetched
                    is PageFailed -> return@run TransactionDayResult.Incomplete(fetched.reason, read.toList())
                }
                read += page.rows
                if (!page.hasMore) return@run TransactionDayResult.Complete(read.toList())
                val next = page.next?.takeIf { it > (sequence ?: 1L) }
                    ?: return@run TransactionDayResult.Incomplete(NO_PROGRESS, read.toList())
                sequence = next
            }
            TransactionDayResult.Incomplete(PAGE_LIMIT, read.toList())
        }
        result.transactions.filter { it.status !in KNOWN_STATUSES }.groupingBy { it.status }.eachCount()
            .forEach { (status, count) -> log.warn("나이스페이 거래 조회 모르는 상태: status={}, count={}", status, count) }
        log.info(
            "나이스페이 응답 분류 완료: op={}, day={}, statusCode={}, errorCode={}, result={}, pageCount={}, count={}",
            "listTransactions",
            day,
            last?.status,
            last?.resultCode,
            result.javaClass.simpleName,
            pages,
            result.transactions.size,
        )
        return result
    }

    private fun page(http: Http, day: LocalDate): PageRead {
        val pagination = http.json?.get("pagination")
        if (http.status == OK && http.resultCode == NO_RESULT && pagination.long("count") == 0L) {
            return Page(emptyList(), hasMore = false, next = null)
        }
        if (!http.success) {
            val code = http.resultCode?.takeIf { http.status == OK }
            return PageFailed(code ?: unknownReason(http).name)
        }
        val rows = http.json?.get("transactions")?.takeIf { it.isArray }
        val hasMore = pagination?.get("hasMore")?.takeIf { it.isBoolean }
        if (rows == null || hasMore == null) return PageFailed(UNREADABLE.name)
        val read = (0 until rows.size()).map { toRemote(rows[it], day) ?: return PageFailed(UNREADABLE.name) }.flatten()
        return Page(read, hasMore.asBoolean(), pagination.long("nextSequence"))
    }

    private sealed interface PageRead

    private class Page(val rows: List<RemoteTransaction>, val hasMore: Boolean, val next: Long?) : PageRead

    private class PageFailed(val reason: String) : PageRead

    private fun toRemote(node: JsonNode, day: LocalDate): List<RemoteTransaction>? {
        val tid = node.field("tid") ?: return null
        val original = node.field("originalTid") ?: tid
        val orderId = node.field("orderId") ?: return null
        val status = node.field("transactionStatus")?.takeIf(STATUS_FORMAT::matches) ?: return null
        val amount = node.long("amount") ?: return null
        val currency = node.field("currency") ?: return null
        val at =
            node.field("transactionAt")?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() } ?: return null
        fun row(key: String, remoteStatus: String, on: LocalDate) =
            RemoteTransaction(key, original, orderId, remoteStatus, amount, currency, on.atStartOfDay(KST).toInstant())
        val approval = row(original + APPROVAL_KEY_SUFFIX, APPROVED, day)
        return when (status) {
            "paid" -> listOf(approval)
            "cancelled" -> listOf(approval, row(tid, CANCELED, at))
            else -> listOf(row("$tid:$status", status, at))
        }
    }

    private sealed interface Order

    private class Found(val json: JsonNode) : Order

    private class NotFound(val reason: ProviderUnknownReason) : Order

    /** 주문일자는 승인 요청 날짜라 승인 시각보다 하루 앞설 수 있어 원 승인 날짜와 그 전날을 봅니다. */
    private fun findOrder(orderId: String, approvedAt: Instant): Order {
        val approvedOn = LocalDate.ofInstant(approvedAt, KST)
        var reason = UNREADABLE
        for (day in listOf(approvedOn, approvedOn.minusDays(1))) {
            when (val outcome = find(orderId, day)) {
                is Http -> if (outcome.success && outcome.orderIdIs(orderId) && outcome.json != null) {
                    log.info(
                        "나이스페이 응답 분류 완료: op={}, orderId={}, statusCode={}, result={}",
                        "find",
                        orderId,
                        OK,
                        "Found",
                    )
                    return Found(outcome.json)
                }

                is Failed -> reason = outcome.reason
            }
        }
        log.info("나이스페이 응답 분류 완료: op={}, orderId={}, result={}", "find", orderId, "NotFound")
        return NotFound(reason)
    }

    private fun find(orderId: String, day: LocalDate): Outcome =
        send(HttpMethod.GET, "/v1/payments/find/{orderId}?orderDate=${day.format(ORDER_DATE)}", null, orderId)

    private fun approved(json: JsonNode?): ChargeApproved? {
        val tid = json.field("tid") ?: return null
        val amount = json.long("amount") ?: return null
        val paidAt = json.instant("paidAt") ?: return null
        return ChargeApproved(tid, paidAt, amount, receiptUrlOrNull(json.field("receiptUrl")))
    }

    private fun canceled(json: JsonNode?, expectedAmount: Long): CancelCompleted? {
        if (json.field("status") != "cancelled" || json.long("amount") != expectedAmount ||
            json.long("balanceAmt") != 0L
        ) {
            return null
        }
        val last = json?.path("cancels")?.takeIf { it.isArray && it.size() > 0 }?.let { it[it.size() - 1] }
        val transactionKey = json.field("cancelledTid") ?: last.field("tid") ?: return null
        val canceledAt = json.instant("cancelledAt") ?: last.instant("cancelledAt") ?: return null
        return CancelCompleted(transactionKey, canceledAt)
    }

    private fun <T : Any> classify(
        op: String,
        orderId: String?,
        outcome: Outcome,
        unknown: (ProviderUnknownReason) -> T,
        map: (Http) -> T?,
    ): T {
        val http = outcome as? Http
        val result = http?.let(map) ?: unknown((outcome as? Failed)?.reason ?: unknownReason(http!!))
        if (http?.resultCode in MERCHANT_CONFIG_CODES) {
            log.warn("나이스페이 상점 설정 오류 응답: op={}, orderId={}, errorCode={}", op, orderId, http?.resultCode)
        }
        log.info(
            "나이스페이 응답 분류 완료: op={}, orderId={}, statusCode={}, errorCode={}, result={}",
            op,
            orderId,
            http?.status,
            http?.resultCode,
            result.javaClass.simpleName,
        )
        return result
    }

    private fun unknownReason(http: Http): ProviderUnknownReason =
        if (http.status >= SERVER_ERROR) ProviderUnknownReason.SERVER_ERROR else UNREADABLE

    private fun send(method: HttpMethod, path: String, body: Map<String, Any>?, pathVariable: String? = null): Outcome =
        try {
            val spec = restClient.method(method)
                .uri(path, *listOfNotNull(pathVariable).toTypedArray())
                .attribute(BillingPgHttpLog.PATH_TEMPLATE, path.substringBefore('?'))
                .header("Authorization", authorization)
            if (body != null) spec.contentType(MediaType.APPLICATION_JSON).body(mapper.writeValueAsString(body))
            spec.exchange { _, response -> Http(response.statusCode.value(), parse(response.body.readAllBytes())) }
        } catch (e: ResourceAccessException) {
            val causes = generateSequence<Throwable>(e) { it.cause }.toList()
            when {
                // 연결을 맺지 못해 요청이 나가지 않았습니다. JDK 의 HttpConnectTimeoutException 도 ConnectException 을 원인으로 안고 와 여기서 걸립니다
                causes.any { it is ConnectException } -> Failed(ProviderUnknownReason.CONNECTION, notSent = true)

                causes.any {
                    it is HttpTimeoutException || it is java.net.SocketTimeoutException
                } -> Failed(ProviderUnknownReason.TIMEOUT)

                else -> Failed(ProviderUnknownReason.CONNECTION)
            }
        } catch (e: RestClientException) {
            Failed(UNREADABLE)
        }

    private fun parse(bytes: ByteArray): JsonNode? = try {
        mapper.readTree(bytes).takeIf { it.isObject }
    } catch (e: JacksonException) {
        null
    }

    private sealed interface Outcome

    private class Http(val status: Int, val json: JsonNode?) : Outcome {
        val resultCode: String? get() = json.field("resultCode")?.takeIf(CODE_FORMAT::matches)
        val success: Boolean get() = status == OK && resultCode == SUCCESS

        fun orderIdIs(orderId: String): Boolean = json.field("orderId") == orderId
    }

    private class Failed(val reason: ProviderUnknownReason, val notSent: Boolean = false) : Outcome

    private companion object {
        const val OK = 200
        const val NOT_FOUND = 404

        /** 주문번호 조회의 「거래 없음」입니다(샌드박스: 실패한 승인·없는 주문 모두 404 + 이 코드). */
        const val ORDER_NOT_FOUND = "U107"
        const val SERVER_ERROR = 500
        const val SUCCESS = "0000"
        const val KEY_GONE = "A126"

        /** 망취소의 「이미 취소된 거래」입니다(샌드박스: 같은 주문을 두 번째로 망취소하면 200 + 이 코드). */
        const val ALREADY_CANCELED = "2015"
        const val PAYMENT_FAILED = "PAYMENT_FAILED"
        const val NO_RESULT = "9999"
        const val NO_PROGRESS = "NO_PROGRESS"
        const val PAGE_LIMIT = "PAGE_LIMIT"
        const val APPROVAL_KEY_SUFFIX = ":paid"

        /** 영문 매뉴얼의 `limit` 최대가 500 입니다. */
        const val LIST_PAGE_SIZE = 500

        const val MAX_LIST_PAGES = 20

        const val APPROVED = "DONE"
        const val CANCELED = "CANCELED"
        val KNOWN_STATUSES = setOf(APPROVED, CANCELED)
        val STATUS_FORMAT = Regex("[A-Za-z_]{1,40}")
        val UNREADABLE = ProviderUnknownReason.UNREADABLE_RESPONSE

        val CARD_DECLINES = setOf("3011", "3021", "3053", "3057", "3095")

        /** 빌키가 없거나 지워졌다는 코드입니다. 실패한 승인은 주문번호 조회에 나오지 않아(404 U107) 결과 불명으로 두면 조회가 끝내 확정하지 못합니다. */
        val KEY_MISSING = setOf("U309", "U115", "A124", "A125", "A126", "A223")

        /** 같은 카드로 다시 청구하면 승인될 수 있는 거절입니다. 포스타트는 한도 초과·잔액 부족 전용 코드가 없고 3095(카드사 실패 응답) 하나로 줍니다. */
        val RETRYABLE_DECLINES = setOf("3095")

        /** 주문번호 중복(P015·U112·A127)은 앞선 전송이 닿았다는 뜻일 수 있어 여기 넣지 않습니다. */
        val CHARGE_DECLINES = CARD_DECLINES + KEY_MISSING

        val ISSUE_DECLINES = CARD_DECLINES + setOf("F112", "F118")

        val MERCHANT_CONFIG_CODES = setOf("3012", "3013", "3014", "F115", "F116", "F117")

        val CODE_FORMAT = Regex("[A-Za-z0-9_]{1,16}")

        val KST: ZoneId = ZoneId.of("Asia/Seoul")
        val ORDER_DATE: DateTimeFormatter = DateTimeFormatter.BASIC_ISO_DATE
    }
}

/** 문서의 응답 예시가 필드 대소문자를 섞어 써서(`ResultCode`·`BID`) 정확한 이름이 없으면 대소문자를 무시하고 찾습니다. */
private fun JsonNode?.node(field: String): JsonNode? {
    if (this == null) return null
    if (has(field)) return get(field)
    return properties().firstOrNull { it.key.equals(field, ignoreCase = true) }?.value
}

private fun JsonNode?.field(field: String): String? =
    node(field)?.takeIf { it.isString }?.asString()?.takeIf { it.isNotEmpty() && it != "0" }

private fun JsonNode?.long(field: String): Long? = node(field)?.takeIf { it.isIntegralNumber }?.asLong()

private fun JsonNode?.instant(field: String): Instant? = field(field)?.let {
    runCatching { OffsetDateTime.parse(it, NicepayTime.TIMESTAMP).toInstant() }.getOrNull()
}

/** 문서 예시 `2023-02-14T18:41:25.000+0900`(콜론 없는 오프셋)과 ISO 꼴을 모두 읽습니다. */
private object NicepayTime {
    val TIMESTAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss[.SSS][XXX][XX]")
}
