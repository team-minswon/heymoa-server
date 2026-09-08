package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.analysis.domain.MeetingReviewItem

data class MeetingReviewSnapshot(val id: String, val revision: Long, val items: List<MeetingReviewItem>) {
    companion object {
        fun of(review: MeetingReview) =
            MeetingReviewSnapshot(requireNotNull(review.id), review.revision, review.items.toList())
    }
}
