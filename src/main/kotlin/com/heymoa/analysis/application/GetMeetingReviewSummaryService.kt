package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingReviewSummary
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.note.application.NoteAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 회의 요약을 조회합니다. SUMMARY 를 요청한 최신 요청이 받은 SUMMARY 를 읽고, 아직 없으면 "없음"입니다. 조립은
 * [MeetingReviewSummaryFactory] 가 맡습니다.
 */
@Service
class GetMeetingReviewSummaryService(
    private val access: NoteAccessHandler,
    private val requests: MeetingAnalysisRequestRepository,
    private val reviews: MeetingReviewRepository,
    private val summaries: MeetingSummaryReader,
    private val factory: MeetingReviewSummaryFactory,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, noteId: String): MeetingReviewSummary {
        access.requireNoteMember(userId, noteId)
        val callback =
            requests.findLatestByNoteIdRequesting(noteId, MeetingAnalysisRegion.SUMMARY)?.callbackBody
                ?: return factory.create(null, emptyList(), emptyList())
        val region = summaries.summary(callback)
        if (region?.status != MeetingRegionStatus.SUCCEEDED) return factory.create(region, emptyList(), emptyList())
        val review = checkNotNull(reviews.findByNoteId(noteId)) { "SUMMARY 가 성공한 노트에 검토본이 없습니다: noteId=$noteId" }
        return factory.create(region, review.items, region.relations)
    }
}
