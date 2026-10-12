package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisReference
import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.analysis.application.dto.MeetingReviewSuggestions
import com.heymoa.analysis.domain.MeetingRelationJudgment
import com.heymoa.analysis.domain.ReviewOriginalProposalRef
import com.heymoa.project.application.ProjectKnowledgeRepository
import com.heymoa.shared.domain.KnowledgeReference
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.time.temporal.ChronoUnit

class ReplacementTargetHandlerIT(
    private val targets: ReplacementTargetHandler,
    private val knowledge: ProjectKnowledgeRepository,
    private val fixtures: Fixtures,
    private val transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    @Test
    fun `대체 대상 노드의 내용과 확정한 회의·시각을 읽고 끝난 노드는 종료 시각을 함께 냅니다`() {
        val f = fixtures.memberWithNote()
        val previousNote = fixtures.note(f.project, "이전 회의")
        val approval = fixtures.meetingApproval(f, previousNote)
        val (current, ended) = fixtures.approvedNodes(
            f,
            ProposalKind.DECISION to "기존 결정",
            ProposalKind.ISSUE to "끝난 이슈",
            note = previousNote,
            approval = approval,
        )
        val endedAt = Instant.parse("2026-09-10T01:00:00Z")
        TransactionTemplate(transactionManager).executeWithoutResult {
            fixtures.endNode(f.projectId, ended.itemId, endedAt, approval.id)
        }

        val found = targets.targets(f.noteId, listOf(suggestions(current, ended)))

        val origin = found.getValue(current.itemId)
        assertThat(origin.kind).isEqualTo(ProposalKind.DECISION)
        assertThat(origin.content).isEqualTo("기존 결정")
        assertThat(origin.noteId).isEqualTo(previousNote.id)
        assertThat(origin.noteTitle).isEqualTo("이전 회의")
        assertThat(origin.approvedAt).isCloseTo(approval.createdAt, within(1, ChronoUnit.MILLIS))
        assertThat(origin.endedAt).isNull()
        assertThat(found.getValue(ended.itemId).endedAt).isEqualTo(endedAt)
    }

    @Test
    fun `대체 대상 노드와 할 일 변경 대상 할 일은 그 검토 항목의 원래 명제를 함께 냅니다`() {
        val f = fixtures.memberWithNote()
        val (decision, action) = fixtures.proposals(
            f.noteId,
            ProposalKind.DECISION to "명제에서 온 결정",
            ProposalKind.ACTION_ITEM to "명제에서 온 할 일",
        ).map { ReviewOriginalProposalRef(it.proposalId, it.revision) }
        val proposal = decision
        val (fromProposal, byPerson) = fixtures.approvedNodes(
            f,
            ProposalKind.DECISION to "명제에서 온 결정",
            ProposalKind.DECISION to "사람이 더한 결정",
            origins = listOf(proposal, null),
        )
        val taskFromProposal = requireNotNull(fixtures.task(f.projectId, "명제에서 온 할 일").id)
        val taskByHand = requireNotNull(fixtures.task(f.projectId, "손으로 만든 할 일").id)
        val taskProposal = action
        fixtures.approvedTaskItem(f, taskFromProposal, taskProposal, note = fixtures.note(f.project, "할 일을 확정한 회의"))

        val nodes = targets.targets(f.noteId, listOf(suggestions(fromProposal, byPerson)))
        val tasks = targets.taskOrigins(
            f.noteId,
            listOf(taskChanges(KnowledgeReference(taskFromProposal, 1), KnowledgeReference(taskByHand, 1))),
        )

        assertThat(nodes.getValue(fromProposal.itemId).originalProposalRef).isEqualTo(proposal)
        assertThat(nodes.getValue(byPerson.itemId).originalProposalRef).isNull()
        assertThat(tasks).containsExactlyEntriesOf(mapOf(taskFromProposal to taskProposal))
    }

    @Test
    fun `이 프로젝트의 노드가 아닌 대상은 불변식 위반입니다`() {
        val f = fixtures.memberWithNote()
        val outsider = KnowledgeReference(TSID.Factory.getTsid().toString(), 1)

        assertThatThrownBy { targets.targets(f.noteId, listOf(suggestions(outsider))) }
            .isInstanceOf(IllegalStateException::class.java)
    }

    private fun taskChanges(vararg tasks: KnowledgeReference) = MeetingReviewSuggestions(
        emptyList(),
        tasks.map {
            MeetingRelationsResult.TaskChange(
                MeetingAnalysisReference(TSID.Factory.getTsid().toString(), 1),
                it,
                null,
                null,
                null,
                "회의에서 바꿈",
                emptyList(),
            )
        },
    )

    private fun suggestions(vararg replaced: KnowledgeReference) = MeetingReviewSuggestions(
        replaced.map {
            MeetingRelationsResult.ProjectRelation(
                MeetingAnalysisReference(TSID.Factory.getTsid().toString(), 1),
                it,
                "REPLACES",
                "대체",
                1,
                MeetingRelationJudgment.PROPOSED,
                true,
                "회의에서 바꿈",
                null,
                emptyList(),
            )
        },
        emptyList(),
    )
}
