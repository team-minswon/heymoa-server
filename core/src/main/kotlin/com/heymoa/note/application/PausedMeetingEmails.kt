package com.heymoa.note.application

import com.heymoa.notification.application.dto.UnsubscribeLinks
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind
import java.time.Instant

data class PausedMeetingReminderEmail(
    val followupId: String,
    override val to: String,
    val workspaceName: String,
    val noteTitle: String,
    val pausedAt: Instant,
    val idleDays: Int,
    val autoEndAt: Instant?,
    val noteUrl: String,
    val unsubscribe: UnsubscribeLinks,
    val settingsUrl: String,
    override val language: Language = Language.KO,
) : EmailMessage {
    override val kind get() = MailKind.PAUSED_MEETING_REMINDER
    override val referenceId get() = followupId
    override val fromName get() = FROM_NAME
    override val headers get() = unsubscribe.headers
}

data class MeetingAutoEndNoticeEmail(
    val followupId: String,
    override val to: String,
    val workspaceName: String,
    val noteTitle: String,
    val pausedAt: Instant,
    val endedAt: Instant,
    val businessDays: Int,
    val noteUrl: String,
    val unsubscribe: UnsubscribeLinks,
    val settingsUrl: String,
    override val language: Language = Language.KO,
) : EmailMessage {
    override val kind get() = MailKind.MEETING_AUTO_END_NOTICE
    override val referenceId get() = followupId
    override val fromName get() = FROM_NAME
    override val headers get() = unsubscribe.headers
}

private const val FROM_NAME = "HeyMoa"
