package com.heymoa.onboardingmail.infra

import com.heymoa.shared.application.email.EmailContent
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.application.email.RenderedEmail
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind
import org.springframework.stereotype.Component

/**
 * 첫 가입 안내 메일(PRO-73)의 제목과 본문. 본문은 운영에서 보내 온 두 언어의 완성된 HTML 이라 템플릿 엔진을 거치지 않고 리소스를 그대로 싣는다
 * (모든 링크의 UTM 값이 이미 들어 있다). 정보성 안내라 `(광고)` 를 붙이지 않는다.
 */
@Component
class FirstMeetingGuideEmailContent : EmailContent {
    override val kind = MailKind.FIRST_MEETING_GUIDE

    private val html = Language.entries.associateWith { load("mail/first-meeting-guide.${it.code}.html") }

    override fun render(email: EmailMessage): RenderedEmail {
        val language = email.language
        return RenderedEmail(SUBJECT.getValue(language), html.getValue(language), TEXT.getValue(language))
    }

    private fun load(path: String) = requireNotNull(javaClass.classLoader.getResource(path)) { "메일 본문이 없습니다: $path" }
        .readText()

    private companion object {
        val SUBJECT = mapOf(
            Language.KO to "[HeyMoa] HeyMoa를 소개합니다",
            Language.EN to "[HeyMoa] Meet HeyMoa",
        )
        val TEXT = mapOf(
            Language.KO to "HeyMoa로 첫 회의를 기록해 보세요. https://heymoa.app",
            Language.EN to "Record your first meeting with HeyMoa. https://heymoa.app/en",
        )
    }
}
