package com.heymoa.billing.application

import com.heymoa.billing.domain.MaskedCard
import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.SecretText
import com.heymoa.shared.domain.BillingProvider
import java.time.Instant

/**
 * PG 한 곳의 어댑터(provider 별 구현, [BillingProviderRegistry] 가 scope 로 고른다).
 *
 * **어떤 TX·행 잠금 안에서도 부르지 않는다.** 「claim TX → 이 호출 → 결과 TX」다. 타임아웃·연결 끊김·5xx·해석할 수 없는 응답은
 * 전부 `Unknown` 으로 돌려주고 던지지 않는다 — 결과를 모르는 것과 거절을 섞으면 이미 승인된 결제를 실패로 확정하게 된다.
 * 외부 호출 경계 로그는 구현이 남긴다.
 */
interface BillingProviderPort {
    val provider: BillingProvider

    /** 같은 키로 금전·발급 요청을 다시 보내도 되는 기간. 재전송 판정은 [MutationRetryPolicy.mayResend] 다. */
    fun retryPolicy(scope: ProviderScope): MutationRetryPolicy

    fun issueBillingKey(request: IssueBillingKeyRequest): IssueBillingKeyResult

    fun charge(request: ChargeRequest): ChargeResult

    /** [ChargeLookupResult.NotFound] 는 실패 확정이 아니다 — PG 가 아직 못 본 요청일 수 있다. */
    fun findCharge(request: FindChargeRequest): ChargeLookupResult

    fun cancel(request: CancelRequest): CancelResult

    fun findCancel(request: FindCancelRequest): CancelLookupResult
}

data class IssueBillingKeyRequest(
    val scope: ProviderScope,
    val customerKey: String?,
    val authKey: SecretText?,
    /** PG 가 멱등키를 받지 않으면 null 이다. */
    val idempotencyKey: String?,
)

data class ChargeRequest(
    val scope: ProviderScope,
    val billingKey: SecretText,
    val customerKey: String?,
    val orderId: String,
    val orderName: String,
    val amountKrw: Long,
    val idempotencyKey: String,
)

data class FindChargeRequest(val scope: ProviderScope, val orderId: String, val paymentKey: String?)

data class CancelRequest(
    val scope: ProviderScope,
    val paymentKey: String,
    val amountKrw: Long,
    val reasonCode: String,
    val idempotencyKey: String?,
)

data class FindCancelRequest(val scope: ProviderScope, val paymentKey: String)

/** 결과를 모르는 까닭. 로그·지표용이고 처리 분기는 모두 같다(조회로 복구). */
enum class ProviderUnknownReason {
    TIMEOUT,
    CONNECTION,
    SERVER_ERROR,
    UNREADABLE_RESPONSE,
}

sealed interface IssueBillingKeyResult {
    data class Issued(val billingKey: SecretText, val customerKey: String?, val maskedCard: MaskedCard?) :
        IssueBillingKeyResult

    /** PG 가 발급을 확정 거절했다. [code] 는 원문 오류가 아니라 정제한 코드다. */
    data class Rejected(val code: String) : IssueBillingKeyResult

    data class Unknown(val reason: ProviderUnknownReason) : IssueBillingKeyResult
}

/** 승인 요청의 결과. */
sealed interface ChargeResult

/** 승인 조회의 결과. 승인 요청 결과에 [NotFound] 가 더해진다. */
sealed interface ChargeLookupResult {
    data object NotFound : ChargeLookupResult
}

data class ChargeApproved(val paymentKey: String, val approvedAt: Instant, val amountKrw: Long) :
    ChargeResult,
    ChargeLookupResult

data class ChargeDeclined(val code: String) :
    ChargeResult,
    ChargeLookupResult

data class ChargeUnknown(val reason: ProviderUnknownReason) :
    ChargeResult,
    ChargeLookupResult

sealed interface CancelResult

sealed interface CancelLookupResult {
    data object NotFound : CancelLookupResult
}

data class CancelCompleted(val transactionKey: String, val canceledAt: Instant) :
    CancelResult,
    CancelLookupResult

data class CancelRejected(val code: String) :
    CancelResult,
    CancelLookupResult

data class CancelUnknown(val reason: ProviderUnknownReason) :
    CancelResult,
    CancelLookupResult
