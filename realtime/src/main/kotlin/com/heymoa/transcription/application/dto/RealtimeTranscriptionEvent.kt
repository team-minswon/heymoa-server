package com.heymoa.transcription.application.dto

import com.heymoa.transcription.domain.TranscriptToken

sealed interface RealtimeTranscriptionEvent {
    data class Tokens(val tokens: List<TranscriptToken>) : RealtimeTranscriptionEvent

    data object Finished : RealtimeTranscriptionEvent

    data class Error(val code: String, val message: String, val type: String = "") : RealtimeTranscriptionEvent

    data class Closed(val statusCode: Int, val reason: String) : RealtimeTranscriptionEvent
}
