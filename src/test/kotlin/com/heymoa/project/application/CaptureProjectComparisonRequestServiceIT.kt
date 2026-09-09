package com.heymoa.project.application

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.analysis.application.AddMeetingReviewItemService
import com.heymoa.analysis.application.CreateMeetingReviewService
import com.heymoa.analysis.application.exception.MeetingReviewConflictException
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.exception.NotMeetingStarterException
import com.heymoa.project.application.dto.CaptureProjectComparisonCommand
import com.heymoa.project.application.dto.UpdateProjectCommand
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.domain.ProjectAnalysisExecution
import com.heymoa.project.domain.ProjectAnalysisPurpose
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.mockserver.MockServers
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import io.hypersistence.tsid.TSID
import okhttp3.mockwebserver.MockResponse
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class CaptureProjectComparisonRequestServiceIT(
    private val capture: CaptureProjectComparisonRequestService,
    private val createReview: CreateMeetingReviewService,
    private val addReview: AddMeetingReviewItemService,
    private val updateProject: UpdateProjectService,
    private val requests: ProjectAnalysisRequestRepository,
    private val summaries: ProjectConceptSummaryRepository,
    private val dispatch: DispatchProjectAnalysisRequestHandler,
    private val record: RecordProjectAnalysisResponseHandler,
    private val notes: NoteRepository,
    private val sessions: TranscriptionSessionRepository,
    private val segments: TranscriptSegmentRepository,
    private val fixtures: Fixtures,
    private val mapper: ObjectMapper,
) : AbstractIntegrationTest() {
    @Test
    fun `전체 회의와 검토본을 보관하고 같은 원문을 전송하며 요약 상태를 만들지 않습니다`() {
        val f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeetingBy(f.userId, Instant.now())
        notes.save(f.note)
        val session = sessions.save(TranscriptionSession.create(f.noteId, Instant.now()))
        val segment = segments.save(TranscriptSegment.create(requireNotNull(session.id), f.noteId, 1, "비교 원본", 0, 100))
        val first = createReview(f.userId, f.noteId)
        val review = addReview(f.userId, f.noteId, first.revision, ProposalKind.DECISION, "검토 중 결정")
        val id = TSID.Factory.getTsid().toString()
        val command = CaptureProjectComparisonCommand(
            f.userId, f.workspaceId, f.projectId, id, 0, 0, f.noteId, review.id, review.revision,
        )
        val body = capture(command)
        val input = mapper.readTree(body)
        assertThat(input["purpose"].textValue()).isEqualTo("COMPARISON")
        assertThat(input["inputs"]["project"]["items"]).isEmpty()
        val meeting = input["inputs"]["meeting"]
        assertThat(meeting["utterances"].single()["id"].textValue()).isEqualTo(segment.id)
        assertThat(meeting["read"]["speakerSourceSegmentIds"].isNull).isTrue()
        assertThat(meeting["read"]["applyOrderKnown"].booleanValue()).isTrue()
        assertThat(meeting["reviewSnapshot"]["id"].textValue()).isEqualTo(review.id)
        assertThat(meeting["reviewSnapshot"]["items"].single()["originalProposalRef"].isNull).isTrue()
        assertThat(summaries.findByProjectId(f.projectId)).isNull()
        updateProject(UpdateProjectCommand(f.userId, f.workspaceId, f.projectId, "프로젝트", "변경한 설명"))
        assertThat(capture(command)).isEqualTo(body)
        assertThatThrownBy { capture(command.copy(requestId = TSID.Factory.getTsid().toString())) }
            .isInstanceOf(ProjectKnowledgeConflictException::class.java)
        val runId = TSID.Factory.getTsid().toString()
        assertThatThrownBy {
            record(
                id,
                ProjectAnalysisExecution(
                    id,
                    runId,
                    f.projectId,
                    "comparison-input",
                    ProjectAnalysisPurpose.COMPARISON,
                    TSID.Factory.getTsid().toString(),
                    null,
                ),
            )
        }.isInstanceOf(ProjectKnowledgeConflictException::class.java)
        assertThat(requests.findById(id)?.runId).isNull()
        MockServers.ai.enqueue(
            MockResponse().setResponseCode(202).setHeader("Content-Type", "application/json").setBody(
                mapper.writeValueAsString(
                    mapOf(
                        "requestId" to id, "runId" to runId, "projectId" to f.projectId,
                        "noteId" to f.noteId, "inputVersion" to "comparison-input", "previousRunId" to null,
                        "purpose" to "COMPARISON", "status" to "ACCEPTED", "outcome" to "PENDING",
                        "resultVersion" to null, "error" to null,
                    ),
                ),
            ),
        )
        dispatch(id)
        val sent = requireNotNull(MockServers.ai.takeRequest(5, TimeUnit.SECONDS))
        assertThat(sent.path).isEqualTo("/internal/v1/project-analyses")
        assertThat(sent.body.readUtf8()).isEqualTo(body)
        assertThat(requests.findById(id)?.noteId).isEqualTo(f.noteId)
        assertThat(requests.findById(id)?.runId).isEqualTo(runId)
        assertThat(requests.findById(id)?.callbackBody).isNull()
        assertThat(summaries.findByProjectId(f.projectId)).isNull()
        System.getenv("APP462_COMPARISON_EXPORT_DIR")?.let { directory ->
            Files.writeString(Files.createDirectories(Path.of(directory)).resolve("comparison-meeting.json"), body)
        }
    }

    @Test
    fun `검토본 판이나 소속이 다른 요청은 저장하지 않습니다`() {
        val f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeetingBy(f.userId, Instant.now())
        notes.save(f.note)
        val review = createReview(f.userId, f.noteId)
        val command = CaptureProjectComparisonCommand(
            f.userId, f.workspaceId, f.projectId, TSID.Factory.getTsid().toString(),
            0, 0, f.noteId, review.id, review.revision,
        )
        assertThatThrownBy { capture(command.copy(reviewRevision = review.revision + 1)) }
            .isInstanceOf(MeetingReviewConflictException::class.java)
        assertThatThrownBy { capture(command.copy(reviewId = TSID.Factory.getTsid().toString())) }
            .isInstanceOf(ProjectKnowledgeConflictException::class.java)
        val peer = fixtures.user()
        fixtures.member(f.workspace, peer)
        assertThatThrownBy { capture(command.copy(requestedBy = requireNotNull(peer.id))) }
            .isInstanceOf(NotMeetingStarterException::class.java)
        val otherProject = fixtures.project(f.workspace)
        assertThatThrownBy { capture(command.copy(projectId = requireNotNull(otherProject.id))) }
            .isInstanceOf(ProjectKnowledgeConflictException::class.java)
        assertThat(requests.findById(command.requestId)).isNull()
    }

    @Test
    fun `동시 동일 접수는 최초 저장 원문으로 수렴합니다`() {
        val f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeetingBy(f.userId, Instant.now())
        notes.save(f.note)
        val review = createReview(f.userId, f.noteId)
        val command = CaptureProjectComparisonCommand(
            f.userId, f.workspaceId, f.projectId, TSID.Factory.getTsid().toString(),
            0, 0, f.noteId, review.id, review.revision,
        )
        val pool = Executors.newFixedThreadPool(2)
        val start = CountDownLatch(1)
        try {
            val work = List(2) {
                pool.submit<String> {
                    start.await()
                    capture(command)
                }
            }
            start.countDown()
            val bodies = work.map { it.get(15, TimeUnit.SECONDS) }
            assertThat(bodies[0]).isEqualTo(bodies[1])
            assertThat(requests.findById(command.requestId)?.requestBody).isEqualTo(bodies[0])
        } finally {
            pool.shutdownNow()
        }
    }
}
