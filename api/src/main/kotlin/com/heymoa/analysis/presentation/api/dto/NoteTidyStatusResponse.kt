package com.heymoa.analysis.presentation.api.dto

import com.heymoa.analysis.application.dto.NoteTidyStatus

data class NoteTidyStatusResponse(
    val noteId: String,
    val unnamedSpeakerCount: Int,
    /** 거짓이면 검토 쪽 값은 0·빈 목록입니다. */
    val hasReview: Boolean,
    val confirmed: Boolean,
    val remainingItemCount: Int,
    val incompleteItems: List<IncompleteItemResponse>,
) {
    data class IncompleteItemResponse(
        val itemId: String,
        val content: String,
        val missingAssignee: Boolean,
        val missingDue: Boolean,
    )

    companion object {
        fun from(noteId: String, status: NoteTidyStatus) = NoteTidyStatusResponse(
            noteId,
            status.unnamedSpeakerCount,
            status.hasReview,
            status.confirmed,
            status.remainingItemCount,
            status.incompleteItems.map {
                IncompleteItemResponse(it.itemId, it.content, it.missingAssignee, it.missingDue)
            },
        )
    }
}
