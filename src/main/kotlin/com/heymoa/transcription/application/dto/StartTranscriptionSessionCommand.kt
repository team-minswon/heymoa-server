package com.heymoa.transcription.application.dto

/** [clientInstanceId] 는 시작을 누른 브라우저 탭. 그 탭이 연 세션이면 리스가 살아 있어도 닫고 새로 연다. */
data class StartTranscriptionSessionCommand(
    val userId: String,
    val noteId: String,
    val clientInstanceId: String? = null,
)
