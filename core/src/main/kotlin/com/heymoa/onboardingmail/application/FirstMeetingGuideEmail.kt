package com.heymoa.onboardingmail.application

import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind

data class FirstMeetingGuideEmail(val userId: String, override val to: String, override val language: Language) :
    EmailMessage {
    override val kind = MailKind.FIRST_MEETING_GUIDE
    override val referenceId = userId
}
