package com.heymoa.transcription.application.dto

/** [created] 가 false 면 같은 사용자가 이미 연 세션을 돌려준 것이다. */
data class StartedTranscriptionSession(val session: TranscriptionSessionResult, val created: Boolean)
