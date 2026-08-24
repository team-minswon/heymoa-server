package com.heymoa.note.presentation.ws.dto

import com.heymoa.contextclassification.presentation.api.dto.ContextCandidateRevisionResponse
import com.heymoa.contextclassification.presentation.api.dto.ContextClassificationAppliedRangeResponse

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

    data class ChatToken(override val type: String = "chat.token", val delta: String) : NoteTopicMessage

    data class ChatMessageEnd(
        override val type: String = "chat.message_end",
        val messageId: String,
        val content: String,
    ) : NoteTopicMessage

    data class ChatLock(
        override val type: String = "chat.lock",
        val chatId: String,
        val locked: Boolean,
        val lockedByUserId: String?,
    ) : NoteTopicMessage

    data class ContextCandidateChanged(
        override val type: String = "context.candidate.changed",
        val eventId: String,
        val changeOrdinal: Int,
        val occurredAt: String,
        val candidate: ContextCandidateRevisionResponse,
    ) : NoteTopicMessage

    data class ContextClassificationBatchApplied(
        override val type: String = "context.classification.batch.applied",
        val eventId: String,
        val occurredAt: String,
        val range: ContextClassificationAppliedRangeResponse,
    ) : NoteTopicMessage
}
