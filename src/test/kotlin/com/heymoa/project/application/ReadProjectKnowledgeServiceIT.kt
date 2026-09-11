package com.heymoa.project.application

import com.heymoa.analysis.application.MeetingReviewRepository
import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.project.application.dto.UpdateProjectCommand
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.project.domain.KnowledgeEndpoint
import com.heymoa.project.domain.KnowledgeEndpointKind
import com.heymoa.project.domain.KnowledgeRelation
import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ReadProjectKnowledgeServiceIT(
    private val read: ReadProjectKnowledgeService,
    private val handler: ReadProjectKnowledgeHandler,
    private val projects: ProjectRepository,
    private val knowledge: ProjectKnowledgeRepository,
    private val reviews: MeetingReviewRepository,
    private val update: UpdateProjectService,
    private val fixtures: Fixtures,
    private val sessions: TranscriptionSessionRepository,
    private val segments: TranscriptSegmentRepository,
    private val transactions: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    @Test
    fun `빈 승인본과 권한 거절을 구분하고 설명이 실제 바뀐 경우만 판을 올립니다`() {
        val f = fixtures.memberWithNote()
        val empty = read(f.userId, f.workspaceId, f.projectId)
        assertThat(empty.items).isEmpty()
        assertThat(empty.approvalVersion).isZero()
        update(UpdateProjectCommand(f.userId, f.workspaceId, f.projectId, "이름만 변경", null))
        assertThat(read(f.userId, f.workspaceId, f.projectId).descriptionRevision).isZero()
        update(UpdateProjectCommand(f.userId, f.workspaceId, f.projectId, "프로젝트", "원본 설명"))
        update(UpdateProjectCommand(f.userId, f.workspaceId, f.projectId, "다른 이름", " 원본 설명 "))
        assertThat(read(f.userId, f.workspaceId, f.projectId).descriptionRevision).isEqualTo(1)
        assertThatThrownBy { read(f.userId, f.workspaceId, f.projectId, 1) }
            .isInstanceOf(ProjectKnowledgeConflictException::class.java)
        val other = fixtures.memberWithNote()
        assertThatThrownBy { read(other.userId, f.workspaceId, f.projectId) }
            .isInstanceOf(WorkspaceNotFoundException::class.java)
        assertThatThrownBy { read(other.userId, other.workspaceId, f.projectId) }
            .isInstanceOf(ProjectNotFoundException::class.java)
    }

    @Test
    fun `노드와 할 일과 관계가 같은 발화를 인용하면 근거 한 줄로 합쳐 읽습니다`() {
        val f = fixtures.memberWithNote()
        val approval = fixtures.meetingApproval(f)
        val session = sessions.save(TranscriptionSession.create(f.noteId, Instant.now()))
        val segment = segments.save(TranscriptSegment.create(requireNotNull(session.id), f.noteId, 1, "실제 합의", 0, 100))
        val segmentId = requireNotNull(segment.id)
        val proof = listOf(ReviewCitation(segmentId, CitationRole.SUPPORTS))
        val task = fixtures.task(f.projectId, "승인 업무", approvalId = approval.id)
        val taskId = requireNotNull(task.id)
        fun reviewItem(kind: ProposalKind, content: String) =
            MeetingReviewItem(TSID.Factory.getTsid().toString(), 1, kind, content, true, proof, null, null)
        val decision = reviewItem(ProposalKind.DECISION, "승인 결정")
        val action = reviewItem(ProposalKind.ACTION_ITEM, "승인 업무")
        reviews.save(
            MeetingReview.create(f.noteId, listOf(decision, action)).apply {
                linkTask(action.itemId, taskId, task.revision)
                approve(approval.id)
            },
        )
        knowledge.saveRelation(
            KnowledgeRelation.create(
                f.projectId, approval.id,
                KnowledgeEndpoint(KnowledgeEndpointKind.TASK, taskId),
                KnowledgeEndpoint(KnowledgeEndpointKind.NODE, decision.itemId),
                "FUTURE_CONNECTION", "당시 표시 이름", 3, "승인 이유", "조건을 따로 보존합니다", listOf(segmentId),
            ),
        )
        TransactionTemplate(transactions).executeWithoutResult {
            requireNotNull(projects.findByIdAndWorkspaceIdForUpdate(f.projectId, f.workspaceId)).advanceApproval(0)
        }
        val result = read(f.userId, f.workspaceId, f.projectId).current()
        assertThat(result.approvalVersion).isEqualTo(1)
        // 할 일로 편입된 검토 항목은 노드가 아닙니다. 노드 하나와 할 일 하나입니다.
        assertThat(result.items.map { it.reference.itemId }).containsExactlyInAnyOrder(decision.itemId, taskId)
        assertThat(result.items).allSatisfy { assertThat(it.evidence).containsExactly(segmentId) }
        assertThat(result.relations.single().source.itemId).isEqualTo(taskId)
        assertThat(result.relations.single().kind).isEqualTo("FUTURE_CONNECTION")
        assertThat(result.relations.single().conditions).isEqualTo("조건을 따로 보존합니다")
        assertThat(result.evidence.single().text).isEqualTo("실제 합의")
        assertThat(result.evidence.single().originalProposalRef).isNull()
    }

    @Test
    fun `같은 읽기 중 다른 승인이 저장돼도 원본과 승인 버전이 섞이지 않습니다`() {
        val f = fixtures.memberWithNote()
        val pool = Executors.newSingleThreadExecutor()
        try {
            TransactionTemplate(transactions).apply {
                isolationLevel = TransactionDefinition.ISOLATION_REPEATABLE_READ
            }.executeWithoutResult {
                val before = handler(f.userId, f.workspaceId, f.projectId)
                pool.submit {
                    TransactionTemplate(transactions).executeWithoutResult {
                        requireNotNull(
                            projects.findByIdAndWorkspaceIdForUpdate(f.projectId, f.workspaceId),
                        ).advanceApproval(0)
                        fixtures.task(f.projectId, "후속 승인")
                    }
                }.get(10, TimeUnit.SECONDS)
                assertThat(handler(f.userId, f.workspaceId, f.projectId)).isEqualTo(before)
            }
            assertThat(read(f.userId, f.workspaceId, f.projectId).items).hasSize(1)
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun `동시 설명 수정은 실제 저장 변경 횟수를 잃지 않습니다`() {
        val f = fixtures.memberWithNote()
        val pool = Executors.newFixedThreadPool(2)
        val start = CountDownLatch(1)
        try {
            val work = (1..2).map { n ->
                pool.submit {
                    start.await()
                    update(UpdateProjectCommand(f.userId, f.workspaceId, f.projectId, "프로젝트", "설명 $n"))
                }
            }
            start.countDown()
            work.forEach { it.get(10, TimeUnit.SECONDS) }
            assertThat(read(f.userId, f.workspaceId, f.projectId).descriptionRevision).isEqualTo(2)
        } finally {
            pool.shutdown()
        }
    }
}
