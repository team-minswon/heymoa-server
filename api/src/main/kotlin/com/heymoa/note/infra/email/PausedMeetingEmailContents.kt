package com.heymoa.note.infra.email

import com.heymoa.note.application.MeetingAutoEndNoticeEmail
import com.heymoa.note.application.PausedMeetingReminderEmail
import com.heymoa.shared.application.email.EmailContent
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.application.email.RenderedEmail
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.domain.singleLine
import com.heymoa.shared.infra.email.MailFooter
import com.heymoa.shared.infra.email.MailLayout
import org.springframework.stereotype.Component
import org.thymeleaf.spring6.SpringTemplateEngine
import java.time.Instant

@Component
class PausedMeetingReminderEmailContent(private val templateEngine: SpringTemplateEngine) : EmailContent {
    override val kind = MailKind.PAUSED_MEETING_REMINDER

    override fun render(email: EmailMessage): RenderedEmail {
        check(email is PausedMeetingReminderEmail) { "중지 회의 리마인더가 아닙니다: ${email.kind}" }
        return RenderedEmail(subject(email), html(email), text(email))
    }

    fun subject(email: PausedMeetingReminderEmail) =
        MailLayout.SUBJECT_PREFIX + t(email).reminderSubject(singleLine(email.noteTitle))

    fun html(email: PausedMeetingReminderEmail): String {
        val t = t(email)
        val context =
            MailLayout.context(preheader(email), t.actionLabel, email.noteUrl, footer(email), language = email.language)
                .apply {
                    setVariable("t", t)
                    setVariable("heading", t.reminderHeading(email.idleDays))
                    setVariable("autoEndAt", email.autoEndAt?.let { at(it, email.language) })
                    setVariable("workspaceName", email.workspaceName)
                    setVariable("noteTitle", email.noteTitle)
                    setVariable("pausedAt", at(email.pausedAt, email.language))
                }
        return templateEngine.process(TEMPLATE, context).trim()
    }

    fun text(email: PausedMeetingReminderEmail): String {
        val t = t(email)
        return listOfNotNull(
            t.reminderHeading(email.idleDays),
            email.autoEndAt?.let { "\n${autoEndLine(email, it)}" },
            "",
            "${t.workspaceLabel}: ${singleLine(email.workspaceName)}",
            "${t.meetingLabel}: ${singleLine(email.noteTitle)}",
            "${t.pausedAtLabel}: ${at(email.pausedAt, email.language)}",
            "",
            "${t.actionLabel}: ${email.noteUrl}",
        ).joinToString("\n") + "\n\n" + MailLayout.textFooter(footer(email), email.language)
    }

    fun preheader(email: PausedMeetingReminderEmail): String {
        val t = t(email)
        val since = t.pausedSince(at(email.pausedAt, email.language))
        return email.autoEndAt?.let { "${autoEndLine(email, it)} $since." } ?: "$since${t.idleSuffix(email.idleDays)}."
    }

    private fun autoEndLine(email: PausedMeetingReminderEmail, at: Instant) =
        t(email).let { it.autoEndBefore + at(at, email.language) + it.autoEndAfter }

    private fun footer(email: PausedMeetingReminderEmail) =
        MailFooter.Optional(email.unsubscribe.pageUrl, email.settingsUrl, t(email).kindNotice)

    private fun t(email: PausedMeetingReminderEmail) = PausedMeetingMailText.text(email.language)

    companion object {
        const val TEMPLATE = "email/paused-meeting-reminder"
        const val ACTION_LABEL = "회의 열기"
    }
}

@Component
class MeetingAutoEndNoticeEmailContent(private val templateEngine: SpringTemplateEngine) : EmailContent {
    override val kind = MailKind.MEETING_AUTO_END_NOTICE

    override fun render(email: EmailMessage): RenderedEmail {
        check(email is MeetingAutoEndNoticeEmail) { "자동 종료 안내가 아닙니다: ${email.kind}" }
        return RenderedEmail(subject(email), html(email), text(email))
    }

    fun subject(email: MeetingAutoEndNoticeEmail) =
        MailLayout.SUBJECT_PREFIX + t(email).noticeSubject(singleLine(email.noteTitle))

    fun html(email: MeetingAutoEndNoticeEmail): String {
        val t = t(email)
        val context = MailLayout.context(
            preheader(email),
            t.actionLabel,
            email.noteUrl,
            footer(email),
            t.afterAction,
            email.language,
        ).apply {
            setVariable("t", t)
            // 공통 틀(layout)의 본문 자리 이름이 `body` 라 겹치면 틀이 문장을 본문 조각으로 갈아 끼웁니다
            setVariable("summary", t.noticeBody(email.businessDays))
            setVariable("workspaceName", email.workspaceName)
            setVariable("noteTitle", email.noteTitle)
            setVariable("pausedAt", at(email.pausedAt, email.language))
            setVariable("endedAt", at(email.endedAt, email.language))
        }
        return templateEngine.process(TEMPLATE, context).trim()
    }

    fun text(email: MeetingAutoEndNoticeEmail): String {
        val t = t(email)
        return listOf(
            t.noticeHeading,
            "",
            t.noticeBody(email.businessDays),
            "",
            "${t.workspaceLabel}: ${singleLine(email.workspaceName)}",
            "${t.meetingLabel}: ${singleLine(email.noteTitle)}",
            "${t.pausedAtLabel}: ${at(email.pausedAt, email.language)}",
            "${t.endedAtLabel}: ${at(email.endedAt, email.language)}",
            "",
            "${t.actionLabel}: ${email.noteUrl}",
            t.afterAction,
        ).joinToString("\n") + "\n\n" + MailLayout.textFooter(footer(email), email.language)
    }

    fun preheader(email: MeetingAutoEndNoticeEmail) = t(email).noticePreheader(email.businessDays)

    private fun footer(email: MeetingAutoEndNoticeEmail) =
        MailFooter.Optional(email.unsubscribe.pageUrl, email.settingsUrl, t(email).kindNotice)

    private fun t(email: MeetingAutoEndNoticeEmail) = PausedMeetingMailText.text(email.language)

    companion object {
        const val TEMPLATE = "email/meeting-auto-end-notice"
        const val HEADING = "회의를 자동으로 종료했습니다"
        const val AFTER_ACTION = "종료된 회의에는 이어서 녹음할 수 없습니다."
    }
}

private fun at(instant: Instant, language: Language) = MailLayout.at(instant, language)

object PausedMeetingMailText {
    const val KIND_NOTICE = "일시정지된 회의를 알려 드리는 HeyMoa 메일입니다."

    class Text(
        val kindNotice: String,
        val actionLabel: String,
        val workspaceLabel: String,
        val meetingLabel: String,
        val pausedAtLabel: String,
        val endedAtLabel: String,
        val autoEndBefore: String,
        val autoEndAfter: String,
        val reminderTitle: String,
        val noticeTitle: String,
        val noticeHeading: String,
        val afterAction: String,
        val reminderSubject: (title: String) -> String,
        val reminderHeading: (idleDays: Int) -> String,
        val pausedSince: (at: String) -> String,
        val idleSuffix: (idleDays: Int) -> String,
        val noticeSubject: (title: String) -> String,
        val noticeBody: (businessDays: Int) -> String,
        val noticePreheader: (businessDays: Int) -> String,
    )

    private val KO = Text(
        kindNotice = KIND_NOTICE,
        actionLabel = PausedMeetingReminderEmailContent.ACTION_LABEL,
        workspaceLabel = "워크스페이스",
        meetingLabel = "회의",
        pausedAtLabel = "일시정지한 시각",
        endedAtLabel = "종료한 시각",
        autoEndBefore = "계속 일시정지 상태라면 ",
        autoEndAfter = " 이후 자동 종료될 예정입니다.",
        reminderTitle = "HeyMoa 일시정지된 회의",
        noticeTitle = "HeyMoa 회의 자동 종료",
        noticeHeading = MeetingAutoEndNoticeEmailContent.HEADING,
        afterAction = MeetingAutoEndNoticeEmailContent.AFTER_ACTION,
        reminderSubject = { "\"$it\" 회의가 아직 종료되지 않았습니다" },
        reminderHeading = { "회의가 ${it}일째 일시정지 상태입니다" },
        pausedSince = { "${it}부터 일시정지 상태입니다" },
        idleSuffix = { "(${it}일째)" },
        noticeSubject = { "\"$it\" 회의를 자동으로 종료했습니다" },
        noticeBody = { "마지막 일시정지 후 ${it}영업일이 지나 아래 회의를 자동으로 종료하고 분석을 시작했습니다." },
        noticePreheader = { "마지막 일시정지 후 ${it}영업일이 지나 회의를 자동으로 종료하고 분석을 시작했습니다." },
    )

    private val EN = Text(
        kindNotice = "HeyMoa sends this email about paused meetings.",
        actionLabel = "Open meeting",
        workspaceLabel = "Workspace",
        meetingLabel = "Meeting",
        pausedAtLabel = "Paused at",
        endedAtLabel = "Ended at",
        autoEndBefore = "If it stays paused, it will end automatically after ",
        autoEndAfter = ".",
        reminderTitle = "HeyMoa paused meeting",
        noticeTitle = "HeyMoa meeting ended automatically",
        noticeHeading = "We ended your meeting automatically",
        afterAction = "You can't resume recording in an ended meeting.",
        reminderSubject = { "\"$it\" hasn't ended yet" },
        reminderHeading = {
            if (it ==
                1
            ) {
                "Your meeting has been paused for 1 day"
            } else {
                "Your meeting has been paused for $it days"
            }
        },
        pausedSince = { "Paused since $it" },
        idleSuffix = { if (it == 1) " (1 day)" else " ($it days)" },
        noticeSubject = { "We ended \"$it\" automatically" },
        noticeBody = { "The meeting below was paused for ${days(it)}, so we ended it and started the analysis." },
        noticePreheader = { "Your meeting was paused for ${days(it)}, so we ended it and started the analysis." },
    )

    private fun days(n: Int) = if (n == 1) "1 business day" else "$n business days"

    fun text(language: Language): Text = when (language) {
        Language.KO -> KO
        Language.EN -> EN
    }

    fun at(instant: Instant): String = MailLayout.at(instant)
}
