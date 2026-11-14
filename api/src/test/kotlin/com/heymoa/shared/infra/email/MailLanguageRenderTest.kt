package com.heymoa.shared.infra.email

import com.heymoa.billing.application.PaymentCompletedEmail
import com.heymoa.billing.application.PaymentDeclinedEmail
import com.heymoa.billing.application.PaymentNotApprovedEmail
import com.heymoa.billing.application.PaymentRefundedEmail
import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.billing.infra.email.BillingMailText
import com.heymoa.billing.infra.email.PaymentCompletedEmailContent
import com.heymoa.billing.infra.email.PaymentDeclinedEmailContent
import com.heymoa.billing.infra.email.PaymentNotApprovedEmailContent
import com.heymoa.billing.infra.email.PaymentRefundedEmailContent
import com.heymoa.feedback.application.InquiryAnsweredEmail
import com.heymoa.feedback.domain.FeedbackKind
import com.heymoa.feedback.infra.email.InquiryAnsweredEmailContent
import com.heymoa.note.application.MeetingAutoEndNoticeEmail
import com.heymoa.note.application.NoteResultEmail
import com.heymoa.note.application.NoteShareEmail
import com.heymoa.note.application.PausedMeetingReminderEmail
import com.heymoa.note.infra.email.MeetingAutoEndNoticeEmailContent
import com.heymoa.note.infra.email.NoteResultEmailContent
import com.heymoa.note.infra.email.NoteShareEmailContent
import com.heymoa.note.infra.email.PausedMeetingReminderEmailContent
import com.heymoa.notification.application.MarketingConsentEmail
import com.heymoa.notification.application.dto.UnsubscribeLinks
import com.heymoa.notification.infra.email.MarketingConsentEmailContent
import com.heymoa.shared.application.email.EmailAttachment
import com.heymoa.shared.application.email.EmailContent
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.domain.Language
import com.heymoa.workspace.application.InvitationEmail
import com.heymoa.workspace.application.WorkspaceAdminTransferredEmail
import com.heymoa.workspace.application.WorkspaceDeletedEmail
import com.heymoa.workspace.infra.email.InvitationEmailContent
import com.heymoa.workspace.infra.email.WorkspaceAdminTransferredEmailContent
import com.heymoa.workspace.infra.email.WorkspaceDeletedEmailContent
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.time.Instant

/**
 * 메일 언어(APP-1509). 받는 사람의 언어가 en 이면 우리가 쓰는 글(제목 접두·본문 틀·표 머리·버튼·푸터·날짜)이 모두 영어다.
 * 사용자가 쓴 값(이름·제목·메시지·문의)은 영어 값으로 넣어, 남은 한글이 있으면 그것은 우리 문구다.
 */
class MailLanguageRenderTest :
    DescribeSpec({
        val engine = emailTemplateEngine()
        val at = Instant.parse("2026-10-20T07:20:00Z") // KST 10월 20일(화) 오후 4시 20분
        val links =
            UnsubscribeLinks(
                "https://heymoa.app/unsubscribe?t=x&lang=en",
                "https://api.heymoa.app/v1/mail/unsubscribe?t=x",
            )
        val url = "https://heymoa.app/w/W/notes/N"
        val en = Language.EN

        val mails: List<Pair<EmailContent, EmailMessage>> = listOf(
            InvitationEmailContent(engine) to
                InvitationEmail("I", "to@example.com", "Product", "Alex", "https://heymoa.app/invite?token=t", at, en),
            NoteShareEmailContent(engine) to NoteShareEmail(
                "M", "to@example.com", "alex@example.com", "Alex", "Weekly sync notes", "Weekly sync", at,
                "Here are the notes.", EmailAttachment("notes.pdf", "application/pdf", byteArrayOf(1)), null, en,
            ),
            NoteResultEmailContent(engine) to NoteResultEmail(
                "M", "to@example.com", null, "Alex", "Weekly sync", "We agreed on the date.", url, null, en,
            ),
            PausedMeetingReminderEmailContent(engine) to PausedMeetingReminderEmail(
                "F", "to@example.com", "Product", "Weekly sync", at, 2, at.plusSeconds(86_400), url, links, url, en,
            ),
            MeetingAutoEndNoticeEmailContent(engine) to MeetingAutoEndNoticeEmail(
                "F", "to@example.com", "Product", "Weekly sync", at, at.plusSeconds(86_400), 3, url, links, url, en,
            ),
            MarketingConsentEmailContent(engine) to MarketingConsentEmail("U", "to@example.com", true, at, url, en),
            WorkspaceDeletedEmailContent(engine) to
                WorkspaceDeletedEmail("W", "to@example.com", "Product", at, "https://heymoa.app", en),
            WorkspaceAdminTransferredEmailContent(engine) to
                WorkspaceAdminTransferredEmail("W", "to@example.com", "Product", url, en),
            PaymentCompletedEmailContent(engine) to PaymentCompletedEmail(
                "A", "to@example.com", "Product", "HeyMoa monthly", 24_900, at,
                BillingPeriod(at, at.plusSeconds(86_400)), at.plusSeconds(86_400), "VISA 4111****1111",
                "https://pg.example.com/r", true, url, "https://heymoa.app/en/terms#section-13", en,
            ),
            PaymentRefundedEmailContent(engine) to PaymentRefundedEmail(
                "R", "to@example.com", "Product", 24_900, at, at, PaymentRefundedEmail.Outcome.PRO_ENDED, true, url, en,
            ),
            PaymentNotApprovedEmailContent(engine) to
                PaymentNotApprovedEmail("A", "to@example.com", "Product", "HeyMoa monthly", 24_900, true, url, en),
            PaymentDeclinedEmailContent(engine) to
                PaymentDeclinedEmail("C", "to@example.com", "Product", 24_900, at, true, url, en),
            InquiryAnsweredEmailContent(engine) to InquiryAnsweredEmail(
                "Q", "to@example.com", FeedbackKind.QUESTION, at, "How do I resume?", "Press resume.",
                url, links, url, en,
            ),
        )

        describe("받는 사람의 언어가 en 이면") {
            mails.forEach { (content, email) ->
                it("${email.kind} 의 제목·HTML·평문에 한글이 없다") {
                    val rendered = content.render(email)

                    rendered.subject shouldNotContainHangul "subject"
                    // 글꼴 이름(맑은 고딕)은 받는 사람에게 보이는 글이 아니다
                    val html = withoutMsoComments(rendered.html!!).replace("맑은 고딕", "")
                    html.withoutSeller() shouldNotContainHangul "html"
                    rendered.text.withoutSeller() shouldNotContainHangul "text"
                    rendered.html!! shouldContain """lang="en""""
                }
            }

            it("날짜는 서울 시각에 시간대를 붙여 적는다 — 다른 시간대의 사람이 제 시각으로 읽지 않게") {
                MailLayout.at(at, en) shouldBe "Tue, Oct 20, 4:20 PM KST"
                MailLayout.at(Instant.parse("2026-10-20T07:00:00Z"), en) shouldBe "Tue, Oct 20, 4 PM KST"
            }

            it("공유 메일은 보낸 사람이 누구이고 회신이 그 사람에게 간다고 영어로 적는다") {
                val (content, email) = mails[1]
                val rendered = content.render(email)

                rendered.subject shouldBe "Weekly sync notes"
                rendered.text shouldContain "Meeting: Weekly sync"
                rendered.text shouldContain "Date: Oct 20, 2026, 4:20 PM KST"
                rendered.text shouldContain "Alex sent these meeting notes from HeyMoa."
                rendered.text shouldContain "Replies go to Alex."
            }

            it("초대 메일은 이름이 workspace 로 끝나면 덧붙이지 않는다") {
                val email =
                    InvitationEmail("I", "to@example.com", "Design Workspace", "Alex", "https://heymoa.app/i", at, en)
                InvitationEmailContent(engine).text(email) shouldContain "Alex invited you to Design Workspace."
            }
        }

        describe("언어가 ko 면") {
            it("지금까지와 같은 한국어 메일이다") {
                val email = InvitationEmail("I", "to@example.com", "제품팀", "관리자", "https://heymoa.app/i", at)
                val rendered = InvitationEmailContent(engine).render(email)

                rendered.subject shouldBe "[HeyMoa] 관리자님이 제품팀에 초대했습니다"
                rendered.html!! shouldContain """lang="ko""""
                rendered.text shouldContain "관리자님이 회원님을 제품팀 워크스페이스에 초대했습니다."
            }
        }
    })

// 결제 메일의 판매자 정보 값은 사업자등록증 그대로 한국어로 싣는다(로마자로 바꾸지 않는다) — 우리 문구가 아니다
private fun String.withoutSeller() = BillingMailText.SELLER.values().fold(this) { acc, value -> acc.replace(value, "") }

private val HANGUL = Regex("""[가-힣ㄱ-ㆎ]""")

private infix fun String.shouldNotContainHangul(part: String) {
    val found = HANGUL.find(this)
    if (found != null) {
        val around = substring(maxOf(0, found.range.first - 40), minOf(length, found.range.last + 40))
        throw AssertionError("$part 에 한글이 남았습니다: …$around…")
    }
    this shouldNotContain "�"
}
