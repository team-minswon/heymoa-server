package com.heymoa.note.presentation.api.dto

import com.heymoa.common.presentation.api.validation.NormalizedNotBlank
import com.heymoa.note.domain.NoteAgenda
import jakarta.validation.constraints.Size

/**
 * **안건은 저장 전에 정규화하지 않습니다.** 이름·제목과 달리 받은 값이 그대로
 * `VARCHAR(MAX_CONTENT_LENGTH)` 에 들어가므로 길이는 **원문 기준**(`@Size`)으로 막습니다.
 * `@TrimmedSize` 로 재면 공백 하나 붙은 상한값이 DTO 를 통과해 DB 에서 터지고, 그건 400 이
 * 아니라 500 입니다.
 *
 * 비어 있는지는 [NormalizedNotBlank] 가 봅니다. 도메인의 `isNotBlank()` 보다 조금 엄격해서
 * 제어문자만 있는 내용도 막는데, 그건 저장할 가치가 없는 값이라 그대로 둡니다.
 */
data class NoteAgendaRequest(
    @field:NormalizedNotBlank
    @field:Size(max = NoteAgenda.MAX_CONTENT_LENGTH)
    val content: String,
)
