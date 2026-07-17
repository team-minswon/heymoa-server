package com.heymoa.transcription.infra.elevenlabs

sealed interface ElevenLabsRealtimeTranscriptionEvent {
    data class SessionStarted(val sessionId: String) : ElevenLabsRealtimeTranscriptionEvent

    data class Partial(val text: String) : ElevenLabsRealtimeTranscriptionEvent

    data class Committed(val text: String) : ElevenLabsRealtimeTranscriptionEvent

    data class CommittedWithTimestamps(val text: String) : ElevenLabsRealtimeTranscriptionEvent

    data class Error(val code: String, val message: String) : ElevenLabsRealtimeTranscriptionEvent

    data class Closed(val statusCode: Int, val reason: String) : ElevenLabsRealtimeTranscriptionEvent
}
