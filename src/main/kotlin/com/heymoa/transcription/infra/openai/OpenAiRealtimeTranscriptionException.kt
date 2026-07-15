package com.heymoa.transcription.infra.openai

sealed class OpenAiRealtimeTranscriptionException(message: String, cause: Throwable? = null) :
    RuntimeException(message, cause) {
    class Connection(message: String, cause: Throwable? = null) :
        OpenAiRealtimeTranscriptionException(message, cause)

    class Protocol(message: String, cause: Throwable? = null) :
        OpenAiRealtimeTranscriptionException(message, cause)
}
