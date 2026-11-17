package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingReviewSummary
import com.heymoa.analysis.application.dto.MeetingTopicRelation
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.note.application.AgendaRepository
import com.heymoa.proposal.application.ReadNoteRelationsHandler
import com.heymoa.shared.domain.MeetingAnalysisRegion
import org.springframework.stereotype.Component

@Component
class MeetingReviewSummaryHandler(
    private val requests: MeetingAnalysisRequestRepository,
    private val reviews: MeetingReviewRepository,
    private val summaries: MeetingSummaryReader,
    private val factory: MeetingReviewSummaryFactory,
    private val ledger: ReadNoteRelationsHandler,
    private val agendas: AgendaRepository,
) {
    fun read(noteId: String): MeetingReviewSummary {
        val callback =
            requests.findLatestByNoteIdRequesting(noteId, MeetingAnalysisRegion.SUMMARY)?.callbackBody
                ?: return factory.create(null, emptyList(), emptyList())
        val region = summaries.summary(callback)
        if (region?.status != MeetingRegionStatus.SUCCEEDED) return factory.create(region, emptyList(), emptyList())
        val review = checkNotNull(reviews.findByNoteId(noteId)) { "SUMMARY 가 성공한 노트에 검토본이 없습니다: noteId=$noteId" }
        val relations = if (ledger.hasEvents(noteId)) {
            ledger.open(noteId).map {
                MeetingTopicRelation(it.source.proposalId, it.target.proposalId, it.kind, it.label)
            }
        } else {
            region.relations
        }
        return factory.create(region, review.items, relations, agendas.findAllByNoteId(noteId))
    }
}
