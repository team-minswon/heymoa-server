package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.analysis.domain.ReviewOriginalProposalRef
import com.heymoa.analysis.infra.MeetingReviewLifecycleLog
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.proposal.application.ProposalViewerQueryDao
import com.heymoa.proposal.domain.ProposalCloseReason
import com.heymoa.proposal.domain.ProposalKind
import io.hypersistence.tsid.TSID
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/**
 * 원장 명제로 검토본 1판을 만듭니다. 공개 생성 경로는 없고, 회의 분석 성공 콜백을 저장하는 트랜잭션이 [ensure] 를 부릅니다.
 * 이미 있으면 그대로 둡니다.
 */
@Component
class CreateMeetingReviewHandler(
    private val reviews: MeetingReviewRepository,
    private val proposals: ProposalViewerQueryDao,
    private val lifecycle: MeetingReviewLifecycleLog,
    private val notes: NoteRepository,
) {
    /**
     * 할 일 항목 1판의 담당·기한은 분석이 낸 값입니다. 후보는 검토본에 싣지 않습니다.
     * 요청 뒤 늦은 실행이 명제 판을 올려도 같은 명제에 붙도록 판 없이 명제 ID 로 맞춥니다.
     *
     * 요청 A 와 요청 B 의 콜백은 서로 다른 요청 행을 잠그므로 같은 노트에 동시에 올 수 있습니다. 검토본이 없을 때만 노트를 잠그고
     * 다시 확인해, 둘이 함께 만들려다 노트당 하나 제약에 걸리지 않게 합니다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun ensure(
        noteId: String,
        assignments: List<MeetingRelationsResult.Assignment> = emptyList(),
    ): MeetingReviewSnapshot {
        reviews.findByNoteId(noteId)?.let { return MeetingReviewSnapshot.of(it) }
        notes.findByIdForUpdate(noteId) ?: throw NoteNotFoundException()
        reviews.findByNoteId(noteId)?.let { return MeetingReviewSnapshot.of(it) }
        val byProposal = assignments.associateBy { it.proposal.proposalId }
        val items = proposals.findAllByNoteId(noteId).proposals.map { proposal ->
            val assignment = byProposal[proposal.proposalId]
                ?.takeIf { proposal.kind == ProposalKind.ACTION_ITEM }
            MeetingReviewItem(
                TSID.Factory.getTsid().toString(),
                1,
                proposal.kind,
                proposal.content,
                proposal.closeReason != ProposalCloseReason.RETRACTED,
                proposal.citations.map { citation -> ReviewCitation(citation.segmentId, citation.role) },
                ReviewOriginalProposalRef(proposal.proposalId, proposal.revision),
                null,
                assignee = assignment?.assignee?.toAssignee(noteId),
                due = assignment?.due,
            )
        }
        val snapshot = MeetingReviewSnapshot.of(reviews.save(MeetingReview.create(noteId, items)))
        lifecycle.saved(noteId, snapshot.id, snapshot.revision)
        return snapshot
    }
}
