package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisReference
import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.analysis.application.dto.MeetingReviewSuggestions
import com.heymoa.analysis.domain.MeetingRelationJudgment
import com.heymoa.project.application.ProjectKnowledgeRepository
import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.proposal.domain.ProposalKind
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
            requireNotNull(knowledge.findNode(f.projectId, ended.itemId)).end(endedAt, approval.id)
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
    fun `이 프로젝트의 노드가 아닌 대상은 불변식 위반입니다`() {
        val f = fixtures.memberWithNote()
        val outsider = KnowledgeReference(TSID.Factory.getTsid().toString(), 1)

        assertThatThrownBy { targets.targets(f.noteId, listOf(suggestions(outsider))) }
            .isInstanceOf(IllegalStateException::class.java)
    }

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
