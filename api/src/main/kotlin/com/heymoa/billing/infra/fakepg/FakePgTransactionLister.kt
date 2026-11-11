package com.heymoa.billing.infra.fakepg

import com.heymoa.billing.application.BillingTransactionListPort
import com.heymoa.billing.application.ListTransactionsRequest
import com.heymoa.billing.application.ProviderUnknownReason
import com.heymoa.billing.application.TransactionPageResult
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
import java.time.Duration
import java.time.OffsetDateTime

/**
 * 독립 fake PG 의 `GET /v1/transactions`(승인·취소 각각 한 건, `(transactionAt, transactionKey)` 오름차순, `[startDate, endDate)`)에 붙는
 * 거래 목록 어댑터(APP-1561). 결제 어댑터 [FakePgBillingProvider] 와 같은 접속 설정·상점을 쓴다.
 *
 * fake 는 끝 표시 없이 배열만 주므로 **빈 배열이 「더 없음」** 이다. 짧은 페이지는 끝이 아니다(다음 페이지가 비어야 끝난다).
 * 원소 하나라도 필드가 빠졌거나 형식이 다르면 페이지 전체를 못 읽은 것으로 본다(일부만 저장하면 cursor 가 그 뒤로 건너뛴다).
 * 로그에는 상태 코드·건수만 남기고 거래 내용은 남기지 않는다.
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

    // fake 는 조회 기간 제한이 없다. 토스 테스트 상점의 3일 제한 같은 coverage gap 은 시험 대역이 재현한다
    override fun lookback(scope: ProviderScope): Duration? = null

    override fun listTransactions(request: ListTransactionsRequest): TransactionPageResult {
        if (request.scope != merchantScope) {
            log.warn("fake PG 거래 조회 생략: reason={}, requestMode={}", "SCOPE_MISMATCH", request.scope.mode)
            return TransactionPageResult.Unreadable(ProviderUnknownReason.UNREADABLE_RESPONSE)
        }
        val result = try {
            restClient.get()
                .uri {
                    it.path(PATH)
                        .queryParam("startDate", request.start.toString())
                        .queryParam("endDate", request.end.toString())
                        .queryParam("limit", request.limit)
                        .apply { request.startingAfter?.let { cursor -> queryParam("startingAfter", cursor) } }
                        .build()
                }
                .attribute(BillingPgHttpLog.PATH_TEMPLATE, PATH)
                .headers { it.setBasicAuth(properties.secretKey, "") }
                .exchange { _, response -> classify(response.statusCode.value(), parse(response.body.readAllBytes())) }
        } catch (e: ResourceAccessException) {
            val timeout = generateSequence<Throwable>(e) { it.cause }.any { it is SocketTimeoutException }
            TransactionPageResult.Unreadable(
                if (timeout) ProviderUnknownReason.TIMEOUT else ProviderUnknownReason.CONNECTION,
            )
        } catch (e: RestClientException) {
            TransactionPageResult.Unreadable(ProviderUnknownReason.UNREADABLE_RESPONSE)
        }
        log.info(
            "fake PG 거래 조회 분류 완료: result={}, count={}",
            result.javaClass.simpleName,
            (result as? TransactionPageResult.Page)?.transactions?.size,
        )
        return result
    }

    private fun classify(status: Int, json: JsonNode?): TransactionPageResult {
        if (status == 200 && json != null && json.isArray) {
            val transactions = (0 until json.size()).map { toTransaction(json[it]) ?: return unreadable() }
            return TransactionPageResult.Page(
                transactions,
                transactions.lastOrNull()?.remoteKey,
                transactions.isEmpty(),
            )
        }
        val code = json?.takeIf { it.isObject }?.text("code")
        if (status == 400 && code == INVALID_STARTING_AFTER) return TransactionPageResult.Rejected(code)
        return TransactionPageResult.Unreadable(
            if (status >= 500) ProviderUnknownReason.SERVER_ERROR else ProviderUnknownReason.UNREADABLE_RESPONSE,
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

    private fun unreadable() = TransactionPageResult.Unreadable(ProviderUnknownReason.UNREADABLE_RESPONSE)

    private fun parse(bytes: ByteArray): JsonNode? = try {
        mapper.readTree(bytes)
    } catch (e: JacksonException) {
        null
    }

    private companion object {
        const val PATH = "/v1/transactions"
        const val INVALID_STARTING_AFTER = "INVALID_STARTING_AFTER"
    }
}

private fun JsonNode.text(field: String): String? =
    path(field).takeIf { it.isString }?.asString()?.takeIf { it.isNotEmpty() }
