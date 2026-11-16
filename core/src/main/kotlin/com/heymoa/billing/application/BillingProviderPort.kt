package com.heymoa.billing.application

import com.heymoa.billing.domain.CardCredentials
import com.heymoa.billing.domain.MaskedCard
import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.SecretText
import com.heymoa.billing.domain.TestPaymentNotice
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

    /**
     * 이 어댑터의 자격증명이 가리키는 상점 범위. **새 contract 의 scope 는 여기서만 나온다** — 공통 설정의 상점 id 로 만들면 다른 PG 계약에
     * fake 상점이 적히고 실제 요청은 다른 상점 키로 나간다. null 이면 이 provider 로 새 구매를 시작하지 않는다(BILLING_NOT_AVAILABLE).
     * 이미 있는 contract 의 복구·조회는 그 contract 의 scope 로 부른다.
     */
    val merchantScope: ProviderScope?

    /**
     * 이 상점의 시험 결제가 실제 카드에 무엇을 하는가. **모드로 추론하지 않고 어댑터가 선언한다**(D04 9번) — fake 와 나이스페이 샌드박스는
     * 청구가 없다. null 이면 안내가 없다(실결제).
     */
    fun testPaymentNotice(scope: ProviderScope): TestPaymentNotice?

    /**
     * 카드 정보로 빌키를 발급한다(APP-1600). **결과를 잃으면 다시 부르지 않는다** — 부르는 쪽은 카드 정보를 보관하지 않고, 발급된 빌키를
     * 다시 읽을 길이 없다. [card] 는 요청 본문·로그·예외 메시지에 원문으로 남기지 않는다(PG 규칙대로 암호화해 보낸다).
     */
    fun issueBillingKey(request: IssueBillingKeyRequest): BillingKeyIssueResult

    /** 시도마다 한 번만 부른다. 같은 주문번호로 다시 보내지 않는다 — PG 에 멱등키가 없다(D04 1번). */
    fun charge(request: ChargeRequest): ChargeResult

    /**
     * 주문번호와 첫 전송 시각으로 찾는다. PG 의 날짜 꼴(시간대·자정 경계)로 바꾸는 것은 어댑터의 일이다.
     * [ChargeLookupResult.NotFound] 는 실패 확정이 아니다 — PG 가 아직 못 본 요청일 수 있다.
     */
    fun findCharge(request: FindChargeRequest): ChargeLookupResult

    /**
     * 전액 취소. 이미 취소된 주문이라는 거절을 받으면 거절로 닫지 말고 조회로 확정한다(취소돼 있으면 [CancelCompleted], 아니면
     * [CancelUnknown]) — PG 에 따라 「이미 취소」와 「못 찾음」이 같은 응답이다.
     */
    fun cancel(request: CancelRequest): CancelResult

    /** [CancelLookupResult.NotFound] 는 「아직 취소가 아니다」이다. 부르는 쪽은 취소를 다시 보낸다(전액 취소는 두 번 환불되지 않는다). */
    fun findCancel(request: FindCancelRequest): CancelLookupResult

    /**
     * 빌링키를 PG 에서 지운다(APP-1559). 거래 기록은 PG 에도 우리에게도 남는다. 지웠다는 확인이 없으면 [DeleteBillingKeyResult.Unknown] 이고
     * 부르는 쪽이 나중에 다시 부른다 — 지우기는 멱등이라 다시 보내도 효과가 겹치지 않는다.
     */
    fun deleteBillingKey(request: DeleteBillingKeyRequest): DeleteBillingKeyResult

    /**
     * 망취소(APP-1600). 응답을 잃은 승인을 주문번호로 취소한다 — 지금 승인된 것이 있으면 취소하고, 없으면 「없다」고 답한다. 부르는 쪽은 첫 구매의
     * 조회가 못 찾음일 때만 부르고, [NetCancelResult.Canceled]·[NetCancelResult.AlreadyCanceled] 를 결론으로 쓰지 않고 다시 조회한다.
     */
    fun netCancel(request: NetCancelRequest): NetCancelResult
}

/** [orderId] 는 발급 요청의 상점 거래 번호다(등록 id). [card] 의 `toString` 은 가린다. */
data class IssueBillingKeyRequest(val scope: ProviderScope, val orderId: String, val card: CardCredentials)

data class ChargeRequest(
    val scope: ProviderScope,
    val billingKey: SecretText,
    val orderId: String,
    val orderName: String,
    val amountKrw: Long,
)

/** [dispatchedAt] 은 그 시도의 첫 전송 시각이다. 결제 키는 열쇠로 쓰지 않는다(PG 가 주문번호 + 날짜로 찾는다). */
data class FindChargeRequest(val scope: ProviderScope, val orderId: String, val dispatchedAt: Instant)

/** [approvedAt] 은 PG 가 알려 준 원 승인 시각이다. */
data class CancelRequest(
    val scope: ProviderScope,
    val orderId: String,
    val approvedAt: Instant,
    val amountKrw: Long,
    val reasonCode: String,
)

/** [amountKrw] 는 기대하는 취소 금액이다(전액 환불만 지원해 원 승인 금액과 같다). 조회도 [cancel] 과 같은 금액 검사를 한다. */
data class FindCancelRequest(
    val scope: ProviderScope,
    val orderId: String,
    val approvedAt: Instant,
    val amountKrw: Long,
)

/** 결과를 모르는 까닭. 로그·지표용이고 처리 분기는 모두 같다(조회로 복구). */
enum class ProviderUnknownReason {
    TIMEOUT,
    CONNECTION,
    SERVER_ERROR,
    UNREADABLE_RESPONSE,
}

sealed interface BillingKeyIssueResult {
    /** 발급됐다. 카드 표시값은 PG 가 준 카드사 이름과 제출한 번호의 끝 4자리뿐이다. */
    data class Issued(val billingKey: SecretText, val maskedCard: MaskedCard?) : BillingKeyIssueResult

    /** PG(카드사)가 그 카드를 거절했다고 확정했다. [code] 는 원문 메시지가 아니라 정제한 코드다. */
    data class Rejected(val code: String) : BillingKeyIssueResult

    /** 결과를 모른다(응답을 잃었거나 해석할 수 없다). 발급됐을 수도 있다. */
    data class Unknown(val reason: ProviderUnknownReason) : BillingKeyIssueResult
}

/** 승인 요청의 결과. */
sealed interface ChargeResult

/** 승인 조회의 결과. 승인 요청 결과에 [NotFound] 가 더해진다. */
sealed interface ChargeLookupResult {
    data object NotFound : ChargeLookupResult
}

/** [receiptUrl] 은 PG 의 매출전표 주소다. 어댑터가 `https://` 이고 200자 이하인 것만 싣는다(아니면 null). */
data class ChargeApproved(
    val paymentKey: String,
    val approvedAt: Instant,
    val amountKrw: Long,
    val receiptUrl: String? = null,
    /** PG 에서 이미 전액 취소된 승인이다(조회 결과에만 있다). 첫 구매는 이 승인으로 권한을 주지 않는다. */
    val canceled: Boolean = false,
) : ChargeResult,
    ChargeLookupResult

/**
 * [keyMissing] 는 PG 가 빌링키가 없거나 지워졌다고 답한 거절이다(카드사 거절과 가른다). [retryable] 은 같은 카드로 며칠 뒤 다시 청구하면
 * 승인될 수 있는 거절이다(한도 초과처럼 일시적일 수 있는 카드사 거절, APP-1629). 둘 다 어댑터가 자기 코드표로 정한다. 조회·운영자 확인으로
 * 확정된 거절은 원래 코드를 모르니 false 다.
 */
data class ChargeDeclined(val code: String, val keyMissing: Boolean = false, val retryable: Boolean = false) :
    ChargeResult,
    ChargeLookupResult

data class ChargeUnknown(val reason: ProviderUnknownReason) :
    ChargeResult,
    ChargeLookupResult

/**
 * 승인 요청이 PG 의 승인 처리에 **닿지 않은 것이 확실하다**(연결 수립 실패, 승인 앞 단계의 실패). 승인 요청의 결과에만 있고 조회 결과에는
 * 없다. 부르는 쪽은 전송 기록을 지우고 같은 시도를 다시 보낸다. 읽기 시간 초과·5xx·해석할 수 없는 응답처럼 닿았을 수 있는 것은
 * [ChargeUnknown] 이다 — 여기로 가르면 이미 승인된 결제를 한 번 더 보낼 수 있다.
 */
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
    /** PG 에 그 빌링키가 더 없다(지웠거나 이미 없었다). */
    data object Deleted : DeleteBillingKeyResult

    data class Unknown(val reason: ProviderUnknownReason) : DeleteBillingKeyResult
}

data class NetCancelRequest(val scope: ProviderScope, val orderId: String)

sealed interface NetCancelResult {
    /** 승인된 것이 있어 지금 취소했다. 조회가 놓친 승인이 있었다는 뜻이다. */
    data object Canceled : NetCancelResult

    /** 이미 취소된 주문이다. */
    data object AlreadyCanceled : NetCancelResult

    /** 지금 승인된 것이 없다(나이스페이 404 `U107`). 뒤의 승인을 막지는 않는다. */
    data object NotFound : NetCancelResult

    data class Unknown(val reason: ProviderUnknownReason) : NetCancelResult
}
