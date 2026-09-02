package com.heymoa.note.presentation.ws.dto

import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo
import com.heymoa.contextclassification.presentation.api.dto.ContextCandidateRevisionResponse
import com.heymoa.contextclassification.presentation.api.dto.ContextClassificationAppliedRangeResponse

/**
 * 이제 이 타입이 Valkey 채널을 지나므로 **역직렬화도 된다**(APP-533). `EXISTING_PROPERTY` 라
 * 이미 있는 `type` 을 그대로 쓴다 — **브라우저가 받는 JSON 은 한 글자도 안 바뀐다.**
 */
@JsonTypeInfo(
    use = JsonTypeInfo.Id.NAME,
    include = JsonTypeInfo.As.EXISTING_PROPERTY,
    property = "type",
    visible = true,
)
@JsonSubTypes(
    JsonSubTypes.Type(NoteTopicMessage.TranscriptPartial::class, name = "transcript.partial"),
    JsonSubTypes.Type(NoteTopicMessage.TranscriptFinal::class, name = "transcript.final"),
    JsonSubTypes.Type(NoteTopicMessage.MeetingStarted::class, name = "meeting.started"),
    JsonSubTypes.Type(NoteTopicMessage.MeetingEnded::class, name = "meeting.ended"),
    JsonSubTypes.Type(NoteTopicMessage.RecordingStarted::class, name = "recording.started"),
    JsonSubTypes.Type(NoteTopicMessage.RecordingStopped::class, name = "recording.stopped"),
    JsonSubTypes.Type(NoteTopicMessage.ContextCandidateChanged::class, name = "context.candidate.changed"),
    JsonSubTypes.Type(
        NoteTopicMessage.ContextClassificationBatchApplied::class,
        name = "context.classification.batch.applied",
    ),
)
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
