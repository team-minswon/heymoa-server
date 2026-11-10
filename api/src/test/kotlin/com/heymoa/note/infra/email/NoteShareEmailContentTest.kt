package com.heymoa.note.infra.email

import com.heymoa.note.application.NoteShareEmail
import com.heymoa.shared.application.email.EmailAttachment
import com.heymoa.shared.infra.email.MailLayout
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.thymeleaf.spring6.SpringTemplateEngine
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver
import java.time.Instant

class NoteShareEmailContentTest :
    DescribeSpec({
        val content = NoteShareEmailContent(
            SpringTemplateEngine().apply {
                setTemplateResolver(
                    ClassLoaderTemplateResolver().apply {
                        prefix = "templates/"
                        suffix = ".html"
                        characterEncoding = Charsets.UTF_8.name()
                    },
                )
            },
        )

        fun email(message: String?, requesterName: String = "홍길동") = NoteShareEmail(
            mailId = "0HZXEC1MK6P2Z",
            to = "to@example.com",
            replyTo = "req@heymoa.app",
            requesterName = requesterName,
            subject = "[회의록] 주간 회의",
            noteTitle = "주간 회의",
            // KST 2026-10-15 14:30
            meetingAt = Instant.parse("2026-10-15T05:30:00Z"),
            message = message,
            attachment = EmailAttachment("회의록_주간 회의_20261015.pdf", "application/pdf", byteArrayOf(1)),
        )

        it("메시지 마크업을 이스케이프하고 회의명·일시·첨부 안내를 싣는다") {
            val rendered = content.render(email("확인 부탁드립니다 <script>alert(1)</script>\n다음 줄"))

            rendered.subject shouldBe "[회의록] 주간 회의"
            rendered.html!! shouldNotContain "<script>"
            rendered.html!! shouldContain "&lt;script&gt;"
            rendered.html!! shouldContain "주간 회의"
            rendered.html!! shouldContain "2026년 10월 15일 오후 2시 30분"
            rendered.html!! shouldContain "첨부한 회의록 PDF를 확인하세요."
            rendered.html!! shouldContain "홍길동님이 HeyMoa 에서 보낸 회의록입니다."
            rendered.text shouldContain "다음 줄"
            rendered.text shouldContain "회의명: 주간 회의"
            rendered.text shouldContain "일시: 2026년 10월 15일 오후 2시 30분"
            rendered.text shouldContain "회신하면 홍길동님에게 전달됩니다."
        }

        it("공통 틀 위에 그리고 버튼·수신거부·발신 전용 문구가 없다 — 첨부가 본문이고 회신은 요청자에게 간다") {
            val rendered = content.render(email("확인 부탁드립니다"))

            rendered.html!! shouldContain "max-width:600px"
            // 링크는 로고와 푸터 맨 아래 사이트 줄뿐이다
            Regex("""<a href="([^"]*)"""").findAll(rendered.html!!).map { it.groupValues[1] }.toList() shouldBe
                listOf("https://heymoa.app", "https://heymoa.app")
            rendered.html!! shouldNotContain "<v:roundrect"
            listOf(MailLayout.NO_REPLY_NOTICE, MailLayout.REQUIRED_NOTICE, MailLayout.UNSUBSCRIBE_LABEL)
                .forEach { (rendered.html + rendered.text) shouldNotContain it }
        }

        it("메시지가 없으면 그 자리를 그리지 않는다") {
            val rendered = content.render(email(null))

            rendered.html!! shouldNotContain "pre-wrap"
            rendered.text.lines().first() shouldBe "회의명: 주간 회의"
        }

        it("보낸 사람 표시는 요청자 이름을 한 줄로 접어 서비스 이름을 붙인다") {
            email(null, "홍길동\r\nBcc: x@evil.test").fromName shouldBe "홍길동 Bcc: x@evil.test (HeyMoa)"
            email(null, "").fromName shouldBe "HeyMoa"
        }
    })
