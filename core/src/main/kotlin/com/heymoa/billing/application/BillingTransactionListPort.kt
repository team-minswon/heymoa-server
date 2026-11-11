package com.heymoa.billing.application

import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.RemoteTransaction
import com.heymoa.shared.domain.BillingProvider
import java.time.Duration
import java.time.Instant

/**
 * PG 의 상점 거래 목록 조회(거래 대사 수집, APP-1561). [BillingProviderPort] 와 같은 어댑터 규칙을 따르되 따로 둔다 — 수집을 지원하지 않는
 * PG(지금은 토스: 페이지 끝·정렬·시간대 계약 미확인)는 이 포트를 구현하지 않아 수집을 시작할 수 없다.
 *
 * **어떤 TX·행 잠금 안에서도 부르지 않는다.** 타임아웃·연결 끊김·5xx·해석할 수 없는 응답은 [TransactionPageResult.Unreadable] 로 돌려주고
 * 던지지 않는다 — 「이 페이지를 못 읽음」이고 cursor 를 전진시키지 않는다. 외부 호출 경계 로그는 구현이 남긴다.
 *
 * 페이지 계약: 결과는 `(occurredAt, remoteKey)` 오름차순이고, [TransactionPageResult.Page.exhausted] 는 PG 가 「더 없음」을 알린 경우에만
 * true 다(짧은 페이지·중복뿐인 페이지는 끝이 아니다). 다음 cursor 는 [TransactionPageResult.Page.nextCursor] 다.
 */
interface BillingTransactionListPort {
    val provider: BillingProvider

    /** 이 어댑터의 자격증명이 가리키는 상점. 요청 scope 가 다르면 보내지 않는다. null 이면 수집하지 않는다. */
    val merchantScope: ProviderScope?

    /** 조회 조건 지문에 들어가는 요청 계약 버전. 바뀌면 진행 중인 scan 의 cursor 를 이어 쓰지 않는다. */
    val requestContractVersion: String get() = "${provider.name.lowercase()}-transactions-v1"

    /** 지금부터 거꾸로 조회할 수 있는 길이(토스 테스트 상점은 3일). 밖은 coverage gap 이다. null 이면 제한을 모르거나 없다. */
    fun lookback(scope: ProviderScope): Duration?

    fun listTransactions(request: ListTransactionsRequest): TransactionPageResult
}

/** `[start, end)` 의 거래를 [startingAfter] 다음부터 [limit] 건. [startingAfter] 가 null 이면 처음부터다. */
data class ListTransactionsRequest(
    val scope: ProviderScope,
    val start: Instant,
    val end: Instant,
    val startingAfter: String?,
    val limit: Int,
)

sealed interface TransactionPageResult {
    /** [nextCursor] 는 이 페이지 다음을 물을 cursor 다(대개 마지막 거래 키). 빈 페이지면 null 일 수 있다. */
    data class Page(val transactions: List<RemoteTransaction>, val nextCursor: String?, val exhausted: Boolean) :
        TransactionPageResult

    /** PG 가 조회 조건을 확정 거절했다(없는 cursor 등). [code] 는 정제한 코드다. 다시 물어도 같으니 scan 을 멈춘다. */
    data class Rejected(val code: String) : TransactionPageResult

    /** 이 페이지를 못 읽었다. 같은 cursor 로 나중에 다시 묻는다. */
    data class Unreadable(val reason: ProviderUnknownReason) : TransactionPageResult
}
