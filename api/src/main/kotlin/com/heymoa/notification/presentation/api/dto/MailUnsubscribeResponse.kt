package com.heymoa.notification.presentation.api.dto

import com.heymoa.notification.application.dto.MailUnsubscribeResult
import com.heymoa.notification.domain.NotificationKind

/**
 * [email] 은 가린 값이다(예: `al***@example.com`). [unsubscribed] 가 true 면 그 설정 항목의 메일이 꺼져 있다.
 * [autoEndActive] 가 true 면 중지 회의 자동 종료가 실제로 돌고 있다(메일을 꺼도 자동 종료는 일정대로다).
 */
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
