package com.heymoa.billing.application.dto

import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.billing.domain.CardCredentials
import com.heymoa.billing.domain.RefundOrigin
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.billing.domain.SetupPurpose
import com.heymoa.billing.domain.SetupStatus
import com.heymoa.billing.domain.TestPaymentNotice
import com.heymoa.shared.domain.BillingProvider
import java.time.Instant

data class CreateBillingSetupCommand(
    val workspaceId: String,
    val userId: String,
    val purpose: SetupPurpose,
    val requestKey: String,
    val expectedProductVersion: String,
    val agreementVersion: String,
)

/** 등록 생성 결과. [created] 는 이번 요청이 새로 연 등록인가다(같은 requestKey 재전송·본인 진행 중 등록을 돌려주면 false). */
data class BillingSetupCreated(
    val setupId: String,
    val purpose: SetupPurpose,
    val status: SetupStatus,
    val planCode: String,
    val amountKrw: Long,
    val currency: String,
    /** null 이면 무제한. */
    val recordingAllowanceMinutes: Long?,
    val agreementVersion: String,
    val provider: BillingProvider,
    val testPaymentNotice: TestPaymentNotice?,
    val expiresAt: Instant,
    val created: Boolean,
)

/** 카드 제출(APP-1600). [card] 는 메모리에만 있고 `toString` 은 가린다. */
data class SubmitBillingCardCommand(
    val workspaceId: String,
    val userId: String,
    val setupId: String,
    val card: CardCredentials,
)

data class CancelBillingSetupCommand(val workspaceId: String, val userId: String, val setupId: String)

/** 화면의 큰 단계(12번 설계 4절 표). */
enum class SetupStage {
    CARD_AUTH_REQUIRED,
    BILLING_KEY,
    PAYMENT,
    ACCESS,
    COMPLETED,
    CLOSED,
    ACCESS_LOST,
}

/** 단계 안의 상태. */
enum class SetupProgress {
    WAITING,
    PROCESSING,
    UNKNOWN,
    DECLINED,
    ACTION_REQUIRED,
    COMPLETED,
    CANCELED,
    EXPIRED,
}

/** 화면 분기용 다음 행동. 명령 API 의 권한·상태 검사를 대신하지 않는다. */
enum class BillingAction {
    START_PURCHASE,

    /** 열린 등록에 카드를 제출한다(`…/setups/{setupId}/card`). */
    CONTINUE_SETUP,
    CANCEL_SETUP,
    REFRESH_STATUS,

    // 구매 이후(APP-1559)
    CANCEL_SUBSCRIPTION,
    RESUME_SUBSCRIPTION,
    CHANGE_CARD,
    DELETE_PAYMENT_METHOD,
}

data class BillingAttemptSummary(
    val attemptId: String,
    val cycleId: String,
    val attemptNumber: Int,
    val status: AttemptStatus,
    val errorCode: String?,
    val requiresManualReview: Boolean,
    /** 이 승인에 걸린 가장 최근 환불의 상태·출처. 환불이 없으면 둘 다 null. COMPENSATION 이면 「보상 취소 진행 중/완료」다. */
    val refundStatus: RefundStatus? = null,
    val refundOrigin: RefundOrigin? = null,
)

/**
 * 원 등록자에게 보이는 등록 상태. 권한을 잃었으면([SetupStage.ACCESS_LOST]) 공간·금액·기간·시도를 비우고 상태만 준다.
 * [originAttempt] 는 이 등록이 만든 첫 승인이고 [latestAttempt] 는 그 cycle 의 최신 시도다(재결제가 없어 지금은 같다).
 */
data class BillingSetupStatusResult(
    val setupId: String,
    val workspaceId: String?,
    val purpose: SetupPurpose,
    val setupStatus: SetupStatus,
    val stage: SetupStage,
    val status: SetupProgress,
    val allowedActions: List<BillingAction>,
    val pollAfterSeconds: Int?,
    val amountKrw: Long?,
    /** 등록에 고정된 PG(원 contract)와 상품 코드. 권한을 잃었으면 null. */
    val provider: BillingProvider?,
    val planCode: String?,
    val testPaymentNotice: TestPaymentNotice?,
    val failureCode: String?,
    val originAttempt: BillingAttemptSummary?,
    val latestAttempt: BillingAttemptSummary?,
    val paidPeriod: BillingPeriod?,
)
