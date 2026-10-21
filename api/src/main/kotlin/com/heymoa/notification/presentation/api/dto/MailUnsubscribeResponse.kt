package com.heymoa.notification.presentation.api.dto

import com.heymoa.notification.application.dto.MailUnsubscribeResult
import com.heymoa.notification.domain.NotificationKind

/** [email] 은 가린 값이다(예: `al***@example.com`). [unsubscribed] 가 true 면 그 설정 항목의 메일이 꺼져 있다. */
data class MailUnsubscribeResponse(val kind: NotificationKind, val email: String, val unsubscribed: Boolean) {
    companion object {
        fun from(result: MailUnsubscribeResult) =
            MailUnsubscribeResponse(result.kind, result.maskedEmail, result.unsubscribed)
    }
}
