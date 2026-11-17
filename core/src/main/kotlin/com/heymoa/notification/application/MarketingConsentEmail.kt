package com.heymoa.notification.application

import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind
import java.time.Instant

data class MarketingConsentEmail(
    val userId: String,
    override val to: String,
    val agreed: Boolean,
    val changedAt: Instant,
    val settingsUrl: String,
    override val language: Language = Language.KO,
) : EmailMessage {
    override val kind get() = MailKind.MARKETING_CONSENT_CHANGED
    override val referenceId get() = userId
    override val fromName get() = "HeyMoa"
}
