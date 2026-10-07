package com.heymoa.note.presentation.api.dto

import com.heymoa.common.presentation.api.validation.NormalizedNotBlank
import com.heymoa.note.domain.NoteAgenda
import jakarta.validation.Valid
import jakarta.validation.constraints.Size

/**
 * 에이전트의 안건 수정입니다. 판 대신 승인 카드에 보인 바뀌기 전 내용(`before`)을 함께 보냅니다.
 * 내용 검증은 [NoteAgendaRequest] 와 같습니다 — 원문 길이로 막습니다.
 */
data class PatchNoteAgendaRequest(@field:Valid val content: Content) {
    data class Content(
        @field:NormalizedNotBlank
        @field:Size(max = NoteAgenda.MAX_CONTENT_LENGTH)
        val value: String,
        val before: String,
    )
}
