package com.heymoa.transcription.presentation.ws.dto

import com.fasterxml.jackson.annotation.JsonInclude
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent

/**
 * 이벤트마다 **자기 필드만** 싣는다.
 *
 * 예전에는 모든 필드를 가진 평평한 클래스 하나에 `@JsonInclude(NON_NULL)` 을 걸어 안 쓰는 것을
 * 지웠다. 그 방식으로는 **값이 `null` 인 것과 그 이벤트에 없는 것을 구분할 수 없다** —
 * `final` 의 `speakerLabel` 은 화자가 아직 없다는 뜻으로 `null` 이 **나가야** 하는데
 * 같은 규칙에 걸려 사라진다. web 은 `z.strictObject` 로 받아서 없으면 거절한다.
 */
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
        /** 까닭이 없는 오류에는 키가 없다(null 과 다르다). */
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
