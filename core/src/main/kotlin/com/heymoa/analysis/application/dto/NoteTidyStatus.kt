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
        fun noReview(unnamedSpeakerCount: Int) = NoteTidyStatus(unnamedSpeakerCount, false, false, 0, emptyList())

        fun confirmed(unnamedSpeakerCount: Int) = NoteTidyStatus(unnamedSpeakerCount, true, true, 0, emptyList())
    }
}
