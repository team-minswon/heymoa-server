package com.heymoa.shared.domain

enum class MailKind {
    INVITATION,
    NOTE_RESULT,

    NOTE_SHARE,

    PAUSED_MEETING_REMINDER,

    MEETING_AUTO_END_NOTICE,

    INQUIRY_ANSWERED,

    WORKSPACE_DELETED,

    WORKSPACE_ADMIN_TRANSFERRED,

    MARKETING_CONSENT_CHANGED,

    FIRST_MEETING_GUIDE,

    PAYMENT_COMPLETED,

    PAYMENT_REFUNDED,

    PAYMENT_NOT_APPROVED,

    PAYMENT_DECLINED,
    ;

    val utmCampaign: String get() = name.lowercase().replace('_', '-')
}
