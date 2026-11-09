package com.heymoa.onboardingmail

import com.heymoa.onboardingmail.application.FirstMeetingGuideEmail
import com.heymoa.onboardingmail.infra.FirstMeetingGuideEmailContent
import com.heymoa.shared.domain.Language
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain

class FirstMeetingGuideEmailContentTest :
    DescribeSpec({
        val content = FirstMeetingGuideEmailContent()
        fun render(language: Language) = content.render(FirstMeetingGuideEmail("u1", "a@example.com", language))

        describe("언어에 맞는 제목과 본문을 그린다") {
            it("한국어") {
                val mail = render(Language.KO)
                mail.subject shouldBe "[HeyMoa] HeyMoa를 소개합니다"
                mail.html!! shouldContain "utm_campaign=first-meeting-guide"
            }
            it("영어는 한글 없이 영어 경로를 가리킨다") {
                val mail = render(Language.EN)
                mail.subject shouldBe "[HeyMoa] Meet HeyMoa"
                // 글꼴 이름(맑은 고딕)은 문구가 아니라 지우고 본다
                val copy = mail.html!!.replace(Regex("font-family:[^;\"]*"), "")
                Regex("[가-힣]").containsMatchIn(copy) shouldBe false
                mail.html!! shouldContain "heymoa.app/en"
            }
        }
    })
