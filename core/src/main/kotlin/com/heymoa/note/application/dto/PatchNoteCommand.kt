package com.heymoa.note.application.dto

import com.heymoa.shared.application.FieldPatch

/** 에이전트의 노트 수정입니다. 판 없이 승인 카드가 바꾼 제목과 카드에 보인 바뀌기 전 제목이 옵니다. */
data class PatchNoteCommand(val userId: String, val noteId: String, val title: FieldPatch<String>)
