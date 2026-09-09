package com.heymoa.project.application

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.analysis.application.CreateMeetingReviewService
import com.heymoa.diarization.application.DiarizationJobRepository
import com.heymoa.diarization.application.ReceiveDiarizationResultService
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.infra.pyannote.dto.DiarizationApiResult
import com.heymoa.note.application.NoteRepository
import com.heymoa.project.application.dto.CaptureProjectComparisonCommand
import com.heymoa.project.domain.ApprovedKnowledgeEvidence
import com.heymoa.project.domain.ApprovedKnowledgeItem
import com.heymoa.proposal.application.ApplyTranscriptAnalysisRunService
import com.heymoa.proposal.application.TranscriptAnalysisRunRepository
import com.heymoa.proposal.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.proposal.domain.operation.Citation
import com.heymoa.proposal.domain.operation.CreateOperation
import com.heymoa.proposal.domain.operation.ProposalDelta
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.time.Instant

class ProjectComparisonReadyExchangeIT(
    private val capture: CaptureProjectComparisonRequestService,
    private val createReview: CreateMeetingReviewService,
    private val applyRun: ApplyTranscriptAnalysisRunService,
    private val receiveSpeakers: ReceiveDiarizationResultService,
    private val jobs: DiarizationJobRepository,
    private val runs: TranscriptAnalysisRunRepository,
    private val requests: ProjectAnalysisRequestRepository,
    private val knowledge: ApprovedKnowledgeRepository,
    private val projects: ProjectRepository,
    private val notes: NoteRepository,
    private val sessions: TranscriptionSessionRepository,
    private val segments: TranscriptSegmentRepository,
    private val fixtures: Fixtures,
    private val mapper: ObjectMapper,
    private val transactions: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    @Test
    fun `실제 처리 출처와 반영 순서 및 검토 인용과 승인 근거로 비교 요청을 내보냅니다`() {
        val f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeetingBy(f.userId, Instant.now())
        notes.save(f.note)
        val session = sessions.save(TranscriptionSession.create(f.noteId, Instant.now()))
        val segment = segments.save(
            TranscriptSegment.create(requireNotNull(session.id), f.noteId, 1, "다음 회의부터 결정 근거를 남깁니다.", 0, 1000),
        )
        val segmentId = requireNotNull(segment.id)
        val runId = TSID.Factory.getTsid().toString()
        applyRun(
            ApplyTranscriptAnalysisRunCommand(
                f.noteId,
                runId,
                1,
                1,
                listOf(
                    ProposalDelta(
                        CreateOperation,
                        null,
                        ProposalKind.DECISION,
                        "결정 근거를 기록합니다.",
                        emptyList(),
                        listOf(Citation(segmentId, CitationRole.SUPPORTS, "{}")),
                        "{}",
                        "{}",
                    ),
                ),
                emptyList(),
            ),
        )
        val run = requireNotNull(runs.findById(runId))
        assertThat(run.completionOrder).isNotNull().isPositive()
        val providerId = TSID.Factory.getTsid().toString()
        jobs.save(DiarizationJob.create(f.noteId).apply { recordSubmitted(providerId, Instant.now()) })
        assertThat(
            receiveSpeakers(
                DiarizationApiResult(providerId, DiarizationApiResult.SUCCEEDED, DiarizationApiResult.Output()),
            ),
        ).isTrue()
        val review = createReview(f.userId, f.noteId)
        val evidence = knowledge.saveEvidence(
            ApprovedKnowledgeEvidence.create(f.projectId, f.noteId, segmentId, segment.text),
        )
        val item = knowledge.saveItem(
            ApprovedKnowledgeItem.create(
                f.projectId,
                ProposalKind.DECISION,
                "결정 근거를 기록합니다.",
                evidenceIds = listOf(requireNotNull(evidence.id)),
            ),
        )
        TransactionTemplate(transactions).executeWithoutResult {
            requireNotNull(projects.findByIdAndWorkspaceIdForUpdate(f.projectId, f.workspaceId)).advanceApproval(0)
        }
        val requestId = TSID.Factory.getTsid().toString()
        val body = capture(
            CaptureProjectComparisonCommand(
                f.userId, f.workspaceId, f.projectId, requestId, 0, 1, f.noteId, review.id, review.revision,
            ),
        )
        val input = mapper.readTree(body)["inputs"]
        val meeting = input["meeting"]
        val read = meeting["read"]
        assertThat(read["speakersProcessed"].booleanValue()).isTrue()
        assertThat(read["speakerSourceSegmentIds"].map { it.textValue() }).containsExactly(segmentId)
        assertThat(read["applyOrderKnown"].booleanValue()).isTrue()
        assertThat(read["applies"].single()["runId"].textValue()).isEqualTo(runId)
        assertThat(read["applies"].single()["status"].textValue()).isEqualTo("APPLIED")
        assertThat(meeting["reviewSnapshot"]["items"].single()["citations"]).hasSize(1)
        assertThat(input["project"]["items"].single()["reference"]["itemId"].textValue()).isEqualTo(item.id)
        assertThat(input["project"]["evidence"].single()["segmentId"].textValue()).isEqualTo(segmentId)
        assertThat(requests.findById(requestId)?.requestBody).isEqualTo(body)
        System.getenv("APP462_READY_COMPARISON_EXPORT_DIR")?.let { directory ->
            val root = Files.createDirectories(Path.of(directory))
            Files.writeString(root.resolve("request.json"), body)
            Files.writeString(
                root.resolve("manifest.json"),
                mapper.writerWithDefaultPrettyPrinter().writeValueAsString(
                    mapOf(
                        "requestId" to requestId,
                        "projectId" to f.projectId,
                        "noteId" to f.noteId,
                        "sha256" to
                            MessageDigest.getInstance("SHA-256").digest(body.toByteArray()).joinToString("") {
                                "%02x".format(it)
                            },
                        "runId" to runId,
                        "completionOrder" to run.completionOrder,
                        "speakerSourceSegmentIds" to listOf(segmentId),
                        "speakerResult" to "실제 빈 turn 결과를 수신해 전체 전사를 읽고 null 매핑과 성공을 함께 저장했습니다.",
                        "approvedItemId" to item.id,
                        "evidenceId" to evidence.id,
                    ),
                ),
            )
        }
    }
}
