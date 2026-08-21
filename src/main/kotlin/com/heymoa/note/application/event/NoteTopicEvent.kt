package com.heymoa.note.application.event

interface NoteTopicEvent {
    val noteId: String
}

data class NoteMeetingStartedEvent(override val noteId: String) : NoteTopicEvent

data class NoteMeetingEndedEvent(override val noteId: String) : NoteTopicEvent

data class NoteRecordingStartedEvent(override val noteId: String, val transcriptionSessionId: String) : NoteTopicEvent

data class NoteRecordingStoppedEvent(override val noteId: String, val transcriptionSessionId: String) : NoteTopicEvent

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
