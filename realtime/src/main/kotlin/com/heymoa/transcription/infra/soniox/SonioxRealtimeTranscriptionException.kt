package com.heymoa.transcription.infra.soniox

sealed class SonioxRealtimeTranscriptionException(message: String, cause: Throwable? = null) :
    RuntimeException(message, cause) {
    class Connection(message: String, cause: Throwable? = null) : SonioxRealtimeTranscriptionException(message, cause)

    class Protocol(message: String, cause: Throwable? = null) : SonioxRealtimeTranscriptionException(message, cause)
}
