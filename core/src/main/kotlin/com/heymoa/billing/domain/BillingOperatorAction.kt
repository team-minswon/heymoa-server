package com.heymoa.billing.domain

import java.time.Instant

/** 사람이 봐야 하는 결제 항목의 종류(APP-1576). 감시가 세는 수동 확인 대기 다섯과 같다. */
enum class BillingReviewKind { ATTEMPT, REFUND, SETUP, REMOTE_TRANSACTION, KEY_DELETION }

/** 운영 명령. 결과가 이름에 들어 있어 감사 기록 한 줄로 응답을 다시 만든다(같은 requestKey 재전송). */
enum class BillingOperatorActionKind {
    ATTEMPT_APPROVED,
    ATTEMPT_NOT_APPROVED,
    REFUND_COMPLETED,
    REFUND_NOT_COMPLETED,
    ACKNOWLEDGE,
    REQUEST_REFUND,
}

/**
 * 운영 명령의 감사 기록 한 줄(`billing_operator_actions`, 추가 전용). 상태를 바꾸는 명령은 그 변경과 같은 TX 에서 남기고, 「확인함」은 이 줄이
 * 곧 확인 표시다. `(operatorUserId, requestKey)` 가 유일하다 — 같은 키 재전송은 이 줄을 돌려주고 효과는 한 번이다.
 */
data class BillingOperatorAction(
    val operatorUserId: String,
    val action: BillingOperatorActionKind,
    val targetKind: BillingReviewKind,
    val targetId: String,
    val workspaceId: String?,
    val subscriptionId: String?,
    val reason: String,
    val pgTransactionKey: String?,
    val requestKey: String,
    val id: String? = null,
    val createdAt: Instant? = null,
) {
    /** 같은 키로 온 요청이 같은 내용인가. 다르면 부르는 쪽이 409 `REQUEST_KEY_CONFLICT` 다. */
    fun sameRequestAs(other: BillingOperatorAction): Boolean = action == other.action &&
        targetKind == other.targetKind &&
        targetId == other.targetId &&
        reason == other.reason &&
        pgTransactionKey == other.pgTransactionKey

    companion object {
        /** DB `reason VARCHAR(500)` 과 같다(운영자 환불 사유와 같은 길이). */
        const val MAX_REASON_LENGTH = 500
    }
}
