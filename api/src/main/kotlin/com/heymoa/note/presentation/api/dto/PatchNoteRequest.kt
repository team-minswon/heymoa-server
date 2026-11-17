package com.heymoa.note.presentation.api.dto

import com.heymoa.common.presentation.api.validation.NormalizedNotBlank
import com.heymoa.common.presentation.api.validation.TrimmedSize
import com.heymoa.note.domain.Note
import jakarta.validation.Valid

/** `before` 는 승인 카드에 보인 바뀌기 전 제목입니다(판 대신 씁니다). */
data class PatchNoteRequest(@field:Valid val title: Title) {
    data class Title(
        @field:NormalizedNotBlank
        @field:TrimmedSize(max = Note.MAX_TITLE_LENGTH)
        val value: String,
        val before: String,
    )
}
