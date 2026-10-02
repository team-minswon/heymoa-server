package com.heymoa.project.application

import com.heymoa.analysis.application.AddMeetingReviewItemService
import com.heymoa.analysis.application.MeetingReviewRepository
import com.heymoa.analysis.application.UpdateMeetingReviewItemService
import com.heymoa.analysis.application.dto.UpdateMeetingReviewItemCommand
import com.heymoa.analysis.application.exception.MeetingReviewConfirmedException
import com.heymoa.note.application.NoteRepository
import com.heymoa.project.application.dto.ApproveMeetingReviewCommand
import com.heymoa.project.application.dto.MeetingApprovalResult
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.MeetingApprovedItem
import com.heymoa.project.infra.persistence.MeetingApprovalJpaRepository
import com.heymoa.project.infra.persistence.ProjectTaskJpaRepository
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.runConcurrently
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class MeetingApprovalStorageIT(
    private val record: RecordMeetingApprovalHandler,
    private val basisHandler: ReadMeetingApprovalBasisHandler,
    private val approvals: MeetingApprovalJpaRepository,
    private val projects: ProjectRepository,
    private val reviews: MeetingReviewRepository,
    private val tasks: ProjectTaskJpaRepository,
    private val add: AddMeetingReviewItemService,
    private val update: UpdateMeetingReviewItemService,
    private val notes: NoteRepository,
    private val fixtures: Fixtures,
    private val transactions: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    private lateinit var f: MemberWithNote
    private lateinit var command: ApproveMeetingReviewCommand
    private lateinit var reviewItem: KnowledgeReference

    @BeforeEach
    fun prepare() {
        f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeeting(Instant.now())
        notes.save(f.note)
        val empty = fixtures.meetingReview(f.noteId)
        val review = add(f.userId, f.noteId, empty.revision, ProposalKind.INSIGHT, "사람의 검토 항목")
        reviewItem = KnowledgeReference(review.items.single().itemId, 1)
        command = ApproveMeetingReviewCommand(
            f.userId,
            f.noteId,
            id(),
            review.id,
            review.revision,
            "선택한 승인 요청",
        )
    }

    @Test
    fun `최초 저장과 동일 요청은 같은 결과이며 이후 프로젝트 판 변경도 응답을 바꾸지 않습니다`() {
        val result = save()
        assertThat(result.approvalVersion).isEqualTo(1)
        assertThat(result.items).containsExactly(MeetingApprovedItem(reviewItem, reviewItem))
        TransactionTemplate(transactions).executeWithoutResult {
            requireNotNull(projects.findByIdAndWorkspaceIdForUpdate(f.projectId, f.workspaceId)).advanceApproval()
        }
        TransactionTemplate(transactions).executeWithoutResult {
            assertThat(basisHandler.replay(command)).isEqualTo(result)
        }
        assertThat(approvals.findByNoteId(f.noteId)?.approvalVersion).isEqualTo(result.approvalVersion)
        assertThat(approvals.count()).isEqualTo(1)
    }

    @Test
    fun `확정한 검토본은 항목 추가와 기존 항목 수정을 모두 거절합니다`() {
        save()
        assertThatThrownBy { add(f.userId, f.noteId, command.reviewRevision, ProposalKind.INSIGHT, "추가") }
            .isInstanceOf(MeetingReviewConfirmedException::class.java)
        assertThatThrownBy {
            update(
                f.userId,
                f.noteId,
                reviewItem.itemId,
                UpdateMeetingReviewItemCommand(command.reviewRevision, 1, content = "확정 뒤 변경"),
            )
        }.isInstanceOf(MeetingReviewConfirmedException::class.java)
        assertThat(reviews.findByNoteId(f.noteId)?.items?.single()?.content).isEqualTo("사람의 검토 항목")
    }

    @Test
    fun `다른 요청 ID의 재확정과 같은 ID의 본문 변경은 거절합니다`() {
        save()
        listOf(command.copy(requestId = id()), command.copy(requestBody = "다른 승인 선택")).forEach { other ->
            assertThatThrownBy {
                TransactionTemplate(transactions).executeWithoutResult { basisHandler.replay(other) }
            }.isInstanceOf(ProjectKnowledgeConflictException::class.java)
        }
        assertThat(approvals.count()).isEqualTo(1)
    }

    /**
     * 권한이 「회의 시작자」에서 「워크스페이스 멤버」로 넓어져 여기서 403 이 안 난다. 대신
     * **요청 동일성 검사**가 남아 재전송을 막는다 — 저장된 승인과 다른 요청자는 같은 요청이
     * 아니다. 권한 게이트가 가려서 안 보이던 자리이고, 이제 이것이 유일한 방어다.
     */
    @Test
    fun `재전송이 저장된 요청과 다르면 거절합니다`() {
        save()
        val peer = fixtures.addMember(f.workspace)

        assertThatThrownBy {
            TransactionTemplate(transactions).executeWithoutResult {
                basisHandler.replay(command.copy(requestedBy = requireNotNull(peer.id)))
            }
        }.isInstanceOf(ProjectKnowledgeConflictException::class.java)
    }

    @Test
    fun `실제 저장 후 실패하면 승인 기록 할 일 프로젝트 판과 확정 표시가 모두 롤백됩니다`() {
        assertThatThrownBy {
            TransactionTemplate(transactions).executeWithoutResult {
                record(command)
                approvals.flush()
                throw ProjectKnowledgeConflictException()
            }
        }.isInstanceOf(ProjectKnowledgeConflictException::class.java)
        assertThat(approvals.count()).isZero()
        assertThat(tasks.count()).isZero()
        assertThat(reviews.findByNoteId(f.noteId)?.approvalId).isNull()
        assertThat(projects.findByIdAndWorkspaceId(f.projectId, f.workspaceId)?.approvalVersion).isZero()
        assertThat(save().approvalVersion).isEqualTo(1)
    }

    @Test
    fun `서로 다른 최초 요청이 경합하면 회의 하나만 확정됩니다`() {
        val results = runConcurrently(
            { TransactionTemplate(transactions).executeWithoutResult { record(command) } },
            { TransactionTemplate(transactions).executeWithoutResult { record(command.copy(requestId = id())) } },
        )

        assertThat(results.count { it.isSuccess }).isEqualTo(1)
        assertThat(results.single { it.isFailure }.exceptionOrNull())
            .isInstanceOf(ProjectKnowledgeConflictException::class.java)
        assertThat(approvals.count()).isEqualTo(1)
    }

    private fun save() = requireNotNull(TransactionTemplate(transactions).execute { record(command) })

    /** 확정 트랜잭션의 저장 부분만 흉내 낸다. 분석 결과 대조는 [ApproveMeetingReviewServiceIT] 가 본다. */
    private fun record(request: ApproveMeetingReviewCommand): MeetingApprovalResult {
        basisHandler.replay(request)?.let { return it }
        val project = requireNotNull(projects.findByIdAndWorkspaceIdForUpdate(f.projectId, f.workspaceId))
        val review = requireNotNull(reviews.findByNoteIdForUpdate(f.noteId))
        return record(project, review, request.requestId, f.userId, request.requestBody) { approvalId ->
            fixtures.task(f.projectId, "승인한 할 일", approvalId = approvalId)
        }
    }

    private fun id() = TSID.Factory.getTsid().toString()
}
