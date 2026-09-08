package com.heymoa.project.application

import com.heymoa.project.application.dto.UpdateProjectCommand
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectKnowledgeUnavailableException
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.project.domain.ApprovedKnowledgeEvidence
import com.heymoa.project.domain.ApprovedKnowledgeItem
import com.heymoa.project.domain.ApprovedKnowledgeRelation
import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.KnowledgeTaskStatus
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
    private val knowledge: ApprovedKnowledgeRepository,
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
    fun `열린 관계와 승인 조건 원문을 실제 근거와 같은 원본에서 읽습니다`() {
        val f = fixtures.memberWithNote()
        val session = sessions.save(TranscriptionSession.create(f.noteId, Instant.now()))
        val segment = segments.save(TranscriptSegment.create(requireNotNull(session.id), f.noteId, 1, "실제 합의", 0, 100))
        val evidence = knowledge.saveEvidence(
            ApprovedKnowledgeEvidence.create(f.projectId, f.noteId, requireNotNull(segment.id), segment.text),
        )
        val proof = listOf(requireNotNull(evidence.id))
        val decision = knowledge.saveItem(
            ApprovedKnowledgeItem.create(f.projectId, ProposalKind.DECISION, "승인 결정", evidenceIds = proof),
        )
        val task = knowledge.saveItem(
            ApprovedKnowledgeItem.create(
                f.projectId,
                ProposalKind.ACTION_ITEM,
                "승인 업무",
                taskStatus = KnowledgeTaskStatus.OPEN,
                assigneeText = "담당 팀",
                dueText = "다음 회의 전",
                evidenceIds = proof,
            ),
        )
        knowledge.saveRelation(
            ApprovedKnowledgeRelation.create(
                f.projectId,
                KnowledgeReference(
                    requireNotNull(task.id),
                    1,
                ),
                KnowledgeReference(requireNotNull(decision.id), 1),
                "FUTURE_CONNECTION", "당시 표시 이름", 3, "승인 이유", "조건을 따로 보존합니다", evidenceIds = proof,
            ),
        )
        TransactionTemplate(transactions).executeWithoutResult {
            requireNotNull(projects.findByIdAndWorkspaceIdForUpdate(f.projectId, f.workspaceId)).advanceApproval(0)
        }
        val result = read(f.userId, f.workspaceId, f.projectId).current()
        assertThat(result.approvalVersion).isEqualTo(1)
        assertThat(result.items).hasSize(2)
        assertThat(result.relations.single().kind).isEqualTo("FUTURE_CONNECTION")
        assertThat(result.relations.single().conditions).isEqualTo("조건을 따로 보존합니다")
        assertThat(result.evidence.single().text).isEqualTo("실제 합의")
        assertThat(result.evidence.single().originalProposalRef).isNull()
    }

    @Test
    fun `잘못된 근거를 버리고 완전한 빈 원본으로 반환하지 않습니다`() {
        val f = fixtures.memberWithNote()
        TransactionTemplate(transactions).executeWithoutResult {
            requireNotNull(projects.findByIdAndWorkspaceIdForUpdate(f.projectId, f.workspaceId)).advanceApproval(0)
        }
        knowledge.saveItem(
            ApprovedKnowledgeItem.create(
                f.projectId,
                ProposalKind.INSIGHT,
                "근거 누락",
                evidenceIds = listOf(TSID.Factory.getTsid().toString()),
            ),
        )
        assertThatThrownBy { read(f.userId, f.workspaceId, f.projectId) }
            .isInstanceOf(ProjectKnowledgeUnavailableException::class.java)
    }

    @Test
    fun `현재 관계의 끝점 판 불일치를 원본에서 숨기지 않습니다`() {
        val f = fixtures.memberWithNote()
        val item = knowledge.saveItem(ApprovedKnowledgeItem.create(f.projectId, ProposalKind.DECISION, "승인 결정"))
        TransactionTemplate(transactions).executeWithoutResult {
            requireNotNull(projects.findByIdAndWorkspaceIdForUpdate(f.projectId, f.workspaceId)).advanceApproval(0)
        }
        knowledge.saveRelation(
            ApprovedKnowledgeRelation.create(
                f.projectId,
                KnowledgeReference(requireNotNull(item.id), 2),
                KnowledgeReference(requireNotNull(item.id), 1),
                "UNKNOWN_RELATION",
                "저장 이름",
                1,
                "저장 이유",
            ),
        )
        assertThatThrownBy { read(f.userId, f.workspaceId, f.projectId) }
            .isInstanceOf(ProjectKnowledgeUnavailableException::class.java)
    }

    @Test
    fun `과거 관계도 다른 프로젝트 항목을 끝점으로 섞지 않습니다`() {
        val f = fixtures.memberWithNote()
        val other = fixtures.memberWithNote()
        val item = knowledge.saveItem(ApprovedKnowledgeItem.create(f.projectId, ProposalKind.DECISION, "승인 결정"))
        val foreign = knowledge.saveItem(ApprovedKnowledgeItem.create(other.projectId, ProposalKind.DECISION, "외부 결정"))
        TransactionTemplate(transactions).executeWithoutResult {
            requireNotNull(projects.findByIdAndWorkspaceIdForUpdate(f.projectId, f.workspaceId)).advanceApproval(0)
        }
        knowledge.saveRelation(
            ApprovedKnowledgeRelation.create(
                f.projectId,
                KnowledgeReference(requireNotNull(item.id), 1),
                KnowledgeReference(requireNotNull(foreign.id), 1),
                "UNKNOWN_RELATION",
                "저장 이름",
                1,
                "저장 이유",
                current = false,
            ),
        )
        assertThatThrownBy { read(f.userId, f.workspaceId, f.projectId) }
            .isInstanceOf(ProjectKnowledgeUnavailableException::class.java)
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
                        knowledge.saveItem(ApprovedKnowledgeItem.create(f.projectId, ProposalKind.DECISION, "후속 승인"))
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
