package com.heymoa.billing.application

import com.heymoa.billing.domain.CardCredentials
import com.heymoa.billing.domain.MaskedCard
import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.SecretText
import com.heymoa.billing.domain.TestPaymentNotice
import com.heymoa.shared.domain.BillingProvider
import java.time.Instant

/** PG 어댑터입니다. 어떤 TX·행 잠금 안에서도 부르지 않습니다. 결과를 모르면 거절과 섞지 않고 `Unknown` 으로 돌려주며 던지지 않습니다. */
interface BillingProviderPort {
    val provider: BillingProvider

    /** 이 어댑터의 자격증명이 가리키는 상점 범위이고, 새 contract 의 scope 는 여기서만 나옵니다. null 이면 이 provider 로 새 구매를 시작하지 않습니다. */
    val merchantScope: ProviderScope?

    /** 이 상점의 시험 결제가 실제 카드에 무엇을 하는지 어댑터가 선언합니다. null 이면 실결제입니다. */
    fun testPaymentNotice(scope: ProviderScope): TestPaymentNotice?

    /** 결과를 잃어도 다시 부르지 않습니다. 카드 정보를 보관하지 않고 발급된 빌키를 다시 읽을 길이 없습니다. */
    fun issueBillingKey(request: IssueBillingKeyRequest): BillingKeyIssueResult

    /** 시도마다 한 번만 부릅니다. 예외는 결과를 모르는 갱신의 같은 주문번호 1회 재전송이고, 그 중복 거절은 결과 불명입니다. */
    fun charge(request: ChargeRequest): ChargeResult

    /** [ChargeLookupResult.NotFound] 는 실패 확정이 아닙니다 — PG 가 아직 못 본 요청일 수 있습니다. */
    fun findCharge(request: FindChargeRequest): ChargeLookupResult

    /** 「이미 취소」 거절을 받으면 조회로 확정합니다. PG 에 따라 「이미 취소」와 「못 찾음」이 같은 응답입니다. */
    fun cancel(request: CancelRequest): CancelResult

    /** [CancelLookupResult.NotFound] 는 「아직 취소가 아니다」입니다. 전액 취소는 두 번 환불되지 않아 다시 보내도 됩니다. */
    fun findCancel(request: FindCancelRequest): CancelLookupResult

    /** 지웠다는 확인이 없으면 [DeleteBillingKeyResult.Unknown] 이고, 지우기는 멱등이라 나중에 다시 부릅니다. */
    fun deleteBillingKey(request: DeleteBillingKeyRequest): DeleteBillingKeyResult

    /** 응답을 잃은 승인을 주문번호로 취소합니다. [NetCancelResult.Canceled]·[NetCancelResult.AlreadyCanceled] 를 결론으로 쓰지 않고 다시 조회합니다. */
    fun netCancel(request: NetCancelRequest): NetCancelResult
}

data class IssueBillingKeyRequest(val scope: ProviderScope, val orderId: String, val card: CardCredentials)

data class ChargeRequest(
    val scope: ProviderScope,
    val billingKey: SecretText,
    val orderId: String,
    val orderName: String,
    val amountKrw: Long,
)

data class FindChargeRequest(val scope: ProviderScope, val orderId: String, val dispatchedAt: Instant)

data class CancelRequest(
    val scope: ProviderScope,
    val orderId: String,
    val approvedAt: Instant,
    val amountKrw: Long,
    val reasonCode: String,
    val paymentKey: String,
)

data class FindCancelRequest(
    val scope: ProviderScope,
    val orderId: String,
    val approvedAt: Instant,
    val amountKrw: Long,
    val paymentKey: String,
)

enum class ProviderUnknownReason {
    TIMEOUT,
    CONNECTION,
    SERVER_ERROR,
    UNREADABLE_RESPONSE,
}

sealed interface BillingKeyIssueResult {
    data class Issued(val billingKey: SecretText, val maskedCard: MaskedCard?) : BillingKeyIssueResult

    data class Rejected(val code: String) : BillingKeyIssueResult

    data class Unknown(val reason: ProviderUnknownReason) : BillingKeyIssueResult
}

sealed interface ChargeResult

sealed interface ChargeLookupResult {
    data object NotFound : ChargeLookupResult
}

/** [receiptUrl] 은 어댑터가 `https://` 이고 200자 이하인 것만 싣습니다(아니면 null). */
data class ChargeApproved(
    val paymentKey: String,
    val approvedAt: Instant,
    val amountKrw: Long,
    val receiptUrl: String? = null,
    val canceled: Boolean = false,
    val partiallyCanceled: Boolean = false,
) : ChargeResult,
    ChargeLookupResult

/**
 * [keyMissing] 은 PG 가 빌링키가 없다고 답한 거절, [retryable] 은 같은 카드로 다시 청구하면 승인될 수 있는 거절입니다. 조회·운영자 확인으로 확정된 거절은 둘 다 false 입니다.
 */
data class ChargeDeclined(val code: String, val keyMissing: Boolean = false, val retryable: Boolean = false) :
    ChargeResult,
    ChargeLookupResult

data class ChargeUnknown(val reason: ProviderUnknownReason) :
    ChargeResult,
    ChargeLookupResult

/** 승인 요청이 PG 에 닿지 않은 것이 확실할 때만입니다(연결 수립 실패). 닿았을 수 있는 실패를 여기로 가르면 이미 승인된 결제를 한 번 더 보낼 수 있습니다. */
data class ChargeNotSent(val reason: ProviderUnknownReason) : ChargeResult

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

data class DeleteBillingKeyRequest(val scope: ProviderScope, val billingKey: SecretText)

sealed interface DeleteBillingKeyResult {
    data object Deleted : DeleteBillingKeyResult

    data class Unknown(val reason: ProviderUnknownReason) : DeleteBillingKeyResult
}

data class NetCancelRequest(val scope: ProviderScope, val orderId: String)

sealed interface NetCancelResult {
    data object Canceled : NetCancelResult

    data object AlreadyCanceled : NetCancelResult

    data object NotFound : NetCancelResult

    data class Unknown(val reason: ProviderUnknownReason) : NetCancelResult
}
