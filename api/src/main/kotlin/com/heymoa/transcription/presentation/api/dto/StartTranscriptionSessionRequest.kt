package com.heymoa.transcription.presentation.api.dto

import jakarta.validation.constraints.Size

/**
 * 본문은 선택이다. 옛 web 은 본문 없이 부른다.
 *
 * [clientInstanceId] 는 STOMP connect 헤더와 같은 탭 표시다. 세션 열에 그대로 비교하므로 표준 `@Size` 로 막는다.
 */
data class StartTranscriptionSessionRequest(
    @field:Size(max = CLIENT_INSTANCE_ID_MAX_LENGTH)
    val clientInstanceId: String? = null,
) {
    companion object {
        /** `transcription_sessions.owner_client_id` 폭. */
        const val CLIENT_INSTANCE_ID_MAX_LENGTH = 64
    }
}
