package com.heymoa.notification.presentation.api.dto

import com.heymoa.notification.application.dto.MailUnsubscribeResult
import com.heymoa.notification.domain.NotificationKind

/** [email] 은 가린 값입니다. [autoEndActive] 가 true 면 중지 회의 자동 종료가 실제로 돌고 있습니다. */
data class MailUnsubscribeResponse(
    val kind: NotificationKind,
    val email: String,
    val unsubscribed: Boolean,
    val autoEndActive: Boolean,
) {
    companion object {
        fun from(result: MailUnsubscribeResult) =
            MailUnsubscribeResponse(result.kind, result.maskedEmail, result.unsubscribed, result.autoEndActive)
    }
}
