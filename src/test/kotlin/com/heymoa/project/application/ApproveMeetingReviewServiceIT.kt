package com.heymoa.project.application

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.analysis.application.MeetingReviewRepository
import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.note.application.NoteRepository
import com.heymoa.project.application.ProjectKnowledgeQueryDao
import com.heymoa.project.application.dto.ApproveMeetingReviewCommand
import com.heymoa.project.application.dto.CaptureProjectComparisonCommand
import com.heymoa.project.application.dto.KnowledgeReferenceType
import com.heymoa.project.application.dto.MeetingApprovalBasisCommand
import com.heymoa.project.application.dto.MeetingApprovalReference
import com.heymoa.project.application.dto.MeetingApprovalRelation
import com.heymoa.project.application.dto.ProjectApprovalAddition
import com.heymoa.project.application.dto.ProjectApprovalEffects
import com.heymoa.project.application.dto.ProjectApprovalSupport
import com.heymoa.project.application.dto.ProjectApprovalUpdate
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.domain.ApprovedKnowledgeEvidence
import com.heymoa.project.domain.ApprovedKnowledgeItem
import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.KnowledgeTaskStatus
import com.heymoa.project.domain.MeetingApproval
import com.heymoa.project.infra.persistence.ApprovedKnowledgeRelationJpaRepository
import com.heymoa.project.infra.persistence.MeetingApprovalJpaRepository
import com.heymoa.project.presentation.api.ProjectAnalysisCallbackReader
import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

class ApproveMeetingReviewServiceIT(
    private val approve: ApproveMeetingReviewService,
    private val capture: CaptureProjectComparisonRequestService,
    private val receive: ReceiveProjectComparisonCallbackService,
    private val callbackReader: ProjectAnalysisCallbackReader,
    private val knowledge: ApprovedKnowledgeRepository,
    private val knowledgeView: ProjectKnowledgeQueryDao,
    private val relations: ApprovedKnowledgeRelationJpaRepository,
    private val approvals: MeetingApprovalJpaRepository,
    private val projects: ProjectRepository,
    private val reviews: MeetingReviewRepository,
    private val notes: NoteRepository,
    private val sessions: TranscriptionSessionRepository,
    private val segments: TranscriptSegmentRepository,
    private val fixtures: Fixtures,
    private val mapper: ObjectMapper,
    private val transactions: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    private lateinit var f: MemberWithNote
    private lateinit var approval: MeetingApproval
    private lateinit var segmentIds: List<String>
    private lateinit var existing: KnowledgeReference
    private lateinit var action: KnowledgeReference
    private lateinit var mention: KnowledgeReference
    private lateinit var basis: MeetingApprovalBasisCommand

    @BeforeEach
    fun prepare() {
        f = fixtures.memberWithNote()
        approval = fixtures.meetingApproval(f, fixtures.note(f.project, "이전 회의"))
        f.note.startMeetingBy(f.userId)
        f.note.endMeetingBy(f.userId, Instant.now())
        notes.save(f.note)
        val session = sessions.save(TranscriptionSession.create(f.noteId, Instant.now()))
        segmentIds = (1..2).map { n ->
            requireNotNull(
                segments.save(
                    TranscriptSegment.create(
                        requireNotNull(session.id),
                        f.noteId,
                        n.toLong(),
                        "발언 $n",
                        n * 100L,
                        n * 100L + 99,
                    ),
                ).id,
            )
        }
        val evidence = knowledge.saveEvidence(
            ApprovedKnowledgeEvidence.create(f.projectId, approval.id, f.noteId, segmentIds[0], "발언 1"),
        )
        val item = knowledge.saveItem(
            ApprovedKnowledgeItem.create(
                f.projectId,
                ProposalKind.DECISION,
                "기존 결정",
                evidenceIds = listOf(requireNotNull(evidence.id)),
            ),
        )
        existing = KnowledgeReference(requireNotNull(item.id), 1)
        TransactionTemplate(transactions).executeWithoutResult {
            requireNotNull(projects.findByIdAndWorkspaceIdForUpdate(f.projectId, f.workspaceId)).advanceApproval(0)
        }
        val review = reviews.save(
            MeetingReview.create(
                f.noteId,
                listOf(
                    item(ProposalKind.ACTION_ITEM, "새 업무", segmentIds[0], true),
                    item(ProposalKind.INSIGHT, "기존 결정 재언급", segmentIds[1], true),
                    item(ProposalKind.INSIGHT, "제외한 항목", segmentIds[1], false),
                ),
            ),
        )
        fixtures.meetingAnalysis(f.note, f.userId, review.revision)
        action = KnowledgeReference(review.items[0].itemId, 1)
        mention = KnowledgeReference(review.items[1].itemId, 1)
        val comparisonId = id()
        basis = MeetingApprovalBasisCommand(
            f.userId, f.workspaceId, f.projectId, f.noteId, 0, 1, requireNotNull(review.id), review.revision,
            comparisonId, id(), id(),
        )
        capture(
            CaptureProjectComparisonCommand(
                f.userId, f.workspaceId, f.projectId, comparisonId, 0, 1, f.noteId,
                basis.reviewId, basis.reviewRevision,
            ),
        )
        val callback = mapper.writeValueAsString(
            mapOf(
                "requestId" to comparisonId, "runId" to basis.comparisonRunId, "projectId" to f.projectId,
                "noteId" to f.noteId, "inputVersion" to "synthetic-input", "previousRunId" to null,
                "purpose" to "COMPARISON", "status" to "TERMINAL", "outcome" to "SUCCEEDED",
                "resultVersion" to basis.comparisonResultVersion,
                "result" to mapOf(
                    "relations" to emptyList<Any>(),
                    "updates" to emptyList<Any>(),
                    "additions" to emptyList<Any>(),
                    "limitations" to emptyList<Any>(),
                    "unresolved" to emptyList<Any>(),
                ),
                "error" to null,
            ),
        )
        val received = callbackReader.read(callback) as ProjectAnalysisCallbackReader.Callback.Comparison
        receive(comparisonId, received.command)
    }

    @Test
    fun `최초 승인은 근거 항목 효과 관계 기록을 함께 쓰고 같은 요청은 같은 결과로 수렴합니다`() {
        val command = command(
            additions = listOf(ProjectApprovalAddition(support(action, segmentIds[0]), "담당 원문", null)),
            updates = listOf(mentionUpdate()),
            relations = listOf(relation(review(action), approved(existing), listOf(segmentIds[0]))),
        )
        val result = approve(command)
        assertThat(result.approvalVersion).isEqualTo(2)
        assertThat(result.evidenceIds).hasSize(2)
        val createdRef = result.items.single { it.review == action }.approved
        val created = requireNotNull(knowledge.findItem(f.projectId, createdRef.itemId))
        assertThat(created.kind).isEqualTo(ProposalKind.ACTION_ITEM)
        assertThat(created.taskStatus).isEqualTo(KnowledgeTaskStatus.OPEN)
        assertThat(created.assigneeText).isEqualTo("담당 원문")
        assertThat(created.evidenceIds).hasSize(1)
        val revised = requireNotNull(knowledge.findItem(f.projectId, existing.itemId))
        assertThat(revised.revision).isEqualTo(2)
        assertThat(revised.evidenceIds).hasSize(2)
        assertThat(result.items.single { it.review == mention }.approved).isEqualTo(existing.copy(revision = 2))
        val relation = knowledgeView.relations(f.projectId).single { it.id == result.relationIds.single() }
        assertThat(relation.source).isEqualTo(result.items.single { it.review == action }.approved)
        assertThat(relation.target).isEqualTo(existing.copy(revision = 2))
        assertThat(relation.current).isTrue()
        assertThat(relation.evidence).containsExactly(created.evidenceIds.single())
        assertThat(reviews.findByNoteId(f.noteId)?.approvalId).isEqualTo(command.requestId)
        assertThat(projects.findByIdAndWorkspaceId(f.projectId, f.workspaceId)?.approvalVersion).isEqualTo(2)
        assertThat(approve(command)).isEqualTo(result)
        assertThat(approvals.findByNoteId(f.noteId)).isNotNull()
    }

    @Test
    fun `효과로 흡수된 검토 항목과 그 대상 사이의 재언급 관계는 저장하지 않고 승인합니다`() {
        val result = approve(
            command(
                additions = listOf(ProjectApprovalAddition(support(action, segmentIds[0]), null, null)),
                updates = listOf(mentionUpdate()),
                relations = listOf(relation(review(mention), approved(existing), listOf(segmentIds[1]))),
            ),
        )
        assertThat(result.approvalVersion).isEqualTo(2)
        assertThat(result.relationIds).isEmpty()
        assertThat(result.items.single { it.review == mention }.approved).isEqualTo(existing.copy(revision = 2))
        assertThat(relations.count()).isZero()
        assertThat(approvals.findByNoteId(f.noteId)).isNotNull()
    }

    @Test
    fun `해소한 뒤 양 끝이 같은 승인 항목인 관계는 거절하고 전체를 롤백합니다`() {
        assertThatThrownBy {
            approve(
                command(
                    additions = listOf(ProjectApprovalAddition(support(action, segmentIds[0]), null, null)),
                    updates = listOf(mentionUpdate()),
                    relations = listOf(relation(approved(existing), approved(existing), emptyList())),
                ),
            )
        }.isInstanceOf(ProjectKnowledgeConflictException::class.java)
        assertThat(requireNotNull(knowledge.findItem(f.projectId, existing.itemId)).revision).isEqualTo(1)
        assertThat(approvals.findByNoteId(f.noteId)).isNull()
    }

    @Test
    fun `포함된 검토 항목의 판정이 빠지거나 겹치면 아무것도 쓰지 않습니다`() {
        val missing = command(additions = listOf(ProjectApprovalAddition(support(action, segmentIds[0]), null, null)))
        val duplicated = command(
            additions = listOf(
                ProjectApprovalAddition(support(action, segmentIds[0]), null, null),
                ProjectApprovalAddition(support(mention, segmentIds[1]), null, null),
            ),
            updates = listOf(mentionUpdate()),
        )
        listOf(missing, duplicated).forEach {
            assertThatThrownBy { approve(it) }.isInstanceOf(ProjectKnowledgeConflictException::class.java)
        }
        assertThat(approvals.findByNoteId(f.noteId)).isNull()
        assertThat(reviews.findByNoteId(f.noteId)?.approvalId).isNull()
        assertThat(projects.findByIdAndWorkspaceId(f.projectId, f.workspaceId)?.approvalVersion).isEqualTo(1)
    }

    @Test
    fun `회의 원본에 없는 인용과 만들지 않은 검토 끝점은 거절하고 전체를 롤백합니다`() {
        val foreignCitation = command(
            additions = listOf(ProjectApprovalAddition(support(action, id()), null, null)),
            updates = listOf(mentionUpdate()),
        )
        val unresolvedEndpoint = command(
            additions = listOf(ProjectApprovalAddition(support(action, segmentIds[0]), null, null)),
            updates = listOf(mentionUpdate()),
            relations = listOf(relation(review(mention.copy(revision = 7)), approved(existing), emptyList())),
        )
        listOf(foreignCitation, unresolvedEndpoint).forEach {
            assertThatThrownBy { approve(it) }.isInstanceOf(ProjectKnowledgeConflictException::class.java)
        }
        assertThat(relations.count()).isZero()
        assertThat(requireNotNull(knowledge.findItem(f.projectId, existing.itemId)).revision).isEqualTo(1)
        assertThat(approvals.findByNoteId(f.noteId)).isNull()
    }

    private fun command(
        additions: List<ProjectApprovalAddition> = emptyList(),
        updates: List<ProjectApprovalUpdate> = emptyList(),
        relations: List<MeetingApprovalRelation> = emptyList(),
        requestId: String = id(),
    ) = ApproveMeetingReviewCommand(basis, requestId, "선택 본문", relations, ProjectApprovalEffects(updates, additions))

    private fun support(review: KnowledgeReference, segmentId: String) =
        ProjectApprovalSupport(review, listOf(segmentId))

    private fun mentionUpdate() =
        ProjectApprovalUpdate(existing, listOf(support(mention, segmentIds[1])), null, null, null, null, null)
    private fun review(reference: KnowledgeReference) =
        MeetingApprovalReference(KnowledgeReferenceType.REVIEW, reference)
    private fun approved(reference: KnowledgeReference) =
        MeetingApprovalReference(KnowledgeReferenceType.APPROVED, reference)

    private fun relation(source: MeetingApprovalReference, target: MeetingApprovalReference, citations: List<String>) =
        MeetingApprovalRelation(source, target, "DEPENDS_ON", "의존", 1, "회의에서 확인", null, citations, emptyList())

    private fun item(kind: ProposalKind, content: String, segmentId: String, included: Boolean) = MeetingReviewItem(
        id(),
        1,
        kind,
        content,
        included,
        listOf(ReviewCitation(segmentId, CitationRole.SUPPORTS)),
        null,
        f.userId,
    )

    private fun id() = TSID.Factory.getTsid().toString()
}
