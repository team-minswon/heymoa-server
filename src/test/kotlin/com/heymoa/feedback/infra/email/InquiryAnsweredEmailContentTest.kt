package com.heymoa.feedback.infra.email

import com.heymoa.feedback.application.InquiryAnsweredEmail
import com.heymoa.feedback.domain.FeedbackKind
import com.heymoa.notification.application.dto.UnsubscribeLinks
import com.heymoa.shared.infra.email.MailLayout
import com.heymoa.shared.infra.email.emailTemplateEngine
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.time.Instant

class InquiryAnsweredEmailContentTest :
    DescribeSpec({
        val content = InquiryAnsweredEmailContent(emailTemplateEngine())
        fun email(answer: String, question: String = "녹음이 멈춰요") = InquiryAnsweredEmail(
            feedbackId = "F",
            to = "asker@example.com",
            feedbackKind = FeedbackKind.QUESTION,
            receivedAt = Instant.parse("2026-10-20T07:20:00Z"),
            question = question,
            answer = answer,
            inquiryUrl = "https://heymoa.app/inquiries/F",
            unsubscribe = UnsubscribeLinks(
                "https://heymoa.app/unsubscribe?t=x",
                "https://api.heymoa.app/v1/mail/unsubscribe?t=x",
            ),
            settingsUrl = "https://heymoa.app/settings/notifications",
        )

        describe("문의 답변 메일 본문은") {
            it("답변을 이스케이프하고 줄은 <br>, 빈 줄로 나뉜 문단은 <p> 로 싣는다 — 빈 줄이 여럿이어도 문단 하나 간격이다") {
                val html = content.html(email("첫 줄 <b>굵게</b> & 끝\r\n둘째 줄\r\n\r\n \n\n셋째 줄"))

                html shouldContain "첫 줄 &lt;b&gt;굵게&lt;/b&gt; &amp; 끝<br>둘째 줄</p>"
                html shouldContain "; margin-top:14px\">셋째 줄</p>"
                html shouldNotContain "<br><br>"
                html shouldNotContain "<b>굵게"
            }

            it("텍스트 파트에 인용한 문의와 답변을 싣고 연속 빈 줄은 하나로 접는다") {
                val text = content.text(email("첫 줄 <b> & 끝\n\n\n\n셋째 줄", "녹음이\n멈춰요\n\n\n도와주세요"))

                text shouldContain "보내 주신 문의 · 사용 문의 · 10월 20일(화)\n> 녹음이\n> 멈춰요\n>\n> 도와주세요\n\n" +
                    "HeyMoa 답변\n첫 줄 <b> & 끝\n\n셋째 줄\n\n서비스에서 보기: https://heymoa.app/inquiries/F"
            }

            it("문의는 web 이 붙인 화면·환경 꼬리를 빼고 이스케이프해 답변 위에 인용한다") {
                val html = content.html(email("답", "전사가 <멈춰요>\n\n---\n화면: /w/1/notes/2\n환경: Chrome"))

                html shouldContain "전사가 &lt;멈춰요&gt;"
                html shouldNotContain "화면: /w/1"
                html shouldNotContain "환경: Chrome"
                html.indexOf("보내 주신 문의 · 사용 문의 · 10월 20일(화)") shouldBeLessThan html.indexOf("전사가")
                html.indexOf("전사가") shouldBeLessThan html.indexOf("HeyMoa 답변")
                html shouldContain "border-left:3px solid #e7e5e4"
                content.text(email("답", "질문\n\n---\n화면: /w\n환경: x")) shouldNotContain "화면: /w"
            }

            it("600자가 넘는 문의는 앞 600자만 싣고 서비스에서 전체 보기를 단다") {
                val long = "가".repeat(600) + "나머지"
                val html = content.html(email("답", long))

                html shouldContain "가".repeat(600)
                html shouldNotContain "나머지"
                html shouldContain ">서비스에서 전체 보기</a>"
                content.text(email("답", long)) shouldContain "> …\n> 서비스에서 전체 보기: https://heymoa.app/inquiries/F"
                content.html(email("답", "가".repeat(600))) shouldNotContain "서비스에서 전체 보기"
            }

            it("꼬리만 있는 문의는 인용 자리를 그리지 않는다") {
                content.html(email("답", "\n\n---\n화면: /w\n환경: x")) shouldNotContain "보내 주신 문의 ·"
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
                content.text(email("https://heymoa.app/privacy.")) shouldContain
                    "HeyMoa 답변\nhttps://heymoa.app/privacy.\n\n"
            }

            it("3000자 답변을 자르지 않고 싣는다") {
                val long = "가".repeat(2999) + "끝"

                content.html(email(long)) shouldContain long
                content.text(email(long)) shouldContain long
            }

            it("회색 상자 없이 버튼·수신거부를 두고 끝맺음은 푸터의 발신 전용 안내 하나다") {
                val html = content.html(email("답"))

                html shouldNotContain """class="mail-callout"""
                html shouldContain "서비스에서 보기"
                html shouldNotContain "답장하지 말고"
                html shouldContain MailLayout.NO_REPLY_NOTICE
                html shouldContain "https://heymoa.app/unsubscribe?t=x"
                content.subject() shouldBe "[HeyMoa] 문의에 답변이 등록되었습니다"
            }
        }
    })
