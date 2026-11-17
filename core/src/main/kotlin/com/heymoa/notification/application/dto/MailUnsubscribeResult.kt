package com.heymoa.notification.application.dto

import com.heymoa.notification.domain.NotificationKind

data class MailUnsubscribeResult(
    val kind: NotificationKind,
    val maskedEmail: String,
    val unsubscribed: Boolean,
    val autoEndActive: Boolean,
)
