package com.heymoa.billing.infra.fakepg

import com.heymoa.billing.application.BillingTransactionListPort
import com.heymoa.billing.application.ProviderUnknownReason
import com.heymoa.billing.application.TransactionDayResult
import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.RemoteTransaction
import com.heymoa.billing.infra.BillingPgHttpLog
import com.heymoa.billing.infra.BillingPgHttpLog.Companion.withBillingPgHttpLog
import com.heymoa.common.infra.http.OutboundCallMetrics
import com.heymoa.shared.domain.BillingMode
import com.heymoa.shared.domain.BillingProvider
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.stereotype.Component
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.net.SocketTimeoutException
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

/**
 * 독립 fake PG 의 `GET /v1/transactions?date=YYYYMMDD[&lastKey=]`(페이플 거래내역 조회 자리 — 날짜 단위·최신순, `hasMore`·`lastKey` 로
 * 다음 페이지)에 붙는 거래 목록 어댑터(APP-1561, 날짜 단위는 APP-1585). 결제 어댑터 [FakePgBillingProvider] 와 같은 접속 설정·상점을 쓴다.
 *
 * 한 날을 `hasMore=false` 가 올 때까지 넘겨 읽고 그날 전부를 돌려준다. 도중에 못 읽으면(5xx·타임아웃·해석 불가·거절·다음 키 없음·페이지 상한)
 * 읽은 데까지와 까닭을 [TransactionDayResult.Incomplete] 로 준다. 원소 하나라도 필드가 빠졌거나 형식이 다르면 그 페이지를 못 읽은 것으로 본다.
 * 로그에는 결과·페이지 수·건수만 남기고 거래 내용은 남기지 않는다.
 */
@Component
@ConditionalOnProperty("billing.fake.enabled", havingValue = "true")
class FakePgTransactionLister(
    restClientBuilder: RestClient.Builder,
    private val properties: FakePgProperties,
    metrics: OutboundCallMetrics,
) : BillingTransactionListPort {
    private val log = LoggerFactory.getLogger(javaClass)
    private val mapper = JsonMapper.builder().build()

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

    override val merchantScope = ProviderScope(BillingProvider.FAKE, BillingMode.TEST, properties.merchantId)

    override fun listTransactions(scope: ProviderScope, day: LocalDate): TransactionDayResult {
        if (scope != merchantScope) {
            log.warn("fake PG 거래 조회 생략: reason={}, requestMode={}", "SCOPE_MISMATCH", scope.mode)
            return TransactionDayResult.Incomplete("SCOPE_MISMATCH")
        }
        val read = mutableListOf<RemoteTransaction>()
        var lastKey: String? = null
        var pages = 0
        val result = run {
            while (pages < MAX_PAGES) {
                pages++
                val page = when (val fetched = page(day, lastKey)) {
                    is Page -> fetched
                    is Failed -> return@run TransactionDayResult.Incomplete(fetched.reason, read.toList())
                }
                read += page.transactions
                if (!page.hasMore) return@run TransactionDayResult.Complete(read.toList())
                lastKey = page.lastKey ?: return@run TransactionDayResult.Incomplete(NO_LAST_KEY, read.toList())
            }
            // 한 날이 이만큼이면 키가 돌고 있다 — 덜 읽음으로 두면 다음 수집이 다시 보고, 계속되면 날짜 놓침 ERROR 가 된다
            TransactionDayResult.Incomplete(PAGE_LIMIT, read.toList())
        }
        log.info(
            "fake PG 거래 조회 분류 완료: result={}, pageCount={}, count={}",
            result.javaClass.simpleName,
            pages,
            result.transactions.size,
        )
        return result
    }

    private fun page(day: LocalDate, lastKey: String?): PageRead = try {
        restClient.get()
            .uri {
                it.path(PATH)
                    .queryParam("date", day.format(DateTimeFormatter.BASIC_ISO_DATE))
                    .apply { lastKey?.let { key -> queryParam("lastKey", key) } }
                    .build()
            }
            .attribute(BillingPgHttpLog.PATH_TEMPLATE, PATH)
            .headers { it.setBasicAuth(properties.secretKey, "") }
            .exchange { _, response -> classify(response.statusCode.value(), parse(response.body.readAllBytes())) }
    } catch (e: ResourceAccessException) {
        val timeout = generateSequence<Throwable>(e) { it.cause }.any { it is SocketTimeoutException }
        Failed((if (timeout) ProviderUnknownReason.TIMEOUT else ProviderUnknownReason.CONNECTION).name)
    } catch (e: RestClientException) {
        Failed(ProviderUnknownReason.UNREADABLE_RESPONSE.name)
    }

    private fun classify(status: Int, json: JsonNode?): PageRead {
        val rows = json?.path("transactions")
        val hasMore = json?.path("hasMore")
        if (status == 200 && rows != null && rows.isArray && hasMore != null && hasMore.isBoolean) {
            val transactions = (0 until rows.size()).map { toTransaction(rows[it]) ?: return unreadable() }
            return Page(transactions, hasMore.asBoolean(), json.text("lastKey"))
        }
        val code = json?.takeIf { it.isObject }?.text("code")
        if (status == 400 && code == INVALID_LAST_KEY) return Failed(code)
        return Failed(
            (if (status >= 500) ProviderUnknownReason.SERVER_ERROR else ProviderUnknownReason.UNREADABLE_RESPONSE).name,
        )
    }

    private fun toTransaction(node: JsonNode): RemoteTransaction? {
        val key = node.text("transactionKey") ?: return null
        val paymentKey = node.text("paymentKey")
        val orderId = node.text("orderId")
        if (paymentKey == null && orderId == null) return null
        return RemoteTransaction(
            remoteKey = key,
            paymentKey = paymentKey,
            orderId = orderId,
            status = node.text("status") ?: return null,
            amount = node.path("amount").takeIf { it.isIntegralNumber }?.asLong() ?: return null,
            currency = node.text("currency") ?: return null,
            occurredAt = node.text("transactionAt")
                ?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }
                ?: return null,
        )
    }

    private fun unreadable() = Failed(ProviderUnknownReason.UNREADABLE_RESPONSE.name)

    private fun parse(bytes: ByteArray): JsonNode? = try {
        mapper.readTree(bytes)
    } catch (e: JacksonException) {
        null
    }

    private sealed interface PageRead

    private data class Page(val transactions: List<RemoteTransaction>, val hasMore: Boolean, val lastKey: String?) :
        PageRead

    private data class Failed(val reason: String) : PageRead

    private companion object {
        const val PATH = "/v1/transactions"
        const val INVALID_LAST_KEY = "INVALID_LAST_KEY"
        const val NO_LAST_KEY = "NO_LAST_KEY"
        const val PAGE_LIMIT = "PAGE_LIMIT"
        const val MAX_PAGES = 100
    }
}

private fun JsonNode.text(field: String): String? =
    path(field).takeIf { it.isString }?.asString()?.takeIf { it.isNotEmpty() }
