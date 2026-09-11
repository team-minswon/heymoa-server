package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.analysis.domain.ReviewOriginalProposalRef
import com.heymoa.analysis.infra.MeetingReviewLifecycleLog
import com.heymoa.proposal.application.ProposalViewerQueryDao
import com.heymoa.proposal.domain.ProposalCloseReason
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
    private val access: MeetingReviewAccessHandler,
    private val reviews: MeetingReviewRepository,
    private val proposals: ProposalViewerQueryDao,
    private val lifecycle: MeetingReviewLifecycleLog,
) {
    /** 회의 시작자 확인과 노트 잠금 뒤 만듭니다. 테스트와 내부 조율이 사람을 대신해 부를 때 씁니다. */
    @Transactional
    operator fun invoke(userId: String, noteId: String): MeetingReviewSnapshot {
        access.lockNote(userId, noteId)
        return ensure(noteId)
    }

    @Transactional(propagation = Propagation.MANDATORY)
    fun ensure(noteId: String): MeetingReviewSnapshot {
        reviews.findByNoteId(noteId)?.let { return MeetingReviewSnapshot.of(it) }
        val items = proposals.findAllByNoteId(noteId).proposals.map {
            MeetingReviewItem(
                TSID.Factory.getTsid().toString(),
                1,
                it.kind,
                it.content,
                it.closeReason != ProposalCloseReason.RETRACTED,
                it.citations.map { citation -> ReviewCitation(citation.segmentId, citation.role) },
                ReviewOriginalProposalRef(it.proposalId, it.revision),
                null,
            )
        }
        val snapshot = MeetingReviewSnapshot.of(reviews.save(MeetingReview.create(noteId, items)))
        lifecycle.saved(noteId, snapshot.id, snapshot.revision)
        return snapshot
    }
}
