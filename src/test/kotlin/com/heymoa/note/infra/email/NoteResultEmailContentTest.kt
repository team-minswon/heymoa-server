package com.heymoa.note.infra.email

import com.heymoa.note.application.NoteResultEmail
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.thymeleaf.spring6.SpringTemplateEngine
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver

class NoteResultEmailContentTest :
    DescribeSpec({
        val content = NoteResultEmailContent(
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
        val email = NoteResultEmail(
            mailId = "0HZXEC1MK6P2Z",
            to = "to@heymoa.app",
            replyTo = "req@heymoa.app",
            requesterName = "요청자",
            subject = "회의 결과",
            body = "결정: <script>alert(1)</script>\n다음 단계",
            noteUrl = "https://heymoa.app/w/W/notes/N",
        )

        it("본문 마크업을 이스케이프하고 노트 링크를 싣는다") {
            val rendered = content.render(email)

            rendered.subject shouldContain "회의 결과"
            rendered.html!! shouldNotContain "<script>"
            rendered.html!! shouldContain "&lt;script&gt;"
            rendered.html!! shouldContain "https://heymoa.app/w/W/notes/N"
            rendered.text shouldContain "노트 보기: https://heymoa.app/w/W/notes/N"
            rendered.text shouldContain "다음 단계"
            rendered.text shouldContain "요청자님의 요청으로 보낸 메일입니다"
            rendered.html!! shouldContain "요청자님의 요청으로 보낸 메일입니다"
            rendered.html!! shouldContain "보낸 메일입니다.</span><br><span>회신하면 요청자님에게 전달됩니다."
            rendered.text shouldContain "보낸 메일입니다. 회신하면 요청자님에게 전달됩니다."
        }
    })
