package com.heymoa.notification.domain

import com.heymoa.notification.domain.NotificationChannel.EMAIL
import com.heymoa.notification.domain.NotificationChannel.WEB
import com.heymoa.notification.domain.NotificationPolicy.Category
import com.heymoa.notification.domain.NotificationPolicy.Nature
import com.heymoa.shared.domain.MailKind

/** DB `notification_preferences.type` 에 이름으로 저장하고 CHECK 를 두지 않습니다. 표에서 빠진 이름의 행은 읽을 때 무시합니다. */
enum class NotificationKind(val policy: NotificationPolicy) {
    WORKSPACE_INVITATION(
        NotificationPolicy.required(Category.WORKSPACE, Nature.ACTION_REQUIRED, setOf(WEB, EMAIL), MailKind.INVITATION),
    ),

    ANALYSIS_READY(NotificationPolicy.optional(Category.MEETING, Nature.INFORMATIONAL, setOf(WEB))),

    MEETING_PAUSED_REMINDER(
        NotificationPolicy.optional(
            Category.MEETING,
            Nature.INFORMATIONAL,
            setOf(EMAIL),
            MailKind.PAUSED_MEETING_REMINDER,
        ).copy(defaultOn = setOf(EMAIL)),
    ),

    MEETING_AUTO_ENDED(
        NotificationPolicy.optional(
            Category.MEETING,
            Nature.INFORMATIONAL,
            setOf(EMAIL),
            MailKind.MEETING_AUTO_END_NOTICE,
        )
            .copy(defaultOn = setOf(EMAIL), settingOwner = MEETING_PAUSED_REMINDER),
    ),

    INQUIRY_ANSWERED(
        NotificationPolicy.optional(
            Category.SUPPORT,
            Nature.INFORMATIONAL,
            setOf(WEB, EMAIL),
            MailKind.INQUIRY_ANSWERED,
        )
            .copy(defaultOn = setOf(WEB, EMAIL)),
    ),

    SUBSCRIPTION_ENDED_UNPAID(NotificationPolicy.required(Category.WORKSPACE, Nature.INFORMATIONAL, setOf(WEB))),

    SUBSCRIPTION_BILLING_STOPPED(NotificationPolicy.required(Category.WORKSPACE, Nature.INFORMATIONAL, setOf(WEB))),

    SUBSCRIPTION_PAYMENT_DECLINED(
        NotificationPolicy.required(
            Category.WORKSPACE,
            Nature.INFORMATIONAL,
            setOf(WEB, EMAIL),
            MailKind.PAYMENT_DECLINED,
        ),
    ),
}
