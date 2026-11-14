package com.heymoa.billing.application

import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.RemoteTransaction
import com.heymoa.shared.domain.BillingProvider
import java.time.LocalDate

/**
 * PG 의 상점 거래 목록 조회(거래 대사 수집, APP-1561). [BillingProviderPort] 와 같은 어댑터 규칙을 따르되 따로 둔다 — 수집을 지원하지 않는
 * PG 는 이 포트를 구현하지 않고, 수집은 그 상점을 건너뛴다.
 *
 * **닫힌 날짜 하나 → 그날 거래 전부**다(APP-1585, D04 7번). 날짜는 한국 날짜다([com.heymoa.billing.domain.TransactionDays]). 페이지를 넘기고
 * 원결제 묶음을 펼치는 것은 어댑터의 일이고, 부르는 쪽은 그날 전부([TransactionDayResult.Complete])를 받거나 덜 읽었다는 사실
 * ([TransactionDayResult.Incomplete])을 받는다. 순서는 약속하지 않는다(페이플은 최신순).
 *
 * **어떤 TX·행 잠금 안에서도 부르지 않는다.** 타임아웃·연결 끊김·5xx·해석할 수 없는 응답·확정 거절은 [TransactionDayResult.Incomplete] 로
 * 돌려주고 던지지 않는다. 외부 호출 경계 로그는 구현이 남긴다.
 */
interface BillingTransactionListPort {
    val provider: BillingProvider

    /** 이 어댑터의 자격증명이 가리키는 상점. 요청 scope 가 다르면 보내지 않는다. null 이면 수집하지 않는다. */
    val merchantScope: ProviderScope?

    fun listTransactions(scope: ProviderScope, day: LocalDate): TransactionDayResult
}

sealed interface TransactionDayResult {
    /** 읽은 거래. [Incomplete] 면 읽은 데까지다 — 저장해도 된다(같은 거래는 한 번만 저장된다). */
    val transactions: List<RemoteTransaction>

    data class Complete(override val transactions: List<RemoteTransaction>) : TransactionDayResult

    /** 그날을 끝까지 읽지 못했다. [reason] 은 정제한 까닭(로그용). 다음 수집이 그날을 다시 읽는다. */
    data class Incomplete(val reason: String, override val transactions: List<RemoteTransaction> = emptyList()) :
        TransactionDayResult
}
