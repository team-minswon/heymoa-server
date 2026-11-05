package com.heymoa.note.application

import com.heymoa.notification.application.dto.UnsubscribeLinks
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind
import java.time.Instant

/**
 * 중지 회의 리마인더 한 통(PRO-67 I17). 본문은 기존 회의의 중지 상태 통지뿐이다 — 재방문 권유·효익 문구를 싣지 않는다.
 * [autoEndAt] 은 예고한 회의에만 있고, 보내는 시점에 확정한 최종 기한이다(그 뒤로는 뒤로만 움직인다).
 */
data class PausedMeetingReminderEmail(
    val followupId: String,
    override val to: String,
    val workspaceName: String,
    val noteTitle: String,
    val pausedAt: Instant,
    /** 중지한 날부터 센 실제 일수(KST 날짜 차이, 최소 1). 켜는 날 이미 늦은 회의는 「2일째」처럼 나간다. */
    val idleDays: Int,
    val autoEndAt: Instant?,
    val noteUrl: String,
    val unsubscribe: UnsubscribeLinks,
    /** 푸터의 알림 설정 링크(UTM 포함, 노트 id·이메일 없음) */
    val settingsUrl: String,
    override val language: Language = Language.KO,
) : EmailMessage {
    override val kind get() = MailKind.PAUSED_MEETING_REMINDER
    override val referenceId get() = followupId
    override val fromName get() = FROM_NAME
    override val headers get() = unsubscribe.headers
}

/** 자동 종료 안내 한 통(PRO-67 I30). 리마인더와 같은 수신자·설정 항목·하루 상한 묶음이다. */
data class MeetingAutoEndNoticeEmail(
    val followupId: String,
    override val to: String,
    val workspaceName: String,
    val noteTitle: String,
    val pausedAt: Instant,
    val endedAt: Instant,
    /** 자동 종료 기한의 영업일 수(설정값). 「마지막 중지 후 N영업일이 지나」 */
    val businessDays: Int,
    val noteUrl: String,
    val unsubscribe: UnsubscribeLinks,
    /** 푸터의 알림 설정 링크(UTM 포함, 노트 id·이메일 없음) */
    val settingsUrl: String,
    override val language: Language = Language.KO,
) : EmailMessage {
    override val kind get() = MailKind.MEETING_AUTO_END_NOTICE
    override val referenceId get() = followupId
    override val fromName get() = FROM_NAME
    override val headers get() = unsubscribe.headers
}

/** 시스템 알림의 발신 표시 이름. 주소는 늘 `no-reply@` 이고 회신을 받지 않는다. */
private const val FROM_NAME = "HeyMoa"
