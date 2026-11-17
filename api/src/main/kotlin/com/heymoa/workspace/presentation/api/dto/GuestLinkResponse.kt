package com.heymoa.workspace.presentation.api.dto

import com.heymoa.workspace.application.dto.GuestLinkResult

data class GuestLinkResponse(
    /** 정확한 전체 개수입니다. 목록이 잘려도 이 값은 안 잘립니다. */
    val changedNoteCount: Long,
    /** 최대 100건입니다. 개수와 길이가 다르면 잘린 것입니다. */
    val changedNotes: List<GuestLinkNoteResponse>,
) {
    data class GuestLinkNoteResponse(val noteId: String, val title: String)

    companion object {
        fun from(result: GuestLinkResult) = GuestLinkResponse(
            changedNoteCount = result.changedNoteCount,
            changedNotes = result.changedNotes.map { GuestLinkNoteResponse(it.noteId, it.title) },
        )
    }
}
