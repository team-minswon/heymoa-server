package com.heymoa.notification.application.dto

import com.heymoa.notification.domain.NotificationKind

/**
 * [kind] 는 꺼지는 설정 항목(자동 종료 안내 링크여도 `MEETING_PAUSED_REMINDER`), [maskedEmail] 은 가린 계정 이메일이다.
 * [autoEndActive] 는 자동 종료가 실제로 돌고 있는가다 — 메일을 꺼도 자동 종료는 그대로라는 안내 줄을 화면이 이것으로 가른다.
 */
data class MailUnsubscribeResult(
    val kind: NotificationKind,
    val maskedEmail: String,
    val unsubscribed: Boolean,
    val autoEndActive: Boolean,
)
