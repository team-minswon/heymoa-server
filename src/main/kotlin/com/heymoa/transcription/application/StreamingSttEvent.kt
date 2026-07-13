package com.heymoa.transcription.application

sealed interface StreamingSttEvent {
    data class Partial(val segmentKey: String, val text: String) : StreamingSttEvent

    data class Final(
        val segmentKey: String,
        val text: String,
        val startedAtMs: Long? = null,
        val endedAtMs: Long? = null,
    ) : StreamingSttEvent

    data class Failure(val reason: String, val retryable: Boolean) : StreamingSttEvent
}
