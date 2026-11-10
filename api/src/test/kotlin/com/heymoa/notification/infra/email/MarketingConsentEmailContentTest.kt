package com.heymoa.notification.infra.email

import com.heymoa.notification.application.MarketingConsentEmail
import com.heymoa.shared.infra.email.emailTemplateEngine
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.time.Instant

class MarketingConsentEmailContentTest :
    DescribeSpec({
        val content = MarketingConsentEmailContent(emailTemplateEngine())
        fun email(agreed: Boolean) = MarketingConsentEmail(
            userId = "U",
            to = "user@example.com",
            agreed = agreed,
            changedAt = Instant.parse("2026-10-25T13:30:00Z"),
            settingsUrl = "https://heymoa.app/settings/notifications",
        )

        it("동의·거부 사실과 일시, 바꾸는 곳을 싣고 광고 표기는 없다") {
            content.subject(email(true)) shouldBe "[HeyMoa] HeyMoa 제품 소식·혜택 메일 수신에 동의하셨습니다"
            content.subject(email(false)) shouldBe "[HeyMoa] HeyMoa 제품 소식·혜택 메일 수신을 거부하셨습니다"
            val html = content.html(email(true))
            html shouldContain "10월 25일(일) 오후 10시 30분"
            html shouldContain "설정 &gt; 알림의 「제품 소식·혜택」에서 언제든 바꿀 수 있습니다."
            html shouldContain "https://heymoa.app/settings/notifications"
            html shouldNotContain "(광고)"
            content.text(email(false)) shouldContain "처리 내용: 수신 거부\n처리 일시: 10월 25일(일) 오후 10시 30분"
        }
    })
