package com.heymoa.shared.infra.email

import com.heymoa.billing.application.PaymentCompletedEmail
import com.heymoa.billing.application.PaymentDeclinedEmail
import com.heymoa.billing.application.PaymentNotApprovedEmail
import com.heymoa.billing.application.PaymentRefundedEmail
import com.heymoa.billing.domain.BillingPeriod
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
import com.heymoa.notification.application.dto.UnsubscribeLinks
import com.heymoa.shared.application.WebLinks
import com.heymoa.shared.application.email.EmailAttachment
import com.heymoa.shared.application.email.EmailContent
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind
import com.heymoa.workspace.application.InvitationEmail
import com.heymoa.workspace.infra.email.InvitationEmailContent
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.io.File
import java.time.Instant

/**
 * 메일 미리보기 산출(발송 없음). 사람이 시험 메일을 보내거나 눈으로 볼 수 있게 종류마다 `build/mail-preview/<종류>` 에
 * `.html`·`.txt`·`.subject.txt`·`.headers.txt` 를 쓴다. 값은 예시이고 수신거부 링크의 토큰은 실제 토큰이 아니다(`t=preview`).
 *
 * ```
 * ./gradlew test --tests '*MailPreviewExport*' --rerun
 * ```
 */
class MailPreviewExportTest {
    private val engine = emailTemplateEngine()
    private val out = File("build/mail-preview")
    private val web = "https://heymoa.app"
    private val unsubscribe = UnsubscribeLinks(
        pageUrl = "$web/unsubscribe?t=preview",
        oneClickUrl = "https://api.heymoa.app/v1/mail/unsubscribe?t=preview",
    )
    private val pausedAt = Instant.parse("2026-10-20T07:20:00Z")
    private val endsAt = Instant.parse("2026-10-23T07:20:00Z")
    private val to = "preview@example.com"
    private val title = "주간 제품 회의"
    private val workspace = "제품팀"

    @Test
    fun `메일 종류마다 미리보기 파일을 쓴다`() {
        out.mkdirs()
        val reminderUrl = noteUrl(MailKind.PAUSED_MEETING_REMINDER)
        val reminder = PausedMeetingReminderEmail(
            "PREVIEW", to, workspace, title, pausedAt, 1, endsAt, reminderUrl, unsubscribe,
            settingsUrl(MailKind.PAUSED_MEETING_REMINDER),
        )
        val written = listOf(
            export(
                "invitation",
                InvitationEmailContent(engine),
                InvitationEmail(
                    invitationId = "PREVIEW",
                    to = to,
                    workspaceName = workspace,
                    inviterName = "이서연",
                    acceptUrl = WebLinks.invite(web, "preview"),
                    expiresAt = Instant.parse("2026-10-24T07:20:00Z"),
                ),
            ),
            export(
                "note-result",
                NoteResultEmailContent(engine),
                NoteResultEmail(
                    mailId = "PREVIEW",
                    to = to,
                    replyTo = "requester@example.com",
                    requesterName = "이서연",
                    subject = "주간 제품 회의 결과 공유",
                    body = "오늘 회의에서 정한 일을 정리했습니다.\n\n- 출시 일정 확정\n- 담당 배정",
                    noteUrl = "$web/w/0KXH3M7QW2B9C/notes/0KXJ5R2TN8D4F",
                ),
            ),
            export(
                "note-share",
                NoteShareEmailContent(engine),
                NoteShareEmail(
                    mailId = "PREVIEW",
                    to = to,
                    replyTo = "requester@example.com",
                    requesterName = "이서연",
                    subject = "주간 제품 회의 회의록",
                    noteTitle = title,
                    meetingAt = pausedAt,
                    message = "회의록을 공유합니다.",
                    attachment = EmailAttachment("주간 제품 회의.pdf", "application/pdf", ByteArray(0)),
                ),
            ),
            export("paused-meeting-reminder-announced", PausedMeetingReminderEmailContent(engine), reminder),
            export(
                "paused-meeting-reminder",
                PausedMeetingReminderEmailContent(engine),
                reminder.copy(autoEndAt = null),
            ),
            export(
                "meeting-auto-end-notice",
                MeetingAutoEndNoticeEmailContent(engine),
                MeetingAutoEndNoticeEmail(
                    "PREVIEW", to, workspace, title, pausedAt, endsAt, 3,
                    noteUrl(MailKind.MEETING_AUTO_END_NOTICE), unsubscribe,
                    settingsUrl(MailKind.MEETING_AUTO_END_NOTICE),
                ),
            ),
            export(
                "payment-completed",
                PaymentCompletedEmailContent(engine),
                PaymentCompletedEmail(
                    "PREVIEW", to, workspace, "HeyMoa 월 구독", 24_900, pausedAt,
                    BillingPeriod(pausedAt, Instant.parse("2026-11-20T07:20:00Z")),
                    Instant.parse("2026-11-20T07:20:00Z"), "신한카드 4111********1111", "https://pg.example.com/receipt",
                    true, billingUrl(MailKind.PAYMENT_COMPLETED), WebLinks.termsRefund(web, Language.KO),
                ),
            ),
            export(
                "payment-refunded",
                PaymentRefundedEmailContent(engine),
                PaymentRefundedEmail(
                    "PREVIEW", to, workspace, 24_900, endsAt, pausedAt, PaymentRefundedEmail.Outcome.PRO_ENDED, true,
                    billingUrl(MailKind.PAYMENT_REFUNDED),
                ),
            ),
            export(
                "payment-not-approved",
                PaymentNotApprovedEmailContent(engine),
                PaymentNotApprovedEmail(
                    "PREVIEW",
                    to,
                    workspace,
                    "HeyMoa 월 구독",
                    24_900,
                    true,
                    WebLinks.fromMail(WebLinks.workspacePlans(web, "0HZXEC1MK6P2A"), MailKind.PAYMENT_NOT_APPROVED),
                ),
            ),
            export(
                "payment-declined",
                PaymentDeclinedEmailContent(engine),
                PaymentDeclinedEmail(
                    "PREVIEW",
                    to,
                    workspace,
                    24_900,
                    endsAt,
                    true,
                    WebLinks.fromMail(WebLinks.workspacePlans(web, "0HZXEC1MK6P2A"), MailKind.PAYMENT_DECLINED),
                ),
            ),
            export(
                "inquiry-answered",
                InquiryAnsweredEmailContent(engine),
                InquiryAnsweredEmail(
                    "PREVIEW",
                    to,
                    FeedbackKind.QUESTION,
                    pausedAt,
                    INQUIRY_QUESTION,
                    INQUIRY_ANSWER,
                    WebLinks.fromMail(WebLinks.inquiry(web, "0KXK7P3QW9B2C"), MailKind.INQUIRY_ANSWERED),
                    unsubscribe,
                    settingsUrl(MailKind.INQUIRY_ANSWERED),
                ),
            ),
        )

        written.forEach { assertThat(File(out, "$it.html")).exists() }
    }

    private fun billingUrl(kind: MailKind) = WebLinks.fromMail(WebLinks.myPayments(web), kind)

    private fun settingsUrl(kind: MailKind) = WebLinks.fromMail(WebLinks.notificationSettings(web), kind)

    private fun noteUrl(kind: MailKind) = WebLinks.fromMail(WebLinks.note(web, "0KXH3M7QW2B9C", "0KXJ5R2TN8D4F"), kind)

    private fun export(name: String, content: EmailContent, email: EmailMessage): String {
        val rendered = content.render(email)
        // 틀의 자리 이름(`title`·`body`)과 같은 이름의 변수를 넣으면 템플릿 원문이 글자로 나간다(APP-1326) — 모든 종류에서 막는다
        assertThat(rendered.html.orEmpty()).`as`(name).doesNotContainPattern("""\sth:[a-z]""").doesNotContain("&lt;div")
        File(out, "$name.html").writeText(rendered.html.orEmpty())
        File(out, "$name.txt").writeText(rendered.text)
        File(out, "$name.subject.txt").writeText(rendered.subject)
        val headers = linkedMapOf(
            "From" to "${email.fromName ?: "HeyMoa"} <no-reply@heymoa.app>",
            "To" to email.to,
            "Subject" to rendered.subject,
        ) + email.replyTo?.let { mapOf("Reply-To" to it) }.orEmpty() + email.headers
        File(out, "$name.headers.txt").writeText(headers.entries.joinToString("\n") { "${it.key}: ${it.value}" } + "\n")
        return name
    }

    private companion object {
        /** 문의 미리보기의 사용자 문의 예시. web 이 붙이는 화면·환경 꼬리까지 넣어 메일에서 빠지는지 본다 */
        val INQUIRY_QUESTION = "회의를 녹음하다가 일시정지했는데 다시 이어서 녹음하려면 어떻게 해야 하나요?\n" +
            "회의록 공유 메일은 외부 사람에게도 보낼 수 있는지도 궁금합니다.\n\n\n" +
            "그리고 계정을 지우면 노트가 언제까지 남는지 알려 주세요.\n\n---\n화면: /w/0KXH3M7QW2B9C/notes/0KXJ5R2TN8D4F\n" +
            "환경: Chrome 141 / macOS"

        /** 문의 답변 미리보기의 답변 예시(약 1,800자). 번호 제목·빈 줄(연속 빈 줄 포함)·「- 」 목록·주소·`<`·`&` 가 어떻게 보이는지 눈으로 확인하는 자리다 */
        val INQUIRY_ANSWER = """
            안녕하세요, HeyMoa 입니다. 보내 주신 문의에 답변드립니다(미리보기용 예시 답변).



            1. 녹음과 전사

            이 문단은 미리보기용 예시 문장입니다. 실제 메일에는 운영자가 쓴 답변 원문이 그대로 들어가며, 줄바꿈과 빈 줄도 원문 그대로 유지됩니다. 이 문단은 미리보기용 예시 문장입니다. 실제 메일에는 운영자가 쓴 답변 원문이 그대로 들어가며, 줄바꿈과 빈 줄도 원문 그대로 유지됩니다. 이 문단은 미리보기용 예시 문장입니다. 실제 메일에는 운영자가 쓴 답변 원문이 그대로 들어가며, 줄바꿈과 빈 줄도 원문 그대로 유지됩니다.

            - 첫째 항목: <꺾쇠> & 앰퍼샌드가 글자 그대로 보입니다.
            - 둘째 항목: 목록 앞의 「- 」는 원문 그대로 둡니다.
            - 자세한 내용은 https://heymoa.app/privacy 를 참고해 주세요.

            2. 회의록 공유

            이 문단은 미리보기용 예시 문장입니다. 실제 메일에는 운영자가 쓴 답변 원문이 그대로 들어가며, 줄바꿈과 빈 줄도 원문 그대로 유지됩니다. 이 문단은 미리보기용 예시 문장입니다. 실제 메일에는 운영자가 쓴 답변 원문이 그대로 들어가며, 줄바꿈과 빈 줄도 원문 그대로 유지됩니다. 이 문단은 미리보기용 예시 문장입니다. 실제 메일에는 운영자가 쓴 답변 원문이 그대로 들어가며, 줄바꿈과 빈 줄도 원문 그대로 유지됩니다.

            - 첫째 항목: <꺾쇠> & 앰퍼샌드가 글자 그대로 보입니다.
            - 둘째 항목: 목록 앞의 「- 」는 원문 그대로 둡니다.
            - 자세한 내용은 https://heymoa.app/privacy 를 참고해 주세요.

            3. 계정과 보관 기간

            이 문단은 미리보기용 예시 문장입니다. 실제 메일에는 운영자가 쓴 답변 원문이 그대로 들어가며, 줄바꿈과 빈 줄도 원문 그대로 유지됩니다. 이 문단은 미리보기용 예시 문장입니다. 실제 메일에는 운영자가 쓴 답변 원문이 그대로 들어가며, 줄바꿈과 빈 줄도 원문 그대로 유지됩니다. 이 문단은 미리보기용 예시 문장입니다. 실제 메일에는 운영자가 쓴 답변 원문이 그대로 들어가며, 줄바꿈과 빈 줄도 원문 그대로 유지됩니다.

            - 첫째 항목: <꺾쇠> & 앰퍼샌드가 글자 그대로 보입니다.
            - 둘째 항목: 목록 앞의 「- 」는 원문 그대로 둡니다.
            - 자세한 내용은 https://heymoa.app/privacy 를 참고해 주세요.

            4. 알림과 메일

            이 문단은 미리보기용 예시 문장입니다. 실제 메일에는 운영자가 쓴 답변 원문이 그대로 들어가며, 줄바꿈과 빈 줄도 원문 그대로 유지됩니다. 이 문단은 미리보기용 예시 문장입니다. 실제 메일에는 운영자가 쓴 답변 원문이 그대로 들어가며, 줄바꿈과 빈 줄도 원문 그대로 유지됩니다. 이 문단은 미리보기용 예시 문장입니다. 실제 메일에는 운영자가 쓴 답변 원문이 그대로 들어가며, 줄바꿈과 빈 줄도 원문 그대로 유지됩니다.

            - 첫째 항목: <꺾쇠> & 앰퍼샌드가 글자 그대로 보입니다.
            - 둘째 항목: 목록 앞의 「- 」는 원문 그대로 둡니다.
            - 자세한 내용은 https://heymoa.app/privacy 를 참고해 주세요.

            아주 긴 주소도 상자 밖으로 밀려나지 않아야 합니다: https://heymoa.app/inquiries/0KXK7P3QW9B2C?utm_source=mail&utm_medium=email&utm_campaign=inquiry_answered_preview_long_parameter_value.

            감사합니다.
            HeyMoa 드림
        """.trimIndent()
    }
}
