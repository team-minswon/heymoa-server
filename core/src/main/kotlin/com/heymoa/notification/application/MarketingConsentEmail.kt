package com.heymoa.notification.application

import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind
import java.time.Instant

/** 광고성 정보 수신 동의·철회 확인 한 통(APP-1392). 광고가 아닌 필수 안내라 `(광고)` 표기도 수신거부 링크도 없다. */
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
