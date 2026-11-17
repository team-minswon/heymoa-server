package com.heymoa.transcription.presentation.ws.dto

import com.fasterxml.jackson.annotation.JsonInclude
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent

/** `@JsonInclude(NON_NULL)` 로는 `null` 과 "없음" 을 못 가르므로 이벤트마다 자기 필드만 싣습니다. web 은 `z.strictObject` 로 받습니다. */
sealed interface TranscriptionServerMessage {
    val type: TranscriptionServerMessageType

    data class Connected(val sessionId: String, val epoch: Int, val durableThroughSeq: Int) :
        TranscriptionServerMessage {
        override val type = TranscriptionServerMessageType.CONNECTED
    }

    data class Reattach(val delayMs: Int, val reason: String, val overlap: Boolean = false) :
        TranscriptionServerMessage {
        override val type = TranscriptionServerMessageType.REATTACH
    }

    data class Superseded(val sessionId: String) : TranscriptionServerMessage {
        override val type = TranscriptionServerMessageType.SUPERSEDED
    }

    data class Partial(val utteranceId: String, val confirmedText: String, val pendingText: String) :
        TranscriptionServerMessage {
        override val type = TranscriptionServerMessageType.PARTIAL
    }

    data class Final(
        val segmentId: String,
        val utteranceId: String,
        val sequence: Long,
        val text: String,
        val startedAtMs: Long,
        val endedAtMs: Long,
        val speakerLabel: String?,
    ) : TranscriptionServerMessage {
        override val type = TranscriptionServerMessageType.FINAL
    }

    data class Ack(val throughChunkSeq: Int) : TranscriptionServerMessage {
        override val type = TranscriptionServerMessageType.ACK
    }

    data class CaptureState(val state: String) : TranscriptionServerMessage {
        override val type = TranscriptionServerMessageType.CAPTURE_STATE
    }

    data class Completed(val sessionId: String) : TranscriptionServerMessage {
        override val type = TranscriptionServerMessageType.COMPLETED
    }

    data class Error(
        val code: TranscriptionErrorCode,
        val message: String,
        /** 까닭이 없는 오류에는 키가 없습니다(null 과 다릅니다). */
        @field:JsonInclude(JsonInclude.Include.NON_NULL) val reason: String? = null,
    ) : TranscriptionServerMessage {
        override val type = TranscriptionServerMessageType.ERROR
    }

    companion object {
        fun from(event: TranscriptionStreamEvent): TranscriptionServerMessage = when (event) {
            is TranscriptionStreamEvent.Connected -> Connected(event.sessionId, event.epoch, event.durableThroughSeq)

            is TranscriptionStreamEvent.Reattach -> Reattach(event.delayMs, event.reason, event.overlap)

            is TranscriptionStreamEvent.Superseded -> Superseded(event.sessionId)

            is TranscriptionStreamEvent.Partial -> Partial(
                utteranceId = event.utteranceId,
                confirmedText = event.confirmedText,
                pendingText = event.pendingText,
            )

            is TranscriptionStreamEvent.Final -> Final(
                segmentId = event.segmentId,
                utteranceId = event.utteranceId,
                sequence = event.sequence,
                text = event.text,
                startedAtMs = event.startedAtMs,
                endedAtMs = event.endedAtMs,
                speakerLabel = event.speakerLabel,
            )

            is TranscriptionStreamEvent.Ack -> Ack(event.throughChunkSeq)

            is TranscriptionStreamEvent.CaptureState -> CaptureState(event.state.name)

            is TranscriptionStreamEvent.Completed -> Completed(event.sessionId)

            is TranscriptionStreamEvent.Error -> Error(
                TranscriptionErrorCode.from(event.code),
                event.message,
                event.reason?.name,
            )
        }
    }
}
