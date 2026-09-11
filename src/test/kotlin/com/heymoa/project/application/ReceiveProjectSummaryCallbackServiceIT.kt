package com.heymoa.project.application

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import com.heymoa.analysis.application.MeetingReviewRepository
import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.project.application.dto.UpdateProjectCommand
import com.heymoa.project.application.exception.ProjectAnalysisResultInvalidException
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.domain.KnowledgeEndpoint
import com.heymoa.project.domain.KnowledgeEndpointKind
import com.heymoa.project.domain.KnowledgeRelation
import com.heymoa.project.domain.ProjectConceptSummaryStatus
import com.heymoa.project.infra.ai.ProjectAnalysisResponseReader
import com.heymoa.project.infra.ai.ProjectSummaryRequestReader
import com.heymoa.project.presentation.api.ProjectAnalysisCallbackReader
import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ReceiveProjectSummaryCallbackServiceIT(
    private val capture: CaptureProjectSummaryRequestService,
    private val receive: ReceiveProjectSummaryCallbackService,
    private val record: RecordProjectAnalysisResponseHandler,
    private val receipts: ProjectAnalysisResponseReader,
    private val requests: ProjectAnalysisRequestRepository,
    private val summaries: ProjectConceptSummaryRepository,
    private val summaryViews: ProjectConceptSummaryQueryDao,
    private val update: UpdateProjectService,
    private val fixtures: Fixtures,
    private val mapper: ObjectMapper,
    private val callbackReader: ProjectAnalysisCallbackReader,
    private val knowledge: ProjectKnowledgeRepository,
    private val reviews: MeetingReviewRepository,
    private val projects: ProjectRepository,
    private val sessions: TranscriptionSessionRepository,
    private val segments: TranscriptSegmentRepository,
    private val transactions: PlatformTransactionManager,
    private val inputReader: ProjectSummaryRequestReader,
    private val readKnowledge: ReadProjectKnowledgeService,
) : AbstractIntegrationTest() {
    @Test
    fun `승인 항목과 근거는 보관한 판으로 검증하며 외부 근거를 섞은 결과를 거절합니다`() {
        val f = fixtures.memberWithNote()
        val approval = fixtures.meetingApproval(f)
        val session = sessions.save(TranscriptionSession.create(f.noteId, Instant.now()))
        val evidenceId = requireNotNull(
            segments.save(TranscriptSegment.create(requireNotNull(session.id), f.noteId, 1, "승인 근거", 0, 100)).id,
        )
        val item = MeetingReviewItem(
            TSID.Factory.getTsid().toString(),
            1,
            ProposalKind.DECISION,
            "승인 결정",
            true,
            listOf(ReviewCitation(evidenceId, CitationRole.SUPPORTS)),
            null,
            null,
        )
        reviews.save(MeetingReview.create(f.noteId, listOf(item)).apply { approve(approval.id) })
        val task = fixtures.task(f.projectId, approvalId = approval.id)
        TransactionTemplate(transactions).executeWithoutResult {
            requireNotNull(projects.findByIdAndWorkspaceIdForUpdate(f.projectId, f.workspaceId)).advanceApproval(0)
        }
        knowledge.saveRelation(
            KnowledgeRelation.create(
                f.projectId, approval.id,
                KnowledgeEndpoint(KnowledgeEndpointKind.NODE, item.itemId),
                KnowledgeEndpoint(KnowledgeEndpointKind.TASK, requireNotNull(task.id)),
                "FUTURE_RELATION", "당시 이름", 3, "당시 근거", "승인된 조건", listOf(evidenceId),
            ),
        )
        val id = TSID.Factory.getTsid().toString()
        val requestBody = capture(f.userId, f.workspaceId, f.projectId, id, 0, 1)
        assertThat(
            inputReader.read(requestBody),
        ).isEqualTo(readKnowledge(f.userId, f.workspaceId, f.projectId).current())
        val callback = success(id, f.projectId)
        val statement = callback["result"]["statements"][0] as ObjectNode
        val source = mapper.createObjectNode().put("type", "APPROVED").apply {
            set<ObjectNode>(
                "item",
                mapper.createObjectNode().put("type", "APPROVED").put("itemId", item.itemId).put("revision", 1L),
            )
            putArray("evidence").add(evidenceId)
        }
        statement.putArray("sources").add(source)
        val invalid = callback.deepCopy()
        (invalid["result"]["statements"][0]["sources"][0] as ObjectNode).putArray(
            "evidence",
        ).add(TSID.Factory.getTsid().toString())
        assertThatThrownBy { receive(id, invalid) }.isInstanceOf(ProjectAnalysisResultInvalidException::class.java)
        assertThat(requests.findById(id)?.runId).isNull()
        receive(id, callback)
        receive(id, callback)
        val stored = summaryViews.find(
            f.projectId,
        )?.lastSuccess?.summary?.statements?.single()?.sources?.single()
        assertThat(stored?.item?.itemId).isEqualTo(item.itemId)
        assertThat(stored?.evidence).containsExactly(evidenceId)
    }

    @Test
    fun `접수 응답보다 먼저 온 성공과 재전달은 같은 결과를 보존합니다`() {
        val f = fixtures.memberWithNote()
        update(UpdateProjectCommand(f.userId, f.workspaceId, f.projectId, "프로젝트", "저장한 설명"))
        val id = TSID.Factory.getTsid().toString()
        capture(f.userId, f.workspaceId, f.projectId, id, 1, 0)
        val callback = success(id, f.projectId)
        receive(id, callback)
        receive(id, mapper.readTree(mapper.writeValueAsString(callback)))
        val receipt = callback.deepCopy().apply {
            remove("result")
            put("status", "ACCEPTED")
            put("outcome", "PENDING")
            putNull("resultVersion")
        }
        record(id, receipts.read(receipt.toString()))
        assertThat(summaries.findByProjectId(f.projectId)?.status).isEqualTo(ProjectConceptSummaryStatus.SUCCEEDED)
        assertThat(summaryViews.find(f.projectId)?.lastSuccess?.runId).isEqualTo(callback["runId"].textValue())
        assertThat(mapper.readTree(requests.findById(id)?.callbackBody)).isEqualTo(callback)
        val conflict = callback.deepCopy().put("inputVersion", "different-input")
        assertThatThrownBy { receive(id, conflict) }.isInstanceOf(ProjectKnowledgeConflictException::class.java)
        assertThat(mapper.readTree(requests.findById(id)?.callbackBody)).isEqualTo(callback)
    }

    @Test
    fun `잘못된 출처는 실행 바인딩과 본문 및 요약을 남기지 않습니다`() {
        val f = fixtures.memberWithNote()
        update(UpdateProjectCommand(f.userId, f.workspaceId, f.projectId, "프로젝트", "저장한 설명"))
        val id = TSID.Factory.getTsid().toString()
        capture(f.userId, f.workspaceId, f.projectId, id, 1, 0)
        val callback = success(id, f.projectId)
        (callback["result"]["statements"][0]["sources"][0] as ObjectNode).put("revision", 2)
        assertThatThrownBy { receive(id, callback) }.isInstanceOf(ProjectAnalysisResultInvalidException::class.java)
        assertThat(requests.findById(id)?.runId).isNull()
        assertThat(requests.findById(id)?.callbackBody).isNull()
        assertThat(summaries.findByProjectId(f.projectId)?.status).isEqualTo(ProjectConceptSummaryStatus.GENERATING)
    }

    @Test
    fun `최신 실패와 생성 불가는 이전 성공을 보존하고 옛 성공은 최신 생성 상태를 바꾸지 않습니다`() {
        val f = fixtures.memberWithNote()
        update(UpdateProjectCommand(f.userId, f.workspaceId, f.projectId, "프로젝트", "저장한 설명"))
        val first = TSID.Factory.getTsid().toString()
        capture(f.userId, f.workspaceId, f.projectId, first, 1, 0)
        receive(first, success(first, f.projectId))
        val previous = summaryViews.find(f.projectId)?.lastSuccess
        val late = TSID.Factory.getTsid().toString()
        capture(f.userId, f.workspaceId, f.projectId, late, 1, 0)
        val failed = TSID.Factory.getTsid().toString()
        capture(f.userId, f.workspaceId, f.projectId, failed, 1, 0)
        receive(late, success(late, f.projectId))
        assertThat(requests.findById(late)?.callbackBody).isNotNull()
        assertThat(summaryViews.find(f.projectId)?.lastSuccess).isEqualTo(previous)
        assertThat(summaryViews.find(f.projectId)?.generation?.requestId).isEqualTo(failed)
        receive(
            failed,
            success(failed, f.projectId).apply {
                put("outcome", "FAILED")
                putNull("resultVersion")
                putNull("result")
                set<ObjectNode>(
                    "error",
                    mapper.createObjectNode().put("code", "INVALID_OUTPUT").put("message", "합성 실패"),
                )
            },
        )
        assertThat(summaries.findByProjectId(f.projectId)?.status).isEqualTo(ProjectConceptSummaryStatus.FAILED)
        assertThat(summaryViews.find(f.projectId)?.lastSuccess).isEqualTo(previous)
        val unavailable = TSID.Factory.getTsid().toString()
        capture(f.userId, f.workspaceId, f.projectId, unavailable, 1, 0)
        receive(
            unavailable,
            success(unavailable, f.projectId).apply {
                val result = get("result") as ObjectNode
                result.putArray("statements")
                result.put("unavailableReason", "요약할 내용이 부족합니다.")
            },
        )
        assertThat(summaries.findByProjectId(f.projectId)?.status).isEqualTo(ProjectConceptSummaryStatus.UNAVAILABLE)
        assertThat(summaryViews.find(f.projectId)?.lastSuccess).isEqualTo(previous)
    }

    @Test
    fun `동시 종결은 한 결과만 보관하고 다른 본문은 충돌로 거절합니다`() {
        val f = fixtures.memberWithNote()
        update(UpdateProjectCommand(f.userId, f.workspaceId, f.projectId, "프로젝트", "저장한 설명"))
        val id = TSID.Factory.getTsid().toString()
        capture(f.userId, f.workspaceId, f.projectId, id, 1, 0)
        val first = success(id, f.projectId)
        val second = first.deepCopy().put("resultVersion", TSID.Factory.getTsid().toString())
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val work = listOf(first, second).map { callback ->
                pool.submit<Throwable?> {
                    start.await()
                    runCatching { receive(id, callback) }.exceptionOrNull()
                }
            }
            start.countDown()
            val outcomes = work.map { it.get(15, TimeUnit.SECONDS) }
            assertThat(outcomes.count { it == null }).isEqualTo(1)
            assertThat(outcomes.filterNotNull().single()).isInstanceOf(ProjectKnowledgeConflictException::class.java)
            val stored = mapper.readTree(requests.findById(id)?.callbackBody)
            assertThat(stored).isIn(first, second)
            assertThat(summaryViews.find(f.projectId)?.lastSuccess?.resultVersion)
                .isEqualTo(stored["resultVersion"].textValue())
        } finally {
            pool.shutdownNow()
        }
    }

    private fun receive(requestId: String, callback: JsonNode) {
        val command = (
            callbackReader.read(
                callback.toString(),
            ) as ProjectAnalysisCallbackReader.Callback.Summary
            ).command
        receive.invoke(requestId, command)
    }

    private fun success(requestId: String, projectId: String): ObjectNode = mapper.valueToTree(
        mapOf(
            "requestId" to requestId, "projectId" to projectId, "runId" to TSID.Factory.getTsid().toString(),
            "noteId" to null, "inputVersion" to "synthetic-input", "previousRunId" to null,
            "purpose" to "CONCEPT_SUMMARY", "status" to "TERMINAL", "outcome" to "SUCCEEDED",
            "resultVersion" to TSID.Factory.getTsid().toString(), "error" to null,
            "result" to mapOf(
                "statements" to listOf(
                    mapOf(
                        "section" to "PURPOSE_SCOPE",
                        "title" to "목적",
                        "explanation" to "설명에서 생성한 합성 요약입니다.",
                        "sources" to listOf(mapOf("type" to "DESCRIPTION", "revision" to 1)),
                    ),
                ),
                "criteria" to "원본 설명을 사용합니다.",
                "unavailableReason" to null,
            ),
        ),
    )
}
