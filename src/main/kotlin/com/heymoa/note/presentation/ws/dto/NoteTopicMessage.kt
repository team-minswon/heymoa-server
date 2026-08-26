package com.heymoa.note.presentation.ws.dto

sealed interface NoteTopicMessage {
    val type: String

    data class TranscriptPartial(
        override val type: String = "transcript.partial",
        val transcriptionSessionId: String,
        val utteranceId: String,
        val confirmedText: String,
        val pendingText: String,
    ) : NoteTopicMessage

    data class TranscriptFinal(
        override val type: String = "transcript.final",
        val transcriptionSessionId: String,
        val segmentId: String,
        val utteranceId: String,
        val sequence: Long,
        val text: String,
        val startedAtMs: Long,
        val endedAtMs: Long,
    ) : NoteTopicMessage

    data class MeetingStarted(override val type: String = "meeting.started") : NoteTopicMessage

    data class MeetingEnded(override val type: String = "meeting.ended") : NoteTopicMessage

    data class RecordingStarted(override val type: String = "recording.started", val transcriptionSessionId: String) :
        NoteTopicMessage

    data class RecordingStopped(override val type: String = "recording.stopped", val transcriptionSessionId: String) :
        NoteTopicMessage
}
