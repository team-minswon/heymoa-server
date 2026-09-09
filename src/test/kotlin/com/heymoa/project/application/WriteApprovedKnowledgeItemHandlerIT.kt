package com.heymoa.project.application

import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectKnowledgeItemInvalidException
import com.heymoa.project.domain.ApprovedKnowledgeEvidence
import com.heymoa.project.domain.ApprovedKnowledgeItem
import com.heymoa.project.domain.ApprovedKnowledgeItemValues
import com.heymoa.project.domain.ApprovedKnowledgeRelation
import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.KnowledgeTaskStatus
import com.heymoa.project.domain.MeetingApproval
import com.heymoa.project.infra.ai.ProjectAnalysisProjectInput
import com.heymoa.project.infra.persistence.ApprovedKnowledgeItemRevisionJpaRepository
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.transaction.IllegalTransactionStateException
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class WriteApprovedKnowledgeItemHandlerIT(
    private val write: WriteApprovedKnowledgeItemHandler,
    private val knowledge: ApprovedKnowledgeRepository,
    private val projects: ProjectRepository,
    private val revisions: ApprovedKnowledgeItemRevisionJpaRepository,
    private val read: ReadProjectKnowledgeService,
    private val fixtures: Fixtures,
    private val sessions: TranscriptionSessionRepository,
    private val segments: TranscriptSegmentRepository,
    private val transactions: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    private lateinit var f: MemberWithNote
    private lateinit var approval: MeetingApproval
    private lateinit var item: ApprovedKnowledgeItem
    private lateinit var original: ApprovedKnowledgeItemValues
    private lateinit var reference: KnowledgeReference
    private lateinit var nextEvidenceId: String

    @BeforeEach
    fun prepare() {
        f = fixtures.memberWithNote()
        approval = fixtures.meetingApproval(f)
        val session = sessions.save(TranscriptionSession.create(f.noteId, Instant.now()))
        val proofs = (1..2).map { sequence ->
            val segment = segments.save(
                TranscriptSegment.create(
                    requireNotNull(session.id),
                    f.noteId,
                    sequence.toLong(),
                    "승인 근거 $sequence",
                    0,
                    100,
                ),
            )
            requireNotNull(
                knowledge.saveEvidence(
                    ApprovedKnowledgeEvidence.create(
                        f.projectId,
                        approval.id,
                        f.noteId,
                        requireNotNull(segment.id),
                        segment.text,
                    ),
                ).id,
            )
        }
        nextEvidenceId = proofs.last()
        item = knowledge.saveItem(
            ApprovedKnowledgeItem.create(
                f.projectId,
                ProposalKind.ACTION_ITEM,
                "기존 업무",
                taskStatus = KnowledgeTaskStatus.OPEN,
                assigneeText = "기존 담당",
                dueText = "다음 회의",
                evidenceIds = proofs.take(1),
            ),
        )
        original = item.values()
        reference = KnowledgeReference(requireNotNull(item.id), 1)
        val decision = knowledge.saveItem(ApprovedKnowledgeItem.create(f.projectId, ProposalKind.DECISION, "기존 결정"))
        knowledge.saveRelation(
            ApprovedKnowledgeRelation.create(
                f.projectId, approval.id, reference, KnowledgeReference(requireNotNull(decision.id), 1),
                "열린 연결 종류", "생성 당시 표시", 7, "승인한 이유", "당시 조건", evidenceIds = proofs.take(1),
            ),
        )
        TransactionTemplate(transactions).executeWithoutResult {
            requireNotNull(projects.findByIdAndWorkspaceIdForUpdate(f.projectId, f.workspaceId)).advanceApproval(0)
        }
    }

    @Test
    fun `값 변경과 근거 추가는 이전 값과 관계 끝점을 보존하며 다음 입력에서 과거 관계를 제외합니다`() {
        val before = read(f.userId, f.workspaceId, f.projectId)
        val next = original.copy(
            content = "보강한 업무",
            taskStatus = KnowledgeTaskStatus.COMPLETED,
            assigneeText = null,
            evidenceIds = original.evidenceIds + nextEvidenceId,
        )
        val result = TransactionTemplate(transactions).execute {
            requireNotNull(projects.findByIdAndWorkspaceIdForUpdate(f.projectId, f.workspaceId))
            write(f.projectId, reference, next, approval.id)
        }
        assertThat(result).isEqualTo(reference.copy(revision = 2))
        assertThat(requireNotNull(knowledge.findItem(f.projectId, reference.itemId)).values()).isEqualTo(next)
        val savedHistory = revisions.findAllByItemIdOrderByRevision(reference.itemId).single()
        assertThat(savedHistory.revision).isEqualTo(2)
        assertThat(savedHistory.approvalId).isEqualTo(approval.id)
        assertThat(savedHistory.snapshot).isEqualTo(next)
        val after = read(f.userId, f.workspaceId, f.projectId)
        assertThat(after.relations.single()).isEqualTo(before.relations.single().copy(current = false))
        val input = ProjectAnalysisProjectInput.from(after)
        assertThat(input.relations).isEmpty()
        assertThat(input.items.single { it.reference.itemId == reference.itemId }.reference.revision).isEqualTo(2)
        assertThat(input.evidence.map { it.id }).containsExactlyInAnyOrderElementsOf(next.evidenceIds)
    }

    @Test
    fun `같은 최종 값은 항목 판과 관계 및 이력을 바꾸지 않습니다`() {
        TransactionTemplate(transactions).executeWithoutResult {
            requireNotNull(projects.findByIdAndWorkspaceIdForUpdate(f.projectId, f.workspaceId))
            assertThat(write(f.projectId, reference, original, approval.id)).isEqualTo(reference)
        }
        assertThat(revisions.findAllByItemIdOrderByRevision(reference.itemId)).isEmpty()
        assertThat(read(f.userId, f.workspaceId, f.projectId).relations.single().current).isTrue()
    }

    @Test
    fun `후속 승인 단계가 실패하면 현재 값 이력 관계 전환을 모두 롤백합니다`() {
        val before = read(f.userId, f.workspaceId, f.projectId)
        assertThatThrownBy {
            TransactionTemplate(transactions).executeWithoutResult {
                requireNotNull(projects.findByIdAndWorkspaceIdForUpdate(f.projectId, f.workspaceId))
                write(f.projectId, reference, original.copy(current = false), approval.id)
                revisions.flush()
                throw ProjectKnowledgeConflictException()
            }
        }.isInstanceOf(ProjectKnowledgeConflictException::class.java)
        assertThat(read(f.userId, f.workspaceId, f.projectId)).isEqualTo(before)
        assertThat(revisions.findAllByItemIdOrderByRevision(reference.itemId)).isEmpty()
    }

    @Test
    fun `기존 근거 제거와 업무 상태 제거 및 오래된 판을 원자적으로 거부합니다`() {
        val before = read(f.userId, f.workspaceId, f.projectId)
        val attempts = listOf(
            reference to original.copy(evidenceIds = emptySet()),
            reference.copy(revision = 2) to original.copy(content = "오래된 수정"),
            reference to original.copy(taskStatus = null),
        )
        attempts.forEach { (ref, next) ->
            assertThatThrownBy {
                TransactionTemplate(transactions).executeWithoutResult {
                    requireNotNull(projects.findByIdAndWorkspaceIdForUpdate(f.projectId, f.workspaceId))
                    write(f.projectId, ref, next, approval.id)
                }
            }.isInstanceOfAny(
                ProjectKnowledgeConflictException::class.java,
                ProjectKnowledgeItemInvalidException::class.java,
                IllegalArgumentException::class.java,
            )
        }
        assertThat(read(f.userId, f.workspaceId, f.projectId)).isEqualTo(before)
        assertThat(revisions.findAllByItemIdOrderByRevision(reference.itemId)).isEmpty()
    }

    @Test
    fun `같은 항목 판의 동시 쓰기는 프로젝트 잠금 아래 한 번만 적용됩니다`() {
        val pool = Executors.newFixedThreadPool(2)
        val start = CountDownLatch(1)
        try {
            val results = (1..2).map { n ->
                pool.submit<Boolean> {
                    start.await()
                    try {
                        TransactionTemplate(transactions).executeWithoutResult {
                            requireNotNull(projects.findByIdAndWorkspaceIdForUpdate(f.projectId, f.workspaceId))
                            write(f.projectId, reference, original.copy(content = "승인 변경 $n"), approval.id)
                        }
                        true
                    } catch (_: ProjectKnowledgeConflictException) {
                        false
                    }
                }
            }
            start.countDown()
            assertThat(results.map { it.get(10, TimeUnit.SECONDS) }).containsExactlyInAnyOrder(true, false)
            assertThat(revisions.findAllByItemIdOrderByRevision(reference.itemId)).hasSize(1)
            assertThat(requireNotNull(knowledge.findItem(f.projectId, reference.itemId)).revision).isEqualTo(2)
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun `새 판을 명시한 관계만 현재 입력에 들어가며 과거 관계는 같은 끝점으로 남습니다`() {
        val before = read(f.userId, f.workspaceId, f.projectId).relations.single()
        TransactionTemplate(transactions).executeWithoutResult {
            requireNotNull(projects.findByIdAndWorkspaceIdForUpdate(f.projectId, f.workspaceId))
            val next = write(f.projectId, reference, original.copy(content = "명시 승인 변경"), approval.id)
            knowledge.saveRelation(
                ApprovedKnowledgeRelation.create(
                    f.projectId, approval.id,
                    next,
                    before.target,
                    "새 열린 종류",
                    "새 승인 이름",
                    9,
                    "새 승인 이유",
                    evidenceIds = original.evidenceIds.toList(),
                ),
            )
        }
        val snapshot = read(f.userId, f.workspaceId, f.projectId)
        assertThat(snapshot.relations.single { it.id == before.id }).isEqualTo(before.copy(current = false))
        val relation = ProjectAnalysisProjectInput.from(snapshot).relations.single()
        assertThat(relation.source.toReference()).isEqualTo(reference.copy(revision = 2))
        assertThat(relation.target.toReference()).isEqualTo(before.target)
        assertThat(relation.kind).isEqualTo("새 열린 종류")
        assertThat(snapshot.relations).hasSize(2)
    }

    @Test
    fun `다른 프로젝트 항목과 근거는 현재 프로젝트 쓰기에 섞이지 않습니다`() {
        val other = fixtures.memberWithNote()
        val otherApproval = fixtures.meetingApproval(other)
        val otherItem = knowledge.saveItem(ApprovedKnowledgeItem.create(other.projectId, ProposalKind.INSIGHT, "외부 항목"))
        val otherSession = sessions.save(TranscriptionSession.create(other.noteId, Instant.now()))
        val segment = segments.save(
            TranscriptSegment.create(requireNotNull(otherSession.id), other.noteId, 1, "외부 근거", 0, 100),
        )
        val evidence = knowledge.saveEvidence(
            ApprovedKnowledgeEvidence.create(
                other.projectId,
                otherApproval.id,
                other.noteId,
                requireNotNull(segment.id),
                segment.text,
            ),
        )
        val before = read(f.userId, f.workspaceId, f.projectId)
        val attempts = listOf(
            KnowledgeReference(requireNotNull(otherItem.id), 1) to otherItem.values(),
            reference to original.copy(evidenceIds = original.evidenceIds + requireNotNull(evidence.id)),
        )
        attempts.forEach { (ref, next) ->
            assertThatThrownBy {
                TransactionTemplate(transactions).executeWithoutResult {
                    requireNotNull(projects.findByIdAndWorkspaceIdForUpdate(f.projectId, f.workspaceId))
                    write(f.projectId, ref, next, approval.id)
                }
            }.isInstanceOf(ProjectKnowledgeConflictException::class.java)
        }
        assertThat(read(f.userId, f.workspaceId, f.projectId)).isEqualTo(before)
        assertThat(revisions.findAllByItemIdOrderByRevision(reference.itemId)).isEmpty()
    }

    @Test
    fun `승인 트랜잭션 없이 저장 Handler를 실행하지 않습니다`() {
        assertThatThrownBy { write(f.projectId, reference, original.copy(content = "변경"), approval.id) }
            .isInstanceOf(IllegalTransactionStateException::class.java)
    }
}
