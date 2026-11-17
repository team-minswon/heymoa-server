package com.heymoa.analysis.application.dto

data class NoteTidyStatus(
    val unnamedSpeakerCount: Int,
    val hasReview: Boolean,
    val confirmed: Boolean,
    val remainingItemCount: Int,
    val incompleteItems: List<IncompleteItem>,
) {
    data class IncompleteItem(
        val itemId: String,
        val content: String,
        val missingAssignee: Boolean,
        val missingDue: Boolean,
    )

    companion object {
        fun noReview(unnamedSpeakerCount: Int) = NoteTidyStatus(
            unnamedSpeakerCount,
            hasReview = false,
            confirmed = false,
            remainingItemCount = 0,
            incompleteItems = emptyList(),
        )

        fun confirmed(unnamedSpeakerCount: Int) = NoteTidyStatus(
            unnamedSpeakerCount,
            hasReview = true,
            confirmed = true,
            remainingItemCount = 0,
            incompleteItems = emptyList(),
        )
    }
}
