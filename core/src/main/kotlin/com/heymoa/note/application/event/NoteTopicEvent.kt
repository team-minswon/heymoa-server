package com.heymoa.note.application.event

import com.heymoa.note.domain.MeetingStatus
import com.heymoa.shared.application.event.NoteTopicEvent
import java.time.Instant

interface NoteMeetingStateEvent : NoteTopicEvent {
    val meetingStatus: MeetingStatus
    val meetingStartedAt: Instant?

    val recordedDurationMs: Long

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
