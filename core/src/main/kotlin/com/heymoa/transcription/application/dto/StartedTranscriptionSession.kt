package com.heymoa.transcription.application.dto

/**
 * [created] 가 false 면 같은 사용자가 이미 연 세션을 돌려준 것이다.
 * [firstRecording] 은 이 호출이 사용자의 첫 녹음 세션을 만든 경우에만 true 다(APP-1249).
 */
data class StartedTranscriptionSession(
    val session: TranscriptionSessionResult,
    val created: Boolean,
    val firstRecording: Boolean = false,
)
