package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingReviewSummary
import com.heymoa.analysis.application.dto.MeetingTopicRelation
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.note.application.AgendaRepository
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.proposal.application.ReadNoteRelationsHandler
import com.heymoa.shared.domain.MeetingAnalysisRegion
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 회의 요약을 조회합니다. SUMMARY 를 요청한 최신 요청이 받은 SUMMARY 를 읽고, 아직 없으면 "없음"입니다. 조립은
 * [MeetingReviewSummaryFactory] 가 맡습니다.
 *
 * 주제의 관계는 노트에 관계 원장 사건이 하나라도 있으면 원장의 지금 열린 관계, 없으면 옛 원문의 회의 안 관계입니다.
 */
@Service
class GetMeetingReviewSummaryService(
    private val access: NoteAccessHandler,
    private val requests: MeetingAnalysisRequestRepository,
    private val reviews: MeetingReviewRepository,
    private val summaries: MeetingSummaryReader,
    private val factory: MeetingReviewSummaryFactory,
    private val ledger: ReadNoteRelationsHandler,
    private val agendas: AgendaRepository,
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
