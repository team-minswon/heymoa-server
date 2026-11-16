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
 * 나이스페이(포스타트) 신 API `/v1` 어댑터(APP-1600). 근거는 공식 매뉴얼 사본(`결제-기능-추가/조사/자료/nicepay/`)이다.
 * **나이스페이 호출은 이 파일에만 있다** — 빌링 문서(`payment-subscribe`)가 2026-11-12 공식 저장소에서 지워져, 다른 문서(표준 API)로 갈아
 * 끼울 때 이 파일만 바꾸면 되게 둔다.
 *
 * | 호출 | 경로 |
 * | --- | --- |
 * | 빌키 발급 | `POST /v1/subscribe/regist` (`encData` A2, `orderId`) |
 * | 빌키 승인 | `POST /v1/subscribe/{bid}/payments` (`orderId`·`amount`·`goodsName`·일시불 `cardQuota=0`·`useShopInterest=false`) |
 * | 승인 조회 | `GET /v1/payments/find/{orderId}?orderDate=YYYYMMDD` (주문일자 필수, KST) |
 * | 전액 취소 | `POST /v1/payments/{tid}/cancel` (`reason`·`orderId`, `cancelAmt` 생략 = 전액). tid 는 주문번호 조회로 얻는다 |
 * | 빌키 삭제 | `POST /v1/subscribe/{bid}/expire` (`orderId`) |
 * | 망취소 | `POST /v1/payments/netcancel` (`orderId` 만. 샌드박스는 `ediDate`·`signData` 없이 받았다, 2026-11-13) |
 * | 거래 목록 | `GET /v1/transactions?date=YYYYMMDD&limit=500[&startingSequence=N]` — **신 API 문서에 없다**. [NicepayTransactionLister] 가 켜졌을 때만 부른다 |
 *
 * **가르기**: `resultCode=0000` 이고 응답이 요청과 맞을 때만 성공. 카드사가 거절했다는 것이 분명한 코드([CARD_DECLINES])와, 승인에서
 * 빌키가 없거나 지워졌다는 코드([KEY_MISSING])만 확정 거절.
 * 그 밖의 모든 것(응답 시간 초과·5xx·해석 불가·모르는 코드·주문번호 중복)은 결과 불명이다. 승인의 연결 수립 실패(거부·연결 시간 초과)만
 * 「보내지 못했음」이다.
 * HTTP 클라이언트는 JDK `HttpClient`(HTTP/1.1)이고 자동 재전송을 하지 않는다 — POST 는 `jdk.httpclient.enableAllMethodRetry` 가 꺼져
 * (기본값) 다시 보내지 않는다. `HttpURLConnection` 은 POST 를 몰래 한 번 다시 보낼 수 있어(`sun.net.http.retryPost`) 쓰지 않는다.
 * 가맹점 설정·계약 문제 코드([MERCHANT_CONFIG_CODES])는 카드 거절로 보이지 않게 결과 불명으로 두고 WARN 을 남긴다.
 *
 * 로그에는 op·orderId·HTTP 상태·`resultCode`·분류만 남긴다(키·빌키·`encData`·카드 정보·응답 본문 금지). 경계 로그는 [BillingPgHttpLog] 가
 * 경로 템플릿으로 남긴다.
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
    /** 거래 목록 한 쪽의 건수. 시험이 작은 값으로 쪽 넘기기를 본다(설정 키는 두지 않는다). */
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
        // 발급된 빌링키를 암호화하지 못하면 PG 에만 키가 남고 우리는 잃는다 — 카드를 받기 전에 기동에서 막는다
        require(secret.configured) { "billing.nicepay 를 켜면 billing.secret.key·salt 가 있어야 합니다" }
        // 샌드박스 키로 모든 공간을 열면 청구 없이 Pro 가 열린다. 공간 몇 개만 연 TEST(심사용 부분 개방)는 허용한다
        require(
            !(
                environment.matchesProfiles("prod") && properties.mode == BillingMode.TEST &&
                    BillingProperties.ALL_WORKSPACES in billing.enforcedWorkspaceIds
                ),
        ) { "prod 프로필에서 billing.enforced-workspace-ids 가 `*` 이면 billing.nicepay.mode 는 LIVE 여야 합니다" }
    }

    /** 상점은 client key 로 가린다(설정이 가리키는 상점이 곧 이 키 쌍이다). */
    override val merchantScope = ProviderScope(BillingProvider.NICEPAY, properties.mode, properties.clientKey)

    /** 샌드박스는 결제가 발생하지 않는다(`common_test.md` 「샌드박스 장점」). 운영은 실결제라 안내가 없다. */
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
                    // 발급 응답만 카드사 이름을 `[KB국민]` 처럼 대괄호로 감싸 준다. 승인 응답과 관리자 화면은 대괄호 없이 준다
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

                // 주문번호 중복(A127 등)은 앞선 전송이 닿았다는 뜻일 수 있다 — 결과 불명으로 두고 조회로 확정한다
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
     * 주문번호 + 주문일자(KST)로 찾는다. 응답을 못 받은 승인은 나이스페이가 어느 날로 잡았는지 모르니 전송 날짜, 다음 날, 전날을 차례로
     * 본다(자정 경계). 다음 날은 PG 가 자정을 넘겨 받은 경우, 전날은 서버 시계가 PG 보다 조금 빨라 자정 직후에 보낸 승인이 PG 에서 전날로
     * 잡힌 경우다. 확정 사실(승인·실패)이 하나라도 있으면 그것이다. 세 날짜 모두 정확히 HTTP 404 + [ORDER_NOT_FOUND] 이면 NotFound(PG 가
     * 「없다」고 답함)이고, 하나라도 통신 실패·5xx·해석 불가·다른 코드면 불명(물어보지 못함)이다. 승인 복구에서는 둘 다 UNKNOWN 으로 남고 시도의
     * 코드로만 갈린다 — NotFound 도 승인이 없다는 증거는 아니다(늦게 잡힐 수 있다).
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
                        // 승인된 뒤 취소돼도 승인 사실은 그대로다. 취소 사실은 findCancel 의 몫이고, 전액 취소는 표시만 한다
                        "paid", "partialCancelled" -> approved(it.json)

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

    /** 원 거래의 tid 를 주문번호 조회로 얻어 전액 취소한다. 취소 응답이 성공이 아니면 조회로 확정한다(취소돼 있으면 완료, 아니면 불명). */
    override fun cancel(request: CancelRequest): CancelResult {
        if (foreign("cancel", request.scope)) return CancelUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        val original = when (val found = findOrder(request.orderId, request.approvedAt)) {
            is Found -> found
            is NotFound -> return CancelUnknown(found.reason)
        }
        canceled(original.json, request.amountKrw)?.let { return it }
        val tid = original.json.field("tid")
        if (original.json.field("status") != "paid" || original.json.long("balanceAmt") != request.amountKrw ||
            tid == null
        ) {
            return CancelUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        }
        val body = mapOf("reason" to request.reasonCode, "orderId" to request.orderId)
        val outcome = send(HttpMethod.POST, "/v1/payments/{tid}/cancel", body, tid)
        return classify<CancelResult>("cancel", request.orderId, outcome, ::CancelUnknown) {
            (if (it.success && it.orderIdIs(request.orderId)) canceled(it.json, request.amountKrw) else null)
                ?: findCancel(FindCancelRequest(request.scope, request.orderId, request.approvedAt, request.amountKrw))
                    as? CancelCompleted
        }
    }

    override fun findCancel(request: FindCancelRequest): CancelLookupResult {
        if (foreign("findCancel", request.scope)) return CancelUnknown(ProviderUnknownReason.UNREADABLE_RESPONSE)
        return when (val found = findOrder(request.orderId, request.approvedAt)) {
            is NotFound -> CancelUnknown(found.reason)

            is Found -> canceled(found.json, request.amountKrw)
                ?: if (found.json.field("status") == "paid") CancelLookupResult.NotFound else CancelUnknown(UNREADABLE)
        }
    }

    /**
     * 망취소. 샌드박스에서 본 답(2026-11-13·14): 승인된 주문은 200 `0000` + `status=cancelled`, 같은 주문을 또 보내면 200 [ALREADY_CANCELED],
     * 승인된 적 없거나 실패한 주문은 404 [ORDER_NOT_FOUND]. 그 밖(시간 초과·5xx·`2020` 유효 시간 초과·해석 불가)은 결과 불명이다.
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
        // 빌키 삭제도 상점 거래 번호가 필수다. 우리 쪽에 남길 것이 없어 매번 새로 만든다
        val body = mapOf("orderId" to "del" + UUID.randomUUID().toString().replace("-", ""))
        val outcome = send(HttpMethod.POST, "/v1/subscribe/{bid}/expire", body, request.billingKey.reveal())
        return classify("deleteBillingKey", null, outcome, DeleteBillingKeyResult::Unknown) {
            // A126 「이미 삭제된 빌키이거나 존재하지 않은 빌키」도 대행사에 남은 것이 없다는 뜻이다
            if (it.success || (it.status == OK && it.resultCode == KEY_GONE)) DeleteBillingKeyResult.Deleted else null
        }
    }

    /**
     * 그날(KST) 상점 거래 목록(거래 대사 수집, APP-1561). 신 API 문서에 없는 주소라 응답 모양은 샌드박스에서 본 것(2026-11-12)이 근거다 —
     * `resultCode=0000` + `pagination{hasMore, nextSequence}` + `transactions[]`, 거래 없는 날은 `9999` + `pagination.count=0` +
     * `transactions=null`. `hasMore` 가 참인 동안 `startingSequence=nextSequence` 로 다음 쪽을 이어 읽는다. 다음 쪽 번호가 앞으로 가지
     * 않거나([NO_PROGRESS]) [MAX_LIST_PAGES] 쪽을 넘기거나([PAGE_LIMIT]) 한 쪽이라도 못 읽으면 읽은 데까지를 덜 읽음으로 준다.
     *
     * 한 줄은 원거래 하나와 **지금 상태**다(승인·취소가 따로 오지 않는다). 포트 어휘로 옮기면 `paid` 는 승인(DONE) 하나, `cancelled` 는
     * 승인(DONE)과 전액 취소(CANCELED) 둘이다. 원격 키는 취소가 그 줄의 `tid`(단건 조회의 `cancels[].tid` 와 같아 우리 환불 키와 맞는다),
     * 승인은 `원거래 tid + ":paid"` 다 — 둘이 같은 키를 쓰면 지문 충돌로 격리된다. 그 밖의 상태(`partialCancelled`·`failed` 등)는 원문
     * 그대로 넘겨 분류가 `UNSUPPORTED_STATUS` 로 격리한다. `transactionAt` 은 날짜만 채워져 있어 시각은 그날 0시(KST)다.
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
                // startingSequence 는 영문 매뉴얼 저장소(nicepay-manual-eng)의 베타 문서에만 있는 인자다
                val path = "/v1/transactions?date={date}&limit=$listPageSize" +
                    (sequence?.let { "&startingSequence=$it" } ?: "")
                val outcome = send(HttpMethod.GET, path, null, day.format(ORDER_DATE))
                val http = outcome as? Http
                    ?: return@run TransactionDayResult.Incomplete((outcome as Failed).reason.name, read.toList())
                last = http
                val page = when (val fetched = page(http)) {
                    is Page -> fetched
                    is PageFailed -> return@run TransactionDayResult.Incomplete(fetched.reason, read.toList())
                }
                read += page.rows
                if (!page.hasMore) return@run TransactionDayResult.Complete(read.toList())
                // 번호가 앞으로 가지 않으면 같은 쪽을 되풀이해 읽는다
                val next = page.next?.takeIf { it > (sequence ?: 1L) }
                    ?: return@run TransactionDayResult.Incomplete(NO_PROGRESS, read.toList())
                sequence = next
            }
            // 한 날이 이만큼이면 번호가 돌고 있다 — 덜 읽음으로 두면 다음 수집이 다시 보고, 계속되면 날짜 놓침 ERROR 가 된다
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

    private fun page(http: Http): PageRead {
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
        // 한 줄이라도 못 읽으면 그 쪽을 다 읽은 것으로 치지 않는다
        val read = (0 until rows.size()).map { toRemote(rows[it]) ?: return PageFailed(UNREADABLE.name) }.flatten()
        return Page(read, hasMore.asBoolean(), pagination.long("nextSequence"))
    }

    private sealed interface PageRead

    private class Page(val rows: List<RemoteTransaction>, val hasMore: Boolean, val next: Long?) : PageRead

    private class PageFailed(val reason: String) : PageRead

    private fun toRemote(node: JsonNode): List<RemoteTransaction>? {
        val tid = node.field("tid") ?: return null
        val original = node.field("originalTid") ?: tid
        val orderId = node.field("orderId") ?: return null
        val status = node.field("transactionStatus")?.takeIf(STATUS_FORMAT::matches) ?: return null
        val amount = node.long("amount") ?: return null
        val currency = node.field("currency") ?: return null
        val at =
            node.field("transactionAt")?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() } ?: return null
        fun row(key: String, remoteStatus: String) =
            RemoteTransaction(key, original, orderId, remoteStatus, amount, currency, at.atStartOfDay(KST).toInstant())
        return when (status) {
            "paid" -> listOf(row(original + APPROVAL_KEY_SUFFIX, APPROVED))
            "cancelled" -> listOf(row(original + APPROVAL_KEY_SUFFIX, APPROVED), row(tid, CANCELED))
            else -> listOf(row("$tid:$status", status))
        }
    }

    private sealed interface Order

    private class Found(val json: JsonNode) : Order

    private class NotFound(val reason: ProviderUnknownReason) : Order

    /** 취소·취소 조회는 원 승인 시각의 날짜와 그 전날을 본다(주문일자는 승인 요청 날짜라 승인 시각보다 하루 앞설 수 있다). */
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

    /** 전액 취소된 거래만 취소 사실로 본다(잔액 0, 승인 금액이 기대한 금액). 부분 취소는 해석하지 않는다. */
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
            // 카드 문제가 아니라 상점 설정·계약 문제다. 사용자에게 카드 거절로 보이지 않게 결과 불명으로 두고 운영자가 보게 한다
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
                // 연결을 맺지 못했다(거부·연결 시간 초과) — 요청 바이트가 나가지 않았다.
                // JDK HttpClient 의 연결 시간 초과(HttpConnectTimeoutException)는 ConnectException 을 원인으로 안고 와 여기서 걸린다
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

        /** 응답에 주문번호가 있으면 요청과 같아야 한다. */
        fun orderIdIs(orderId: String): Boolean = json.field("orderId") == orderId
    }

    private class Failed(val reason: ProviderUnknownReason, val notSent: Boolean = false) : Outcome

    private companion object {
        const val OK = 200
        const val NOT_FOUND = 404

        /** 주문번호 조회의 「거래 없음」(2026-11-13 샌드박스: 실패한 승인·없는 주문 모두 404 + 이 코드). */
        const val ORDER_NOT_FOUND = "U107"
        const val SERVER_ERROR = 500
        const val SUCCESS = "0000"
        const val KEY_GONE = "A126"

        /** 망취소의 「이미 취소된 거래」(2026-11-13 샌드박스: 같은 주문을 두 번째로 망취소하면 200 + 이 코드). */
        const val ALREADY_CANCELED = "2015"
        const val PAYMENT_FAILED = "PAYMENT_FAILED"
        const val NO_RESULT = "9999"
        const val NO_PROGRESS = "NO_PROGRESS"
        const val PAGE_LIMIT = "PAGE_LIMIT"
        const val APPROVAL_KEY_SUFFIX = ":paid"

        /** 거래 목록 한 쪽의 건수. 영문 매뉴얼의 `limit` 최대가 500 이다(샌드박스는 501 도 오류 없이 받았다). */
        const val LIST_PAGE_SIZE = 500

        /** 한 날에 넘길 쪽 수 상한. 500 × 20 = 1만 건이면 하루 거래로 충분하다. */
        const val MAX_LIST_PAGES = 20

        /** 거래 대사 분류기([com.heymoa.billing.application.ClassifyRemoteTransactionsHandler])의 승인·전액 취소 어휘. */
        const val APPROVED = "DONE"
        const val CANCELED = "CANCELED"
        val KNOWN_STATUSES = setOf(APPROVED, CANCELED)
        val STATUS_FORMAT = Regex("[A-Za-z_]{1,40}")
        val UNREADABLE = ProviderUnknownReason.UNREADABLE_RESPONSE

        /**
         * 카드(카드사)가 거절했다는 것이 분명한 코드(`common_code.md`): 카드번호 오류·유효기간 오류·확인 불가 해외카드·인증 불가카드·
         * 카드사 실패 응답.
         */
        val CARD_DECLINES = setOf("3011", "3021", "3053", "3057", "3095")

        /**
         * 빌키가 없거나 지워졌다는 코드(`common_code.md`): 발급되지 않은 BID(U309)·삭제 처리된 BID(U115)와 A124·A125·A126·A223.
         * 실패한 승인은 주문번호 조회에 나오지 않아(404 U107, 2026-11-13 샌드박스) 결과 불명으로 두면 조회가 끝내 확정하지 못한다.
         */
        val KEY_MISSING = setOf("U309", "U115", "A124", "A125", "A126", "A223")

        /**
         * 같은 카드로 다시 청구하면 승인될 수 있는 거절(APP-1629). 포스타트는 한도 초과·잔액 부족 전용 코드가 없고 카드사 거절을 3095(카드사 실패
         * 응답) 하나로 준다. 카드번호·유효기간·인증 불가 카드·빌키 없음은 다시 보내도 같다.
         */
        val RETRYABLE_DECLINES = setOf("3095")

        /** 빌키 승인의 확정 거절. 주문번호 중복(P015·U112·A127)은 여기 없다 — 앞선 전송이 닿았다는 뜻일 수 있다. */
        val CHARGE_DECLINES = CARD_DECLINES + KEY_MISSING

        /** 빌키 발급에서는 여기에 유효하지 않은 카드번호(card_bin 없음)·사용 불가 카드가 더해진다. */
        val ISSUE_DECLINES = CARD_DECLINES + setOf("F112", "F118")

        /** 상점 설정·계약 문제(`common_code.md`): 카드가맹점 정보 미확인·개시 안됨·정보 오류, 빌키 발급 불가 가맹점(중지·해지), 빌링 미사용 가맹점. */
        val MERCHANT_CONFIG_CODES = setOf("3012", "3013", "3014", "F115", "F116", "F117")

        val CODE_FORMAT = Regex("[A-Za-z0-9_]{1,16}")

        /** 주문일자는 한국 날짜다. 날짜로 바꾸는 것은 포트가 아니라 어댑터의 일이다(D04 3번). */
        val KST: ZoneId = ZoneId.of("Asia/Seoul")
        val ORDER_DATE: DateTimeFormatter = DateTimeFormatter.BASIC_ISO_DATE
    }
}

/** 문서의 응답 예시가 필드 대소문자를 섞어 쓴다(`ResultCode`·`BID`) — 정확한 이름이 없으면 대소문자를 무시하고 찾는다. */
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

/** 문서 예시 `2023-02-14T18:41:25.000+0900`(콜론 없는 오프셋)과 ISO 꼴을 모두 읽는다. 「아님」은 `0` 이다. */
private object NicepayTime {
    val TIMESTAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss[.SSS][XXX][XX]")
}
