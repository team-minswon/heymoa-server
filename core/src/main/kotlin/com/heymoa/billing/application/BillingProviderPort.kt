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

    /**
     * 이 어댑터의 자격증명이 가리키는 상점 범위. **새 contract 의 scope 는 여기서만 나온다** — 공통 설정의 상점 id 로 만들면 TOSS 계약에
     * fake 상점이 적히고 실제 요청은 다른 상점 키로 나간다. null 이면 이 provider 로 새 구매를 시작하지 않는다(BILLING_NOT_AVAILABLE).
     * 이미 있는 contract 의 복구·조회는 그 contract 의 scope 로 부른다.
     */
    val merchantScope: ProviderScope? get() = null

    /** 발급·승인 요청에 굳혀 두는 우리 쪽 PG 요청 계약의 버전. 재전송 판정이 첫 전송 때의 계약으로 이뤄지게 한다. */
    val requestContractVersion: String get() = "${provider.name.lowercase()}-v1"

    /** 같은 키로 금전·발급 요청을 다시 보내도 되는 기간. 재전송 판정은 [MutationRetryPolicy.mayResend] 다. */
    fun retryPolicy(scope: ProviderScope): MutationRetryPolicy

    /**
     * 카드 등록을 시작할 브라우저 파라미터(인증 페이지 주소·공개 키·callback 주소)를 만든다. 등록 생성 TX 안에서 부르므로 **외부 호출 없이**
     * 값만 조립한다. callback 주소에는 [StartRegistrationRequest.setupId] 와 state 원문이 실리고, 그 밖의 임의 returnTo 는 받지 않는다.
     */
    fun startRegistration(request: StartRegistrationRequest): RegistrationStart

    fun issueBillingKey(request: IssueBillingKeyRequest): IssueBillingKeyResult

    fun charge(request: ChargeRequest): ChargeResult

    /** [ChargeLookupResult.NotFound] 는 실패 확정이 아니다 — PG 가 아직 못 본 요청일 수 있다. */
    fun findCharge(request: FindChargeRequest): ChargeLookupResult

    fun cancel(request: CancelRequest): CancelResult

    fun findCancel(request: FindCancelRequest): CancelLookupResult

    /**
     * 빌링키를 PG 에서 지운다(APP-1559). 거래 기록은 PG 에도 우리에게도 남는다. 지웠다는 확인이 없으면 [DeleteBillingKeyResult.Unknown] 이고
     * 부르는 쪽이 나중에 다시 부른다 — 지우기는 멱등이라 다시 보내도 효과가 겹치지 않는다.
     */
    fun deleteBillingKey(request: DeleteBillingKeyRequest): DeleteBillingKeyResult
}

data class StartRegistrationRequest(
    val scope: ProviderScope,
    val setupId: String,
    val customerKey: String?,
    /** callback 이 되돌려 줄 state 원문. 저장하지 않고 이 응답으로 한 번만 나간다. */
    val state: SecretText,
)

/** 브라우저가 카드 등록으로 가는 값. [redirectUrl] 은 서버가 조립한 주소이고 [parameters] 는 SDK 가 받는 공개 값이다(비밀값 없음). */
data class RegistrationStart(val redirectUrl: String?, val parameters: Map<String, String> = emptyMap())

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

/** [amountKrw] 는 기대하는 취소 금액이다(전액 환불만 지원해 원 승인 금액과 같다). 조회도 [cancel] 과 같은 금액 검사를 한다. */
data class FindCancelRequest(val scope: ProviderScope, val paymentKey: String, val amountKrw: Long)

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

data class DeleteBillingKeyRequest(val scope: ProviderScope, val billingKey: SecretText)

sealed interface DeleteBillingKeyResult {
    /** PG 에 그 빌링키가 더 없다(지웠거나 이미 없었다). */
    data object Deleted : DeleteBillingKeyResult

    data class Unknown(val reason: ProviderUnknownReason) : DeleteBillingKeyResult
}
