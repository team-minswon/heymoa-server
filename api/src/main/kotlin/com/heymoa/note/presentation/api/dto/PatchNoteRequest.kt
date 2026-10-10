package com.heymoa.note.presentation.api.dto

import com.heymoa.common.presentation.api.validation.NormalizedNotBlank
import com.heymoa.common.presentation.api.validation.TrimmedSize
import com.heymoa.note.domain.Note
import jakarta.validation.Valid

/** 에이전트의 노트 수정입니다. 판 대신 승인 카드에 보인 바뀌기 전 제목(`before`)을 함께 보냅니다. 제목 검증은 [NoteRequest] 와 같습니다. */
data class PatchNoteRequest(@field:Valid val title: Title) {
    data class Title(
        @field:NormalizedNotBlank
        @field:TrimmedSize(max = Note.MAX_TITLE_LENGTH)
        val value: String,
        val before: String,
    )
}
