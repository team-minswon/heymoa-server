package com.heymoa.project.application

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.project.application.dto.UpdateProjectCommand
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectKnowledgeUnavailableException
import com.heymoa.project.domain.ApprovedKnowledgeItem
import com.heymoa.project.domain.ProjectConceptSummaryStatus
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.mockserver.MockServers
import io.hypersistence.tsid.TSID
import okhttp3.mockwebserver.MockResponse
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class CaptureProjectSummaryRequestServiceIT(
    private val capture: CaptureProjectSummaryRequestService,
    private val dispatch: DispatchProjectAnalysisRequestHandler,
    private val requests: ProjectAnalysisRequestRepository,
    private val summaries: ProjectConceptSummaryRepository,
    private val knowledge: ApprovedKnowledgeRepository,
    private val update: UpdateProjectService,
    private val fixtures: Fixtures,
    private val mapper: ObjectMapper,
) : AbstractIntegrationTest() {
    @Test
    fun `외부 오류 본문과 잘못된 접수 JSON은 상위 예외로 유출하지 않습니다`() {
        val f = fixtures.memberWithNote()
        val id = TSID.Factory.getTsid().toString()
        val body = capture(f.userId, f.workspaceId, f.projectId, id, 0, 0)
        for (status in listOf(500, 200)) {
            MockServers.ai.enqueue(
                MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json")
                    .setBody("{\"private\":\"SENSITIVE_SYNTHETIC_BODY\"}"),
            )
            assertThatThrownBy { dispatch(id) }
                .isInstanceOf(ProjectKnowledgeUnavailableException::class.java)
                .hasNoCause()
                .hasMessage(null)
            assertThat(requireNotNull(MockServers.ai.takeRequest(5, TimeUnit.SECONDS)).body.readUtf8()).isEqualTo(body)
        }
        assertThat(requests.findById(id)?.runId).isNull()
        assertThat(summaries.findByProjectId(f.projectId)?.status).isEqualTo(ProjectConceptSummaryStatus.GENERATING)
    }

    @Test
    fun `보관한 원본을 그대로 전송하고 종결 접수 응답만으로 요약을 성공 처리하지 않습니다`() {
        val f = fixtures.memberWithNote()
        update(UpdateProjectCommand(f.userId, f.workspaceId, f.projectId, "프로젝트", "회의에서 합의한 업무를 추적합니다."))
        val id = TSID.Factory.getTsid().toString()
        val body = capture(f.userId, f.workspaceId, f.projectId, id, 1, 0)
        val runId = TSID.Factory.getTsid().toString()
        val receipt = mapper.writeValueAsString(
            mapOf(
                "requestId" to id, "runId" to runId, "projectId" to f.projectId, "noteId" to null,
                "inputVersion" to "synthetic-input", "previousRunId" to null, "purpose" to "CONCEPT_SUMMARY",
                "status" to "TERMINAL", "outcome" to "SUCCEEDED",
                "resultVersion" to TSID.Factory.getTsid().toString(), "error" to null,
            ),
        )
        MockServers.ai.enqueue(
            MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(receipt),
        )
        dispatch(id)
        val sent = requireNotNull(MockServers.ai.takeRequest(5, TimeUnit.SECONDS))
        assertThat(sent.path).isEqualTo("/internal/v1/project-analyses")
        assertThat(sent.body.readUtf8()).isEqualTo(body)
        assertThat(requests.findById(id)?.runId).isEqualTo(runId)
        assertThat(requests.findById(id)?.callbackBody).isNull()
        assertThat(summaries.findByProjectId(f.projectId)?.status).isEqualTo(ProjectConceptSummaryStatus.GENERATING)
        System.getenv("APP462_SUMMARY_EXPORT_DIR")?.let {
            val dir = Files.createDirectories(Path.of(it))
            Files.writeString(dir.resolve("description-summary.request.json"), body)
        }
    }

    @Test
    fun `같은 요청 재접수는 옛 원본을 유지하고 최신 생성 상태를 초기화하지 않습니다`() {
        val f = fixtures.memberWithNote()
        val first = TSID.Factory.getTsid().toString()
        val body = capture(f.userId, f.workspaceId, f.projectId, first, 0, 0)
        update(UpdateProjectCommand(f.userId, f.workspaceId, f.projectId, "프로젝트", "변경된 설명"))
        val next = TSID.Factory.getTsid().toString()
        capture(f.userId, f.workspaceId, f.projectId, next, 1, 0)
        assertThat(capture(f.userId, f.workspaceId, f.projectId, first, 0, 0)).isEqualTo(body)
        assertThat(summaries.findByProjectId(f.projectId)?.generation?.requestId).isEqualTo(next)
        assertThatThrownBy { capture(f.userId, f.workspaceId, f.projectId, first, 1, 0) }
            .isInstanceOf(ProjectKnowledgeConflictException::class.java)
        val stale = TSID.Factory.getTsid().toString()
        assertThatThrownBy { capture(f.userId, f.workspaceId, f.projectId, stale, 0, 0) }
            .isInstanceOf(ProjectKnowledgeConflictException::class.java)
        assertThat(requests.findById(stale)).isNull()
    }

    @Test
    fun `원본 조회 실패는 요청과 생성 상태를 함께 롤백합니다`() {
        val f = fixtures.memberWithNote()
        knowledge.saveItem(ApprovedKnowledgeItem.create(f.projectId, ProposalKind.DECISION, "승인 버전 없는 잘못된 항목"))
        val id = TSID.Factory.getTsid().toString()
        assertThatThrownBy { capture(f.userId, f.workspaceId, f.projectId, id, 0, 0) }
            .isInstanceOf(ProjectKnowledgeUnavailableException::class.java)
        assertThat(requests.findById(id)).isNull()
        assertThat(summaries.findByProjectId(f.projectId)).isNull()
    }

    @Test
    fun `동시에 최초 요청을 접수해도 같은 보관 본문 한 개를 반환합니다`() {
        val f = fixtures.memberWithNote()
        val id = TSID.Factory.getTsid().toString()
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val work = (1..2).map {
                pool.submit<String> {
                    start.await()
                    capture(f.userId, f.workspaceId, f.projectId, id, 0, 0)
                }
            }
            start.countDown()
            val bodies = work.map { it.get(15, TimeUnit.SECONDS) }
            assertThat(bodies[0]).isEqualTo(bodies[1])
            assertThat(requests.findById(id)?.requestBody).isEqualTo(bodies[0])
            assertThat(summaries.findByProjectId(f.projectId)?.generation?.requestId).isEqualTo(id)
        } finally {
            pool.shutdownNow()
        }
    }
}
