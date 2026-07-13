package com.heymoa.note.presentation.api.dto

import com.heymoa.note.domain.Note
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

@Schema(description = "노트 생성 또는 제목 변경 요청")
data class NoteRequest(
    @field:NotBlank
    @field:Size(max = Note.MAX_TITLE_LENGTH)
    @field:Schema(description = "노트 제목", example = "주간 회의")
    val title: String,
)
