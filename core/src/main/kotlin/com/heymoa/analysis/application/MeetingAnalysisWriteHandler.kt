package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.domain.MeetingReview
import org.springframework.stereotype.Component

@Component
class MeetingAnalysisWriteHandler(
    private val requests: MeetingAnalysisRequestRepository,
    private val reviews: MeetingReviewRepository,
) {
    fun saveRequest(request: MeetingAnalysisRequest): MeetingAnalysisRequest = requests.save(request)

    fun lockRequestSource(requestId: String): Boolean = requests.lockSourceForUpdate(requestId)

    fun saveReview(review: MeetingReview): MeetingReview = reviews.save(review)
}
