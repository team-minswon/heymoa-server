package com.heymoa.notification.application.dto

import com.heymoa.notification.domain.NotificationKind

/** [kind] 는 꺼지는 설정 항목(자동 종료 안내 링크여도 `MEETING_PAUSED_REMINDER`), [maskedEmail] 은 가린 계정 이메일이다. */
data class MailUnsubscribeResult(val kind: NotificationKind, val maskedEmail: String, val unsubscribed: Boolean)
