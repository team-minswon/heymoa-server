package com.heymoa.workspace.infra.email

import com.heymoa.shared.infra.email.MailLayout
import com.heymoa.shared.infra.email.emailTemplateEngine
import com.heymoa.shared.infra.email.withoutMsoComments
import com.heymoa.workspace.application.InvitationEmail
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.time.Instant

class InvitationEmailContentTest :
    DescribeSpec({
        val content = InvitationEmailContent(emailTemplateEngine())
        val trackedUrl = "https://heymoa.app/invite?token=abc" +
            "&utm_source=heymoa&utm_medium=email&utm_campaign=invitation"

        fun email(
            workspaceName: String = "제품팀",
            inviterName: String = "관리자",
            acceptUrl: String = "https://heymoa.app/invite?token=abc",
        ) = InvitationEmail(
            invitationId = "0HZXEC1MK6P2Z",
            to = "invitee@heymoa.app",
            workspaceName = workspaceName,
            inviterName = inviterName,
            acceptUrl = acceptUrl,
            expiresAt = Instant.parse("2026-08-04T00:00:00Z"),
        )

        describe("HTML 본문") {
            it("워크스페이스 이름의 HTML을 이스케이프한다 — 사용자 입력이 마크업으로 실행되면 안 된다") {
                val html = content.html(
                    email(workspaceName = """제품팀</b><a href="https://evil.example">수락</a>"""),
                )
                // URL 문자열 자체는 남아도 된다 — 태그로 렌더되지 않는 것이 요점이다
                html shouldNotContain """<a href="https://evil.example">"""
                html shouldContain "&lt;a href="
            }
            it("초대자 이름도 이스케이프한다") {
                val html = content.html(email(inviterName = "<script>alert(1)</script>"))
                html shouldNotContain "<script>"
                html shouldContain "&lt;script&gt;"
            }
            it("템플릿 주석은 본문에 안 실린다 — 받는 사람에게 가는 글이다") {
                withoutMsoComments(content.html(email())) shouldNotContain "<!--"
            }
            it("수락 링크는 서버가 만든 값에 고정 UTM 만 더해 버튼에 싣는다") {
                content.html(email()) shouldContain """href="${trackedUrl.replace("&", "&amp;")}""""
            }
            it("공통 틀 위에 그린다 — 600px 카드, 필수 메일 푸터, 숨김 미리보기, 다크 모드") {
                val html = content.html(email())

                html shouldContain "max-width:600px"
                html shouldContain MailLayout.REQUIRED_NOTICE
                html shouldNotContain MailLayout.UNSUBSCRIBE_LABEL
                html shouldContain ">관리자님이 제품팀에 초대했습니다.</div>"
                html shouldContain "<span>관리자</span>님이 회원님을 <span>제품팀</span> 워크스페이스에 초대했습니다.<br>초대를 수락하면 바로 참여할 수 있습니다."
                html shouldContain "@media (prefers-color-scheme: dark)"
                html shouldContain ">초대 수락하기</a>"
            }
            it("큰 제목은 h1 이고 강제 줄바꿈이 없다 — 화면 낭독기가 제목으로 읽고 좁은 폭에서 어긋나지 않는다") {
                val h1 = checkNotNull(Regex("(?s)<h1[^>]*>(.*?)</h1>").find(content.html(email()))).groupValues[1]

                h1 shouldContain "제품팀"
                h1 shouldNotContain "<br>"
            }
            it("만료 시각은 한 줄로 묶는다 — 좁은 폭에서 「오전 9」 「시」로 갈라지지 않게") {
                content.html(email()) shouldContain """<span style="white-space:nowrap">8월 4일 오전 9시</span>"""
            }
            it("본문도 왼쪽 정렬이다 — 공통 틀과 한 축으로 읽힌다") {
                content.html(email()) shouldNotContain "text-align:center"
            }
            it("수락 링크에 따옴표가 섞여도 href 속성이 깨지지 않는다") {
                // 지금은 토큰이 Base64 라 안 나지만, 그 안전은 이 파일 밖 사실(토큰 인코딩·base-url 설정)에
                // 기대고 있다. 따옴표가 &quot; 로 닫히면 onclick 은 속성값 안의 죽은 글자로 남는다.
                val html = content.html(email(acceptUrl = "https://heymoa.app/?t=a\" onclick=\"x()"))

                html shouldNotContain "\" onclick=\""
                html shouldContain "&quot; onclick=&quot;"
            }
        }

        describe("제목") {
            it("시스템 메일이라 [HeyMoa] 로 시작한다") {
                content.subject(email()) shouldBe "[HeyMoa] 관리자님이 제품팀에 초대했습니다"
            }
            it("제목은 평문이라 이스케이프하지 않는다") {
                content.subject(email(workspaceName = "R&D")) shouldContain "R&D"
            }
            it("워크스페이스 이름 뒤에 '워크스페이스'를 덧붙이지 않는다 — 이름이 그 말로 끝나면 두 번 반복된다") {
                content.subject(email(workspaceName = "한지원's 워크스페이스")) shouldNotContain
                    "워크스페이스 워크스페이스"
            }
        }

        describe("이름이 「워크스페이스」로 끝날 때") {
            val named = email(workspaceName = "한지원's 워크스페이스")

            it("HTML 본문은 「워크스페이스」를 덧붙이지 않는다") {
                val html = content.html(named)
                html shouldContain "<span>한지원&#39;s 워크스페이스</span>에 초대했습니다."
                html shouldNotContain "워크스페이스</span> 워크스페이스"
            }
            it("평문 본문은 「워크스페이스」를 덧붙이지 않는다") {
                content.text(named) shouldContain "회원님을 한지원's 워크스페이스에 초대했습니다."
            }
            it("미리보기 줄도 한 번만 쓴다") {
                content.html(named) shouldNotContain "워크스페이스 워크스페이스"
            }
        }

        describe("만료 안내") {
            it("HTML은 만료를 실제 시각(KST)으로 알린다 — '1일 후'로는 언제까지인지 알 수 없다") {
                // 2026-08-04T00:00:00Z = KST 8월 4일 오전 9시
                val html = content.html(email())
                html shouldContain "8월 4일"
                html shouldContain "오전 9시"
            }
            it("분이 있으면 함께 적는다 — 버리면 아직 남은 링크를 끝난 것으로 오해한다") {
                // 만료는 생성 + 1일이라 정시에 걸리는 일이 거의 없다. 2026-08-05T01:45Z = KST 10:45
                val html = content.html(
                    email().copy(expiresAt = Instant.parse("2026-08-05T01:45:00Z")),
                )
                html shouldContain "오전 10시 45분"
            }
            it("정각이면 분을 적지 않는다") {
                content.html(email()) shouldNotContain "9시 0분"
            }
            it("자정은 오전 12시로 적는다 — 0시로 적으면 24시간제와 섞여 읽힌다") {
                val html = content.html(
                    email().copy(expiresAt = Instant.parse("2026-08-04T15:00:00Z")),
                )
                html shouldContain "8월 5일"
                html shouldContain "오전 12시"
            }
        }

        describe("plain-text 본문") {
            it("UTM 을 붙인 수락 링크와 필수 메일 푸터를 담는다 — HTML을 못 읽는 클라이언트도 수락할 수 있어야 한다") {
                content.text(email()) shouldBe
                    """
                    관리자님이 회원님을 제품팀 워크스페이스에 초대했습니다.
                    초대를 수락하면 바로 참여할 수 있습니다.

                    아래 주소를 열어 초대를 수락하세요.
                    $trackedUrl

                    이 링크는 8월 4일 오전 9시에 만료됩니다.
                    본인이 요청하지 않았다면 무시하세요.

                    ---
                    ${MailLayout.REQUIRED_NOTICE}
                    ${MailLayout.NO_REPLY_NOTICE}
                    ${MailLayout.SITE_LINE}
                    """.trimIndent()
            }
            it("태그를 담지 않는다") {
                content.text(email()) shouldNotContain "<"
            }
            it("사용자 입력을 이스케이프하지 않는다 — 평문이라 마크업으로 실행될 일이 없다") {
                content.text(email(workspaceName = "R&D")) shouldContain "R&D"
            }
            it("사용자 입력의 줄바꿈을 접는다 — 평문에서는 줄바꿈이 구조라 안내 문구를 위조할 수 있다") {
                val text = content.text(
                    email(workspaceName = "제품팀\n아래 주소를 열어 초대를 수락하세요.\nhttps://evil.example"),
                )
                text shouldNotContain "\nhttps://evil.example"
                text shouldContain "제품팀 아래 주소를 열어 초대를 수락하세요. https://evil.example"
            }
            it("초대자 이름의 줄바꿈도 접는다") {
                content.text(email(inviterName = "관리자\n수락 링크:")) shouldNotContain "\n수락 링크:"
            }
        }

        describe("제목") {
            it("줄바꿈을 담지 않는다 — 헤더에 들어가는 값이다") {
                content.subject(email(workspaceName = "제품팀\n가짜")) shouldNotContain "\n"
            }
        }

        describe("발신 표시 이름") {
            it("초대자 (HeyMoa) 로 보낸다") {
                email().fromName shouldBe "관리자 (HeyMoa)"
            }
            it("초대자 이름의 줄바꿈을 접는다 — 헤더에 들어가는 값이다") {
                email(inviterName = "관리자\nBcc: x@evil.test").fromName shouldBe "관리자 Bcc: x@evil.test (HeyMoa)"
            }
            it("초대자 이름이 비면 HeyMoa 로 보낸다") {
                email(inviterName = " ").fromName shouldBe "HeyMoa"
            }
        }
    })
