package com.heymoa.workspace.infra.email

import com.heymoa.workspace.application.InvitationEmail
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.time.Instant

class InvitationEmailContentTest :
    DescribeSpec({
        fun email(workspaceName: String = "제품팀", inviterName: String = "관리자") = InvitationEmail(
            invitationId = "0HZXEC1MK6P2Z",
            to = "invitee@heymoa.app",
            workspaceName = workspaceName,
            inviterName = inviterName,
            acceptUrl = "https://heymoa.app/invite?token=abc",
            expiresAt = Instant.parse("2026-08-04T00:00:00Z"),
        )

        describe("html") {
            it("워크스페이스 이름의 HTML을 이스케이프한다 — 사용자 입력이 마크업으로 실행되면 안 된다") {
                val html = InvitationEmailContent.html(
                    email(workspaceName = """제품팀</b><a href="https://evil.example">수락</a>"""),
                )
                // URL 문자열 자체는 남아도 된다 — 태그로 렌더되지 않는 것이 요점이다
                html shouldNotContain """<a href="https://evil.example">"""
                html shouldContain "&lt;a href="
            }
            it("초대자 이름도 이스케이프한다") {
                val html = InvitationEmailContent.html(email(inviterName = "<script>alert(1)</script>"))
                html shouldNotContain "<script>"
                html shouldContain "&lt;script&gt;"
            }
            it("수락 링크는 서버가 만든 값이라 그대로 남는다") {
                InvitationEmailContent.html(email()) shouldContain "https://heymoa.app/invite?token=abc"
            }
        }

        describe("subject") {
            it("제목은 평문이라 이스케이프하지 않는다") {
                InvitationEmailContent.subject(email(workspaceName = "R&D")) shouldContain "R&D"
            }
        }
    })
