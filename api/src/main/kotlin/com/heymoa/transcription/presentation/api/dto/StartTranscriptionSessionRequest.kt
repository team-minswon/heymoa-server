package com.heymoa.transcription.presentation.api.dto

import jakarta.validation.constraints.Size

/** 본문은 선택입니다. [clientInstanceId] 는 STOMP connect 헤더와 같은 탭 표시입니다. */
data class StartTranscriptionSessionRequest(
    @field:Size(max = CLIENT_INSTANCE_ID_MAX_LENGTH)
    val clientInstanceId: String? = null,
) {
    companion object {
        const val CLIENT_INSTANCE_ID_MAX_LENGTH = 64
    }
}
