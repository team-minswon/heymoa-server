package com.heymoa.project.application

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.analysis.application.CreateMeetingReviewService
import com.heymoa.analysis.application.MeetingReviewRepository
import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.diarization.application.DiarizationJobRepository
import com.heymoa.diarization.application.ReceiveDiarizationResultService
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.infra.pyannote.dto.DiarizationApiResult
import com.heymoa.note.application.NoteRepository
import com.heymoa.project.application.dto.CaptureProjectComparisonCommand
import com.heymoa.project.domain.KnowledgeEndpoint
import com.heymoa.project.domain.KnowledgeEndpointKind
import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.KnowledgeTaskStatus
import com.heymoa.project.domain.ProjectTaskRevision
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
    private val readKnowledge: ReadProjectKnowledgeService,
    private val createReview: CreateMeetingReviewService,
    private val applyRun: ApplyTranscriptAnalysisRunService,
    private val receiveSpeakers: ReceiveDiarizationResultService,
    private val jobs: DiarizationJobRepository,
    private val runs: TranscriptAnalysisRunRepository,
    private val requests: ProjectAnalysisRequestRepository,
    private val reviews: MeetingReviewRepository,
    private val knowledge: ProjectKnowledgeRepository,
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
        fun advanceApproval(expected: Long) = TransactionTemplate(transactions).executeWithoutResult {
            requireNotNull(
                projects.findByIdAndWorkspaceIdForUpdate(f.projectId, f.workspaceId),
            ).advanceApproval(expected)
        }
        // 이전 회의가 확정한 노드 하나. 근거는 그 회의의 발화입니다.
        val previous = fixtures.note(f.project, "이전 회의")
        val previousId = requireNotNull(previous.id)
        val approval = fixtures.meetingApproval(f, previous)
        val previousSession = sessions.save(TranscriptionSession.create(previousId, Instant.now()))
        val previousSegment = segments.save(
            TranscriptSegment.create(requireNotNull(previousSession.id), previousId, 1, "결정 근거를 기록하기로 했습니다.", 0, 1000),
        )
        val previousSegmentId = requireNotNull(previousSegment.id)
        val nodeItem = MeetingReviewItem(
            TSID.Factory.getTsid().toString(),
            1,
            ProposalKind.DECISION,
            "결정 근거를 기록합니다.",
            true,
            listOf(ReviewCitation(previousSegmentId, CitationRole.SUPPORTS)),
            null,
            null,
        )
        reviews.save(MeetingReview.create(previousId, listOf(nodeItem)).apply { approve(approval.id) })
        val node = KnowledgeReference(nodeItem.itemId, nodeItem.revision)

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
        advanceApproval(0)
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
        assertThat(input["project"]["items"].single()["reference"]["itemId"].textValue()).isEqualTo(node.itemId)
        assertThat(
            input["project"]["items"].single()["evidence"].map {
                it.textValue()
            },
        ).containsExactly(previousSegmentId)
        val evidence = input["project"]["evidence"].single()
        assertThat(evidence["id"].textValue()).isEqualTo(previousSegmentId)
        assertThat(evidence["segmentId"].textValue()).isEqualTo(previousSegmentId)
        assertThat(evidence["noteId"].textValue()).isEqualTo(previousId)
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
                        "sha256" to sha256(body),
                        "runId" to runId,
                        "completionOrder" to run.completionOrder,
                        "speakerSourceSegmentIds" to listOf(segmentId),
                        "speakerResult" to "실제 빈 turn 결과를 수신해 전체 전사를 읽고 null 매핑과 성공을 함께 저장했습니다.",
                        "approvedItemId" to node.itemId,
                        "evidenceId" to previousSegmentId,
                    ),
                ),
            )
        }

        // 할 일은 판이 오르고, 할 일에 걸린 관계는 저장된 끝점 판 없이 조회 시점의 현재 판을 가리킵니다.
        val task = fixtures.task(f.projectId, "결정 근거 양식을 만듭니다.", approvalId = approval.id)
        val taskId = requireNotNull(task.id)
        val relation = fixtures.knowledgeRelation(
            f.projectId,
            approval.id,
            KnowledgeEndpoint(KnowledgeEndpointKind.NODE, node.itemId),
            KnowledgeEndpoint(KnowledgeEndpointKind.TASK, taskId),
            "CONTEXT_FOR",
        )
        advanceApproval(1)
        val beforeReference = KnowledgeReference(taskId, task.revision)
        val beforeRequestId = TSID.Factory.getTsid().toString()
        val beforeBody = capture(
            CaptureProjectComparisonCommand(
                f.userId, f.workspaceId, f.projectId, beforeRequestId, 0, 2, f.noteId, review.id, review.revision,
            ),
        )
        val beforeKnowledge = readKnowledge(f.userId, f.workspaceId, f.projectId, 2)
        val afterReference = requireNotNull(
            TransactionTemplate(transactions).execute {
                val project = requireNotNull(projects.findByIdAndWorkspaceIdForUpdate(f.projectId, f.workspaceId))
                val changed = requireNotNull(knowledge.findTask(f.projectId, taskId))
                assertThat(
                    changed.revise(
                        beforeReference.revision,
                        changed.values().copy(taskStatus = KnowledgeTaskStatus.COMPLETED),
                        Instant.now(),
                        approval.id,
                    ),
                ).isTrue()
                knowledge.saveTaskRevision(ProjectTaskRevision.byApproval(changed, requireNotNull(approval.id)))
                project.advanceApproval(2)
                KnowledgeReference(taskId, changed.revision)
            },
        )
        val afterRequestId = TSID.Factory.getTsid().toString()
        val afterBody = capture(
            CaptureProjectComparisonCommand(
                f.userId, f.workspaceId, f.projectId, afterRequestId, 0, 3, f.noteId, review.id, review.revision,
            ),
        )
        val afterKnowledge = readKnowledge(f.userId, f.workspaceId, f.projectId, 3)
        assertThat(afterReference.revision).isEqualTo(2)
        assertThat(afterKnowledge.relations.single())
            .isEqualTo(beforeKnowledge.relations.single().copy(target = afterReference))
        val afterInput = mapper.readTree(afterBody)["inputs"]
        assertThat(afterInput["meeting"]).isEqualTo(mapper.readTree(beforeBody)["inputs"]["meeting"])
        assertThat(afterInput["project"]["approvalVersion"].longValue()).isEqualTo(3)
        assertThat(afterInput["project"]["relations"].single()["target"]["revision"].longValue())
            .isEqualTo(afterReference.revision)
        assertThat(
            afterInput["project"]["items"].single {
                it["reference"]["itemId"].textValue() == taskId
            }["reference"]["revision"]
                .longValue(),
        ).isEqualTo(afterReference.revision)
        assertThat(requests.findById(afterRequestId)?.requestBody).isEqualTo(afterBody)
        assertThat(requests.findById(beforeRequestId)?.requestBody).isEqualTo(beforeBody)
        System.getenv("APP462_REVISION_COMPARISON_EXPORT_DIR")?.let { directory ->
            val root = Files.createDirectories(Path.of(directory))
            Files.writeString(root.resolve("request.json"), afterBody)
            Files.writeString(root.resolve("before-request.json"), beforeBody)
            Files.writeString(
                root.resolve("manifest.json"),
                mapper.writerWithDefaultPrettyPrinter().writeValueAsString(
                    mapOf(
                        "scope" to "task-revision-storage-unit",
                        "wholeApprovalApiCompleted" to false,
                        "requestId" to afterRequestId,
                        "beforeRequestId" to beforeRequestId,
                        "projectId" to f.projectId,
                        "noteId" to f.noteId,
                        "beforeApprovalVersion" to beforeKnowledge.approvalVersion,
                        "approvalVersion" to afterKnowledge.approvalVersion,
                        "beforeReference" to beforeReference,
                        "afterReference" to afterReference,
                        "beforeReferences" to beforeKnowledge.items.map { it.reference },
                        "afterReferences" to afterKnowledge.items.map { it.reference },
                        "relationId" to relation.id,
                        "beforeRelations" to beforeKnowledge.relations,
                        "afterRelations" to afterKnowledge.relations,
                        "sha256" to sha256(afterBody),
                        "beforeSha256" to sha256(beforeBody),
                        "applyRunId" to runId,
                        "completionOrder" to run.completionOrder,
                        "speakerSourceSegmentIds" to listOf(segmentId),
                        "capture" to "CaptureProjectComparisonRequestService",
                        "write" to "ProjectTask.revise",
                        "approvalVersionAdvance" to "저장 fixture가 같은 프로젝트 잠금 트랜잭션에서 수행했습니다.",
                    ),
                ),
            )
        }
    }

    private fun sha256(body: String) =
        MessageDigest.getInstance("SHA-256").digest(body.toByteArray()).joinToString("") { "%02x".format(it) }
}
