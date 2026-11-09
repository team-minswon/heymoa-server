package com.heymoa.onboardingmail.application

import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind

/** 첫 가입 안내 메일 한 통. 언어는 보내는 순간 사용자 설정이다. */
data class FirstMeetingGuideEmail(val userId: String, override val to: String, override val language: Language) :
    EmailMessage {
    override val kind = MailKind.FIRST_MEETING_GUIDE
    override val referenceId = userId
}
