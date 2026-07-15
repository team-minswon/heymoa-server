package com.heymoa.transcription.infra.openai

sealed interface OpenAiRealtimeTranscriptionEvent {
    data object SessionCreated : OpenAiRealtimeTranscriptionEvent

    data object SessionUpdated : OpenAiRealtimeTranscriptionEvent

    data class AudioCommitted(val itemId: String) : OpenAiRealtimeTranscriptionEvent

    data class Delta(val itemId: String, val delta: String) : OpenAiRealtimeTranscriptionEvent

    data class Completed(val itemId: String, val transcript: String) : OpenAiRealtimeTranscriptionEvent

    data class Failed(val itemId: String?, val eventId: String?, val code: String?, val message: String) :
        OpenAiRealtimeTranscriptionEvent

    data class Error(val eventId: String?, val code: String?, val message: String) : OpenAiRealtimeTranscriptionEvent

    data class Closed(val statusCode: Int, val reason: String) : OpenAiRealtimeTranscriptionEvent
}
