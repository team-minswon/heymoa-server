package com.heymoa.note.application.dto

import com.heymoa.shared.application.FieldPatch

/** 에이전트의 안건 수정입니다. 판 없이 승인 카드가 바꾼 내용과 카드에 보인 바뀌기 전 내용이 옵니다. */
data class PatchNoteAgendaCommand(
    val userId: String,
    val noteId: String,
    val agendaId: String,
    val content: FieldPatch<String>,
)
