package com.heymoa.project.application

import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.shared.domain.CitationRole
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDate

class GetMeetingRecordChangesServiceIT(
    private val recordChanges: GetMeetingRecordChangesService,
    private val knowledgeChanges: GetProjectKnowledgeChangesService,
    private val fixtures: Fixtures,
    private val projects: ProjectRepository,
    private val segments: TranscriptSegmentRepository,
    private val transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    /** 회의록에만 남긴 결정·할 일은 이 축에만, 프로젝트에 반영한 결정은 지식 축에만 있다. 회의록에서 뺀 결정은 어디에도 없다. */
    @Test
    fun `승인된 회의록 전용 결정과 할 일만 담당과 근거와 함께 나오고 지식 변경분과 겹치지 않는다`() {
        val f = fixtures.memberWithNote()
        val cited = segment(f)
        val inProject = item(ProposalKind.DECISION, "결제 재시도는 세 번", projectSelected = true)
        val recordOnly = item(ProposalKind.DECISION, "환불 정책은 다음 분기에")
            .copy(citations = listOf(ReviewCitation(cited, CitationRole.SUPPORTS)))
        val recordTask = item(ProposalKind.ACTION_ITEM, "정책 문서를 정리한다")
            .copy(assignee = Assignee.user(f.userId), due = LocalDate.parse("2026-11-01"))
        val dropped = item(ProposalKind.DECISION, "회의록에서 뺀 결정", included = false)
        fixtures.review(f, listOf(inProject, recordOnly, recordTask, dropped), approvalVersion = 1)
        advance(f, 1)

        val records = recordChanges(f.userId, f.workspaceId, f.projectId, 0, null, 100)
        val knowledge = knowledgeChanges(f.userId, f.workspaceId, f.projectId, 0, null, 100)

        assertThat(records.items.map { it.change.itemId })
            .containsExactlyElementsOf(listOf(recordOnly.itemId, recordTask.itemId).sorted())
        assertThat(knowledge.items.map { it.reference.itemId }).containsExactly(inProject.itemId)
        val byId = records.items.associateBy { it.change.itemId }
        assertThat(byId.getValue(recordOnly.itemId).change.evidence).containsExactly(cited)
        assertThat(byId.getValue(recordOnly.itemId).change.noteId).isEqualTo(f.noteId)
        assertThat(byId.getValue(recordOnly.itemId).change.approvalVersion).isEqualTo(1)
        assertThat(byId.getValue(recordTask.itemId).change.due).isEqualTo(LocalDate.parse("2026-11-01"))
        assertThat((byId.getValue(recordTask.itemId).assignee as ResolvedAssignee.Person).id).isEqualTo(f.userId)
        assertThat(records.approvalVersion).isEqualTo(1)
    }

    @Test
    fun `since 가 그 승인의 판이면 비고 그보다 낮으면 나온다`() {
        val f = fixtures.memberWithNote()
        val first = item(ProposalKind.DECISION, "첫 회의 결정")
        fixtures.review(f, listOf(first), approvalVersion = 1)
        val second = item(ProposalKind.DECISION, "둘째 회의 결정")
        fixtures.review(f, listOf(second), note = fixtures.note(f.project, "다음 회의"), approvalVersion = 2)
        advance(f, 2)

        fun ids(since: Long) =
            recordChanges(f.userId, f.workspaceId, f.projectId, since, null, 100).items.map { it.change.itemId }

        assertThat(ids(0)).containsExactlyInAnyOrder(first.itemId, second.itemId)
        assertThat(ids(1)).containsExactly(second.itemId)
        assertThat(ids(2)).isEmpty()
    }

    /** 이어 읽는 사이 할 일 변경 등으로 프로젝트 판이 오르면 지식 축과 같이 처음부터 다시 읽게 한다. */
    @Test
    fun `이어 읽기는 첫 쪽이 본 판에 고정하고 판이 오르면 충돌이다`() {
        val f = fixtures.memberWithNote()
        val items = (1..3).map { item(ProposalKind.DECISION, "결정 $it") }
        fixtures.review(f, items, approvalVersion = 1)
        advance(f, 1)

        val first = recordChanges(f.userId, f.workspaceId, f.projectId, 0, null, 2)
        val next = requireNotNull(first.nextAfterId)
        val rest = recordChanges(f.userId, f.workspaceId, f.projectId, 0, first.approvalVersion to next, 2)
        advance(f, 1)

        assertThat((first.items + rest.items).map { it.change.itemId })
            .containsExactlyElementsOf(items.map { it.itemId }.sorted())
        assertThat(rest.nextAfterId).isNull()
        assertThatThrownBy { recordChanges(f.userId, f.workspaceId, f.projectId, 0, first.approvalVersion to next, 2) }
            .isInstanceOf(ProjectKnowledgeConflictException::class.java)
    }

    @Test
    fun `다른 워크스페이스의 요청자나 프로젝트는 지식 변경분과 같은 예외다`() {
        val f = fixtures.memberWithNote()
        val outsider = fixtures.memberWithNote()

        fun failure(call: () -> Any) = runCatching(call).exceptionOrNull()?.javaClass

        assertThat(failure { recordChanges(outsider.userId, f.workspaceId, f.projectId, 0, null, 100) })
            .isNotNull()
            .isEqualTo(failure { knowledgeChanges(outsider.userId, f.workspaceId, f.projectId, 0, null, 100) })
        assertThat(failure { recordChanges(f.userId, f.workspaceId, outsider.projectId, 0, null, 100) })
            .isNotNull()
            .isEqualTo(failure { knowledgeChanges(f.userId, f.workspaceId, outsider.projectId, 0, null, 100) })
    }

    /** 확정이 하던 프로젝트 판 올림을 시험 전제로만 한다. 승인 기록의 판과 맞춘다. */
    private fun advance(f: MemberWithNote, times: Int) {
        TransactionTemplate(transactionManager).executeWithoutResult {
            val project = requireNotNull(projects.findById(f.projectId))
            repeat(times) { project.advanceApproval() }
            projects.save(project)
        }
    }

    private fun segment(f: MemberWithNote): String {
        val session = requireNotNull(fixtures.session(f.noteId).id)
        return requireNotNull(segments.save(TranscriptSegment.create(session, f.noteId, 1, "발언", 812_340, 812_345)).id)
    }

    private fun item(kind: ProposalKind, content: String, included: Boolean = true, projectSelected: Boolean = false) =
        MeetingReviewItem(
            TSID.Factory.getTsid().toString(),
            1,
            kind,
            content,
            included,
            emptyList(),
            null,
            null,
            projectSelected = projectSelected,
        )
}
