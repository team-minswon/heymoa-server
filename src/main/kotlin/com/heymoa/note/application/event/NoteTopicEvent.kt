package com.heymoa.note.application.event

interface NoteTopicEvent {
    val noteId: String
}

data class NoteMeetingStartedEvent(override val noteId: String) : NoteTopicEvent

data class NoteMeetingEndedEvent(override val noteId: String) : NoteTopicEvent

data class NoteRecordingStartedEvent(override val noteId: String, val transcriptionSessionId: String) : NoteTopicEvent

data class NoteRecordingStoppedEvent(override val noteId: String, val transcriptionSessionId: String) : NoteTopicEvent

data class NoteTranscriptPartialEvent(
    override val noteId: String,
    val transcriptionSessionId: String,
    val utteranceId: String,
    val text: String,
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
