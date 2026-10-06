package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingReviewSummary
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.note.application.NoteAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 회의 요약을 조회합니다. 노트의 최신 분석 요청이 받은 SUMMARY 를 읽습니다 — 재요청은 분석 실패·요청 전에만 받으므로, 검토
 * 가능해진 뒤와 확정 뒤에는 이 요청이 곧 검토본을 만든 요청입니다. 조립은 [MeetingReviewSummaryFactory] 가 맡습니다.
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
                ?: return factory.create(null, emptyList())
        val region = summaries.summary(callback)
        if (region?.status != MeetingRegionStatus.SUCCEEDED) return factory.create(region, emptyList())
        val review = checkNotNull(reviews.findByNoteId(noteId)) { "SUMMARY 가 성공한 노트에 검토본이 없습니다: noteId=$noteId" }
        return factory.create(region, review.items)
    }
}
