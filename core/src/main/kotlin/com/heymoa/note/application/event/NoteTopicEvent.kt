package com.heymoa.note.application.event

import com.heymoa.note.domain.MeetingStatus
import com.heymoa.shared.application.event.NoteTopicEvent
import java.time.Instant

/**
 * 회의 생애 이벤트가 **바뀐 상태를 같이 싣는다.**
 *
 * 전에는 「무언가 바뀌었다」만 말해서, 노트를 연 멤버 전원이 그 신호를 REST 왕복으로
 * 번역했다 — 한 사람이 녹음을 멈출 때마다 조회가 사람 수만큼 나갔다.
 *
 * **조립은 발행 지점에서 한다.** 커밋 후 매퍼에서 조회하면 `open-in-view: false` 라
 * 호출마다 임시 커넥션을 잡는다 — 전사 핫패스에 커넥션 획득을 얹는 짓이다. 발행 지점은
 * 이미 노트와 세션을 손에 쥐고 있다.
 */
interface NoteMeetingStateEvent : NoteTopicEvent {
    val meetingStatus: MeetingStatus
    val meetingStartedAt: Instant?

    /** 끝난 세션들의 길이 합 + 지금 열린 세션의 길이. 화면의 녹음 시계가 이 값 위에 선다. */
    val recordedDurationMs: Long

    /** 지금 ACTIVE 인 세션의 시작 시각. 없으면 null — 화면은 그때 시계를 멈춘다. */
    val activeSessionStartedAt: Instant?
}

data class NoteMeetingStartedEvent(
    override val noteId: String,
    override val meetingStatus: MeetingStatus = MeetingStatus.IN_PROGRESS,
    override val meetingStartedAt: Instant? = null,
    override val recordedDurationMs: Long = 0,
    override val activeSessionStartedAt: Instant? = null,
) : NoteMeetingStateEvent

data class NoteMeetingEndedEvent(
    override val noteId: String,
    override val meetingStatus: MeetingStatus = MeetingStatus.ENDED,
    override val meetingStartedAt: Instant? = null,
    override val recordedDurationMs: Long = 0,
    override val activeSessionStartedAt: Instant? = null,
) : NoteMeetingStateEvent

data class NoteRecordingStartedEvent(
    override val noteId: String,
    val transcriptionSessionId: String,
    override val meetingStatus: MeetingStatus = MeetingStatus.IN_PROGRESS,
    override val meetingStartedAt: Instant? = null,
    override val recordedDurationMs: Long = 0,
    override val activeSessionStartedAt: Instant? = null,
) : NoteMeetingStateEvent

data class NoteRecordingStoppedEvent(
    override val noteId: String,
    val transcriptionSessionId: String,
    override val meetingStatus: MeetingStatus = MeetingStatus.PAUSED,
    override val meetingStartedAt: Instant? = null,
    override val recordedDurationMs: Long = 0,
    override val activeSessionStartedAt: Instant? = null,
) : NoteMeetingStateEvent

/**
 * 뷰어에게도 **같은 경계를 준다** — 한쪽만 가르면 녹음하는 사람과 보는 사람이 같은 발화를
 * 다른 농도로 읽는다. 두 토막인 근거는 `UtteranceAccumulator.AcceptResult` 에 있다.
 */
data class NoteTranscriptPartialEvent(
    override val noteId: String,
    val transcriptionSessionId: String,
    val utteranceId: String,
    val confirmedText: String,
    val pendingText: String,
) : NoteTopicEvent

data class NoteTranscriptFinalEvent(
    override val noteId: String,
    val transcriptionSessionId: String,
    val segmentId: String,
    val utteranceId: String,
    val sequence: Long,
    val text: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
) : NoteTopicEvent
