package com.heymoa.note.infra.email

import com.heymoa.note.application.MeetingAutoEndNoticeEmail
import com.heymoa.note.application.PausedMeetingReminderEmail
import com.heymoa.shared.application.email.EmailContent
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.application.email.RenderedEmail
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.domain.SERVICE_ZONE
import com.heymoa.shared.domain.singleLine
import com.heymoa.shared.infra.email.MailFooter
import com.heymoa.shared.infra.email.MailLayout
import org.springframework.stereotype.Component
import org.thymeleaf.spring6.SpringTemplateEngine
import java.time.Instant
import java.time.format.TextStyle
import java.util.Locale

/**
 * 중지 회의 리마인더(PRO-67 I17)의 제목·본문. 공통 틀 위에 그리고 선택 메일 푸터(종류 설명·회신 안내·알림 설정·수신거부)를 단다.
 * 문구는 docs PRO-67 합의안 그대로다(2026-10-22 축소: 본문 문장 없이 큰 제목·예정 줄·정보 표·버튼). 재방문 권유·효익 문구는 없다.
 * 회의 제목·워크스페이스 이름은 사용자 입력이라 HTML 은 `th:text` 가 이스케이프하고, 제목줄·평문은 [singleLine] 으로 한 줄로 접는다.
 */
@Component
class PausedMeetingReminderEmailContent(private val templateEngine: SpringTemplateEngine) : EmailContent {
    override val kind = MailKind.PAUSED_MEETING_REMINDER

    override fun render(email: EmailMessage): RenderedEmail {
        check(email is PausedMeetingReminderEmail) { "중지 회의 리마인더가 아닙니다: ${email.kind}" }
        return RenderedEmail(subject(email), html(email), text(email))
    }

    fun subject(email: PausedMeetingReminderEmail) =
        "${MailLayout.SUBJECT_PREFIX}\"${singleLine(email.noteTitle)}\" 회의가 아직 종료되지 않았습니다"

    fun html(email: PausedMeetingReminderEmail): String {
        val context = MailLayout.context(preheader(email), ACTION_LABEL, email.noteUrl, footer(email)).apply {
            setVariable("heading", heading(email))
            setVariable("autoEndAt", email.autoEndAt?.let(PausedMeetingMailText::at))
            setVariable("workspaceName", email.workspaceName)
            setVariable("noteTitle", email.noteTitle)
            setVariable("pausedAt", PausedMeetingMailText.at(email.pausedAt))
        }
        return templateEngine.process(TEMPLATE, context).trim()
    }

    fun text(email: PausedMeetingReminderEmail): String = listOfNotNull(
        heading(email),
        email.autoEndAt?.let { "\n${autoEndLine(it)}" },
        "",
        "워크스페이스: ${singleLine(email.workspaceName)}",
        "회의: ${singleLine(email.noteTitle)}",
        "중지한 시각: ${PausedMeetingMailText.at(email.pausedAt)}",
        "",
        "$ACTION_LABEL: ${email.noteUrl}",
    ).joinToString("\n") + "\n\n" + MailLayout.textFooter(footer(email))

    /** 받은편지함 미리보기. 예고한 회의는 예정 줄을 먼저 쓴다. */
    fun preheader(email: PausedMeetingReminderEmail): String {
        val since = "${PausedMeetingMailText.at(email.pausedAt)}부터 중지 상태입니다"
        return email.autoEndAt?.let { "${autoEndLine(it)} $since." } ?: "$since(${email.idleDays}일째)."
    }

    private fun heading(email: PausedMeetingReminderEmail) = "회의가 ${email.idleDays}일째 중지 상태입니다"

    private fun autoEndLine(at: Instant) = "계속 중지 상태라면 ${PausedMeetingMailText.at(at)} 이후 자동 종료될 예정입니다."

    private fun footer(email: PausedMeetingReminderEmail) =
        MailFooter.Optional(email.unsubscribe.pageUrl, email.settingsUrl, PausedMeetingMailText.KIND_NOTICE)

    companion object {
        const val TEMPLATE = "email/paused-meeting-reminder"
        const val ACTION_LABEL = "회의 열기"
    }
}

/** 자동 종료 안내(PRO-67 I30)의 제목·본문. 리마인더와 같은 틀·푸터다. 취소·되돌리기 링크는 두지 않는다. */
@Component
class MeetingAutoEndNoticeEmailContent(private val templateEngine: SpringTemplateEngine) : EmailContent {
    override val kind = MailKind.MEETING_AUTO_END_NOTICE

    override fun render(email: EmailMessage): RenderedEmail {
        check(email is MeetingAutoEndNoticeEmail) { "자동 종료 안내가 아닙니다: ${email.kind}" }
        return RenderedEmail(subject(email), html(email), text(email))
    }

    fun subject(email: MeetingAutoEndNoticeEmail) =
        "${MailLayout.SUBJECT_PREFIX}\"${singleLine(email.noteTitle)}\" 회의를 자동으로 종료했습니다"

    fun html(email: MeetingAutoEndNoticeEmail): String {
        val context = MailLayout.context(
            preheader(email),
            PausedMeetingReminderEmailContent.ACTION_LABEL,
            email.noteUrl,
            footer(email),
            AFTER_ACTION,
        ).apply {
            // 공통 틀(layout)의 본문 자리 이름이 `body` 라 겹치면 틀이 문장을 본문 조각으로 갈아 끼운다
            setVariable("summary", body(email))
            setVariable("workspaceName", email.workspaceName)
            setVariable("noteTitle", email.noteTitle)
            setVariable("pausedAt", PausedMeetingMailText.at(email.pausedAt))
            setVariable("endedAt", PausedMeetingMailText.at(email.endedAt))
        }
        return templateEngine.process(TEMPLATE, context).trim()
    }

    fun text(email: MeetingAutoEndNoticeEmail): String = listOf(
        HEADING,
        "",
        body(email),
        "",
        "워크스페이스: ${singleLine(email.workspaceName)}",
        "회의: ${singleLine(email.noteTitle)}",
        "중지한 시각: ${PausedMeetingMailText.at(email.pausedAt)}",
        "종료한 시각: ${PausedMeetingMailText.at(email.endedAt)}",
        "",
        "${PausedMeetingReminderEmailContent.ACTION_LABEL}: ${email.noteUrl}",
        AFTER_ACTION,
    ).joinToString("\n") + "\n\n" + MailLayout.textFooter(footer(email))

    fun preheader(email: MeetingAutoEndNoticeEmail) = "마지막 중지 후 ${email.businessDays}영업일이 지나 회의를 자동으로 종료하고 분석을 시작했습니다."

    private fun body(email: MeetingAutoEndNoticeEmail) =
        "마지막 중지 후 ${email.businessDays}영업일이 지나 아래 회의를 자동으로 종료하고 분석을 시작했습니다."

    private fun footer(email: MeetingAutoEndNoticeEmail) =
        MailFooter.Optional(email.unsubscribe.pageUrl, email.settingsUrl, PausedMeetingMailText.KIND_NOTICE)

    companion object {
        const val TEMPLATE = "email/meeting-auto-end-notice"
        const val HEADING = "회의를 자동으로 종료했습니다"
        const val AFTER_ACTION = "종료된 회의에는 이어서 녹음할 수 없습니다."
    }
}

/** 두 메일이 함께 쓰는 문구. */
object PausedMeetingMailText {
    /** 선택 메일 푸터의 종류 설명. 리마인더와 안내가 한 설정 항목이라 같은 문장이다. */
    const val KIND_NOTICE = "중지된 회의를 알려 드리는 HeyMoa 메일입니다."

    /** `10월 23일(금) 오후 4시 20분`(KST). 정각이면 분을 생략한다. 날짜를 사람이 세지 않게 요일까지 적는다. */
    fun at(instant: Instant): String {
        val at = instant.atZone(SERVICE_ZONE)
        val meridiem = if (at.hour < 12) "오전" else "오후"
        // 12시간제에서 자정과 정오는 둘 다 12다
        val hour = if (at.hour % 12 == 0) 12 else at.hour % 12
        val minute = if (at.minute == 0) "" else " ${at.minute}분"
        val day = at.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.KOREAN)
        return "${at.monthValue}월 ${at.dayOfMonth}일($day) $meridiem ${hour}시$minute"
    }
}
