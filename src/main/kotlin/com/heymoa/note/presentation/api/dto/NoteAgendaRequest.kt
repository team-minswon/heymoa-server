package com.heymoa.note.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.heymoa.note.domain.NoteAgenda
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

data class NoteAgendaRequest(@field:NotBlank @field:Size(max = NoteAgenda.MAX_CONTENT_LENGTH) val content: String) {
    /** `@NotBlank` 는 `trim()` 기준이라 전각 공백처럼 유니코드 공백만 있는 내용을 통과시킵니다. */
    @JsonIgnore
    @AssertTrue(message = "안건 내용은 비울 수 없습니다.")
    fun isContentPresent() = content.isNotBlank()
}
