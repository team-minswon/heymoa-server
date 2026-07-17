package com.heymoa.transcription.infra.elevenlabs

sealed class ElevenLabsRealtimeTranscriptionException(message: String, cause: Throwable? = null) :
    RuntimeException(message, cause) {
    class Connection(message: String, cause: Throwable? = null) :
        ElevenLabsRealtimeTranscriptionException(message, cause)

    class Protocol(message: String, cause: Throwable? = null) :
        ElevenLabsRealtimeTranscriptionException(message, cause)
}
