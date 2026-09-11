package com.heymoa.project.application

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import com.heymoa.analysis.application.AddMeetingReviewItemService
import com.heymoa.analysis.application.CreateMeetingReviewService
import com.heymoa.analysis.application.exception.MeetingReviewConflictException
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.exception.NotMeetingStarterException
import com.heymoa.project.application.dto.CaptureProjectComparisonCommand
import com.heymoa.project.application.dto.MeetingApprovalBasisCommand
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectKnowledgeUnavailableException
import com.heymoa.project.presentation.api.ProjectAnalysisCallbackReader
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
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.IllegalTransactionStateException
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

class ReadMeetingApprovalBasisHandlerIT(
    private val basis: ReadMeetingApprovalBasisHandler,
    private val capture: CaptureProjectComparisonRequestService,
    private val createReview: CreateMeetingReviewService,
    private val addReview: AddMeetingReviewItemService,
    private val receive: ReceiveProjectComparisonCallbackService,
    private val callbackReader: ProjectAnalysisCallbackReader,
    private val requests: ProjectAnalysisRequestRepository,
    private val notes: NoteRepository,
    private val sessions: TranscriptionSessionRepository,
    private val segments: TranscriptSegmentRepository,
    private val fixtures: Fixtures,
    private val mapper: ObjectMapper,
    private val jdbc: JdbcTemplate,
    private val transactions: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    private lateinit var f: MemberWithNote
    private lateinit var command: MeetingApprovalBasisCommand
    private lateinit var callback: String
    private lateinit var requestBody: String

    @BeforeEach
    fun prepare() {
        f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeetingBy(f.userId, Instant.now())
        notes.save(f.note)
        val review = createReview(f.userId, f.noteId)
        fixtures.meetingAnalysis(f.note, f.userId, review.revision)
        command = MeetingApprovalBasisCommand(
            f.userId, f.workspaceId, f.projectId, f.noteId, 0, 0, review.id, review.revision,
            TSID.Factory.getTsid().toString(), TSID.Factory.getTsid().toString(), TSID.Factory.getTsid().toString(),
        )
        requestBody = capture(
            CaptureProjectComparisonCommand(
                f.userId, f.workspaceId, f.projectId, command.comparisonRequestId, 0, 0,
                f.noteId, review.id, review.revision,
            ),
        )
        callback = mapper.writeValueAsString(
            mapOf(
                "requestId" to command.comparisonRequestId,
                "runId" to command.comparisonRunId,
                "projectId" to f.projectId,
                "noteId" to f.noteId,
                "inputVersion" to "synthetic-empty-input",
                "previousRunId" to null,
                "purpose" to "COMPARISON",
                "status" to "TERMINAL",
                "outcome" to "SUCCEEDED",
                "resultVersion" to command.comparisonResultVersion,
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
        receive(
            command.comparisonRequestId,
            (callbackReader.read(callback) as ProjectAnalysisCallbackReader.Callback.Comparison).command,
        )
    }

    @Test
    fun `같은 원본과 명시한 결과 판을 확인해도 승인 데이터를 쓰지 않습니다`() {
        transaction().executeWithoutResult {
            val result = basis(command)
            assertThat(result.project.approvalVersion).isZero()
            assertThat(result.review.id).isEqualTo(command.reviewId)
            assertThat(result.comparison.callbackBody).isEqualTo(callback)
        }
        val written = listOf("project_tasks", "knowledge_relations").map {
            jdbc.queryForObject("SELECT count(*) FROM $it WHERE project_id=?", Long::class.java, f.projectId)
        }
        assertThat(written).containsOnly(0L)
        assertThat(
            jdbc.queryForObject(
                "SELECT approval_id FROM meeting_reviews WHERE id=?",
                String::class.java,
                command.reviewId,
            ),
        ).isNull()
        assertThat(requests.findById(command.comparisonRequestId)?.requestBody).isEqualTo(requestBody)
    }

    @Test
    fun `검토본과 프로젝트 판 및 명시한 실행 결과 판이 다른 승인을 거부합니다`() {
        val conflicts = listOf(
            command.copy(descriptionRevision = 1),
            command.copy(approvalVersion = 1),
            command.copy(reviewId = TSID.Factory.getTsid().toString()),
            command.copy(comparisonRequestId = TSID.Factory.getTsid().toString()),
            command.copy(comparisonRunId = TSID.Factory.getTsid().toString()),
            command.copy(comparisonResultVersion = TSID.Factory.getTsid().toString()),
        )
        conflicts.forEach { changed ->
            assertThatThrownBy { transaction().executeWithoutResult { basis(changed) } }
                .isInstanceOf(ProjectKnowledgeConflictException::class.java)
        }
        addReview(f.userId, f.noteId, command.reviewRevision, ProposalKind.INSIGHT, "사람이 추가한 검토 항목")
        assertThatThrownBy { transaction().executeWithoutResult { basis(command) } }
            .isInstanceOf(MeetingReviewConflictException::class.java)
    }

    @Test
    fun `같은 검토본 판이라도 전사 원본이 추가되면 성공 결과를 승격하지 않습니다`() {
        val session = sessions.save(TranscriptionSession.create(f.noteId, Instant.now()))
        segments.save(TranscriptSegment.create(requireNotNull(session.id), f.noteId, 1, "비교 후 추가된 원본", 0, 100))
        assertThatThrownBy { transaction().executeWithoutResult { basis(command) } }
            .isInstanceOf(ProjectKnowledgeConflictException::class.java)
        assertThat(requests.findById(command.comparisonRequestId)?.callbackBody).isEqualTo(callback)
    }

    @Test
    fun `전송 주소만 달라졌을 때는 입력 원본 변경으로 판단하지 않습니다`() {
        val changed = (
            mapper.readTree(
                requestBody,
            ) as ObjectNode
            ).put("callbackUrl", "https://callback.invalid/previous")
        jdbc.update(
            "UPDATE project_analysis_requests SET request_body=? WHERE id=?",
            changed.toString(),
            command.comparisonRequestId,
        )
        transaction().executeWithoutResult { basis(command) }
    }

    @Test
    fun `참석자에게 회의 시작자의 승인 권한을 주지 않습니다`() {
        val peer = fixtures.addMember(f.workspace)
        assertThatThrownBy {
            transaction().executeWithoutResult { basis(command.copy(requestedBy = requireNotNull(peer.id))) }
        }.isInstanceOf(NotMeetingStarterException::class.java)
    }

    @Test
    fun `미수신 실패 및 손상된 결과를 승인 근거로 사용하지 않습니다`() {
        jdbc.update("UPDATE project_analysis_requests SET callback_body=NULL WHERE id=?", command.comparisonRequestId)
        assertThatThrownBy { transaction().executeWithoutResult { basis(command) } }
            .isInstanceOf(ProjectKnowledgeConflictException::class.java)
        val failed = (mapper.readTree(callback) as ObjectNode).put("outcome", "FAILED")
            .putNull("resultVersion").putNull("result")
        failed.putObject("error").put("code", "NOT_READY").put("message", "합성 실패")
        jdbc.update(
            "UPDATE project_analysis_requests SET callback_body=? WHERE id=?",
            failed.toString(),
            command.comparisonRequestId,
        )
        assertThatThrownBy { transaction().executeWithoutResult { basis(command) } }
            .isInstanceOf(ProjectKnowledgeConflictException::class.java)
        jdbc.update(
            "UPDATE project_analysis_requests SET callback_body=? WHERE id=?",
            "invalid JSON",
            command.comparisonRequestId,
        )
        assertThatThrownBy { transaction().executeWithoutResult { basis(command) } }
            .isInstanceOf(ProjectKnowledgeUnavailableException::class.java)
        val numericStatus = (mapper.readTree(callback) as ObjectNode).put("status", 0)
        jdbc.update(
            "UPDATE project_analysis_requests SET callback_body=? WHERE id=?",
            numericStatus.toString(),
            command.comparisonRequestId,
        )
        assertThatThrownBy { transaction().executeWithoutResult { basis(command) } }
            .isInstanceOf(ProjectKnowledgeUnavailableException::class.java)
        val missing = (mapper.readTree(callback) as ObjectNode).apply { remove("error") }
        jdbc.update(
            "UPDATE project_analysis_requests SET callback_body=? WHERE id=?",
            missing.toString(),
            command.comparisonRequestId,
        )
        assertThatThrownBy { transaction().executeWithoutResult { basis(command) } }
            .isInstanceOf(ProjectKnowledgeUnavailableException::class.java)
    }

    @Test
    fun `근거 확인 뒤에도 상위 트랜잭션이 끝날 때까지 검토 편집 잠금을 유지합니다`() {
        val pool = Executors.newSingleThreadExecutor()
        val started = CountDownLatch(1)
        lateinit var editing: Future<Long>
        try {
            transaction().executeWithoutResult {
                basis(command)
                editing = pool.submit<Long> {
                    started.countDown()
                    addReview(f.userId, f.noteId, command.reviewRevision, ProposalKind.INSIGHT, "동시 편집").revision
                }
                assertThat(started.await(5, TimeUnit.SECONDS)).isTrue()
                assertThatThrownBy {
                    editing.get(200, TimeUnit.MILLISECONDS)
                }.isInstanceOf(TimeoutException::class.java)
            }
            assertThat(editing.get(10, TimeUnit.SECONDS)).isEqualTo(command.reviewRevision + 1)
            assertThatThrownBy { transaction().executeWithoutResult { basis(command) } }
                .isInstanceOf(MeetingReviewConflictException::class.java)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `상위 트랜잭션 없이 승인 근거를 잠그지 않습니다`() {
        assertThatThrownBy { basis(command) }.isInstanceOf(IllegalTransactionStateException::class.java)
    }

    private fun transaction() = TransactionTemplate(transactions).apply {
        isolationLevel = TransactionDefinition.ISOLATION_REPEATABLE_READ
    }
}
