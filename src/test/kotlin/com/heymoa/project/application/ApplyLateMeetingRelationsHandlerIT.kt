package com.heymoa.project.application

import com.heymoa.analysis.application.MeetingReviewRepository
import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.ReviewOriginalProposalRef
import com.heymoa.project.domain.KnowledgeEndpoint
import com.heymoa.project.domain.KnowledgeEndpointKind
import com.heymoa.proposal.application.AppendRelationEventsService
import com.heymoa.proposal.application.RelationEventRepository
import com.heymoa.proposal.application.dto.AppendRelationEventsCommand
import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.proposal.domain.RelationEventActor
import com.heymoa.proposal.domain.RelationEventDraft
import com.heymoa.proposal.domain.RelationEventType
import com.heymoa.shared.application.dto.ProposalRevisionProjection
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

/**
 * 확정 뒤 원장에 덧붙은 관계를 승인 지식에 옮기는 동기 리스너(APP-969 대응표의 빈 칸).
 *
 * 이 리스너는 `RelationChangedEvent` 를 낸 덧붙이기와 **같은 트랜잭션**에서 돈다. 커밋 뒤로 밀리면 덧붙이기와 지식 반영
 * 사이에 창이 생긴다. 그래서 같은 트랜잭션 안에서 이미 반영돼 있고, 롤백되면 덧붙인 사건과 함께 사라지는지를 본다.
 */
class ApplyLateMeetingRelationsHandlerIT(
    private val append: AppendRelationEventsService,
    private val relationEvents: RelationEventRepository,
    private val knowledge: ProjectKnowledgeRepository,
    private val reviews: MeetingReviewRepository,
    private val transactionManager: PlatformTransactionManager,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    private class Approved(
        val noteId: String,
        val approvalId: String,
        val source: ProposalKey,
        val target: ProposalKey,
        val sourceNode: KnowledgeEndpoint,
        val targetNode: KnowledgeEndpoint,
    )

    @Test
    fun `확정된 노트에 관계 사건이 덧붙으면 같은 호출에서 승인 지식에 관계가 열린다`() {
        val approved = approvedNote()

        append(command(approved))

        assertThat(openRelations(approved)).hasSize(1)
    }

    @Test
    fun `덧붙이기를 감싼 트랜잭션이 롤백되면 지식 관계도 사건과 함께 사라진다`() {
        val approved = approvedNote()

        TransactionTemplate(transactionManager).execute { status ->
            append(command(approved))
            // 같은 트랜잭션 안에서 이미 반영돼 있어야 동기 리스너다. 커밋 뒤 리스너면 여기서 비어 있다
            assertThat(openRelations(approved)).hasSize(1)
            status.setRollbackOnly()
        }

        assertThat(openRelations(approved)).isEmpty()
        assertThat(relationEvents.lastSequence(approved.noteId)).isZero()
    }

    private fun approvedNote(): Approved {
        val f = fixtures.memberWithNote()
        val noteId = requireNotNull(f.note.id)
        val (a, b) = fixtures.proposals(noteId, ProposalKind.DECISION to "결정", ProposalKind.QUESTION to "질문")
        val approval = fixtures.meetingApproval(f)
        val items = listOf(a, b).map {
            MeetingReviewItem(
                TSID.Factory.getTsid().toString(),
                1,
                it.kind,
                it.content,
                true,
                emptyList(),
                ReviewOriginalProposalRef(it.proposalId, it.revision),
                null,
                projectSelected = true,
            )
        }
        val review = MeetingReview.create(noteId, items)
        review.approve(approval.id)
        reviews.save(review)
        return Approved(
            noteId,
            approval.id,
            key(a),
            key(b),
            KnowledgeEndpoint(KnowledgeEndpointKind.NODE, items[0].itemId),
            KnowledgeEndpoint(KnowledgeEndpointKind.NODE, items[1].itemId),
        )
    }

    private fun key(p: ProposalRevisionProjection) = ProposalKey(p.proposalId, p.revision)

    private fun command(approved: Approved) =
        AppendRelationEventsCommand(approved.noteId, cycleKey(), listOf(draft(approved.source, approved.target)))

    private fun draft(source: ProposalKey, target: ProposalKey) = RelationEventDraft(
        RelationEventType.ASSERTED,
        RelationEventActor.AI,
        source,
        target,
        KIND,
        1,
        "뒷받침",
        null,
        null,
    )

    private fun cycleKey() = TSID.Factory.getTsid().toString()

    private fun openRelations(approved: Approved) =
        knowledge.findOpenLedgerRelations(approved.approvalId, approved.sourceNode, approved.targetNode, KIND)

    private companion object {
        const val KIND = "SUPPORTS"
    }
}
