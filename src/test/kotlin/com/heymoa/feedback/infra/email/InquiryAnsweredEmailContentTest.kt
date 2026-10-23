package com.heymoa.feedback.infra.email

import com.heymoa.feedback.application.InquiryAnsweredEmail
import com.heymoa.feedback.domain.FeedbackKind
import com.heymoa.notification.application.dto.UnsubscribeLinks
import com.heymoa.shared.infra.email.emailTemplateEngine
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.time.Instant

class InquiryAnsweredEmailContentTest :
    DescribeSpec({
        val content = InquiryAnsweredEmailContent(emailTemplateEngine())
        fun email(answer: String) = InquiryAnsweredEmail(
            feedbackId = "F",
            to = "asker@example.com",
            feedbackKind = FeedbackKind.QUESTION,
            receivedAt = Instant.parse("2026-10-20T07:20:00Z"),
            answer = answer,
            inquiryUrl = "https://heymoa.app/inquiries/F",
            unsubscribe = UnsubscribeLinks(
                "https://heymoa.app/unsubscribe?t=x",
                "https://api.heymoa.app/v1/mail/unsubscribe?t=x",
            ),
            settingsUrl = "https://heymoa.app/settings/notifications",
        )

        describe("문의 답변 메일 본문은") {
            it("답변을 이스케이프하고 줄바꿈을 <br> 로, 빈 줄은 빈 줄로 남긴다") {
                val html = content.html(email("첫 줄 <b>굵게</b> & 끝\r\n\r\n셋째 줄"))

                html shouldContain "첫 줄 &lt;b&gt;굵게&lt;/b&gt; &amp; 끝<br><br>셋째 줄"
                html shouldNotContain "<b>굵게"
            }

            it("텍스트 파트에도 같은 답변을 줄바꿈 그대로 싣는다") {
                val text = content.text(email("첫 줄 <b> & 끝\n\n셋째 줄"))

                text shouldContain
                    "보내 주신 문의(사용 문의, 10월 20일(화))\n\n첫 줄 <b> & 끝\n\n셋째 줄\n\n서비스에서 보기: https://heymoa.app/inquiries/F"
                text shouldContain InquiryAnsweredEmailContent.NO_REPLY
            }

            it("http·https 주소만 링크로 바꾸고 끝 문장부호와 붙은 한글은 링크에서 뺀다") {
                val html = content.html(
                    email(
                        "자세한 내용은 https://heymoa.app/privacy?a=1&b=2. 또는 (http://x.io/y)를 보세요.\nhttps://heymoa.app/terms에서",
                    ),
                )

                html shouldContain """href="https://heymoa.app/privacy?a=1&amp;b=2""""
                html shouldContain """>https://heymoa.app/privacy?a=1&amp;b=2</a>. 또는 ("""
                html shouldContain """href="http://x.io/y""""
                html shouldContain """>http://x.io/y</a>)를"""
                html shouldContain """>https://heymoa.app/terms</a>에서"""
            }

            it("javascript: 같은 다른 스킴과 주소 속 꺾쇠는 링크·태그가 되지 않는다") {
                val html = content.html(email("javascript:alert(1) ftp://x.io https://a.io/<script>"))

                html shouldNotContain """href="javascript"""
                html shouldNotContain """href="ftp"""
                html shouldNotContain "<script>"
                html shouldContain """href="https://a.io/""""
                html shouldContain """>https://a.io/</a>&lt;script&gt;"""
            }

            it("텍스트 파트에는 주소를 그대로 둔다") {
                content.text(email("https://heymoa.app/privacy.")) shouldContain "\n\nhttps://heymoa.app/privacy.\n\n"
            }

            it("3000자 답변을 자르지 않고 싣는다") {
                val long = "가".repeat(2999) + "끝"

                content.html(email(long)) shouldContain long
                content.text(email(long)) shouldContain long
            }

            it("원래 문의 내용 자리 없이 종류·날짜 한 줄과 버튼·답장 안내·수신거부를 둔다") {
                val html = content.html(email("답"))

                html shouldContain "보내 주신 문의(사용 문의, 10월 20일(화))"
                html shouldContain "서비스에서 보기"
                html shouldContain InquiryAnsweredEmailContent.NO_REPLY
                html shouldContain "https://heymoa.app/unsubscribe?t=x"
                content.subject() shouldBe "[HeyMoa] 문의에 답변이 등록되었습니다"
            }
        }
    })
