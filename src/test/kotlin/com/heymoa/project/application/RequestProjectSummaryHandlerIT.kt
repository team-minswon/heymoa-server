package com.heymoa.project.application

import com.heymoa.project.application.dto.UpdateProjectCommand
import com.heymoa.project.domain.ProjectAnalysisPurpose
import com.heymoa.project.domain.ProjectConceptSummaryStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.mockserver.MockServers
import okhttp3.mockwebserver.MockResponse
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Duration
import java.util.concurrent.TimeUnit

class RequestProjectSummaryHandlerIT(
    private val handler: RequestProjectSummaryHandler,
    private val update: UpdateProjectService,
    private val requests: ProjectAnalysisRequestRepository,
    private val summaries: ProjectConceptSummaryRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `요청을 현재 설명 판과 승인 판으로 보관해 보내고 같은 판으로는 다시 보내지 않습니다`() {
        val f = fixtures.memberWithNote()
        // 전송이 실패해도 요청 행은 남고 요약은 생성 중입니다. 성공 왕복은 CaptureProjectSummaryRequestServiceIT 가 봅니다
        MockServers.ai.enqueue(MockResponse().setResponseCode(500))
        val requestId = requireNotNull(handler.request(f.projectId, f.userId))
        val request = requireNotNull(requests.findById(requestId))
        assertThat(request.purpose).isEqualTo(ProjectAnalysisPurpose.CONCEPT_SUMMARY)
        assertThat(request.descriptionRevision).isZero()
        assertThat(request.approvalVersion).isZero()
        val sent = requireNotNull(MockServers.ai.takeRequest(5, TimeUnit.SECONDS))
        assertThat(sent.path).isEqualTo("/internal/v1/project-analyses")
        assertThat(sent.body.readUtf8()).isEqualTo(request.requestBody)
        assertThat(summaries.findByProjectId(f.projectId)?.status).isEqualTo(ProjectConceptSummaryStatus.GENERATING)

        assertThat(handler.request(f.projectId, f.userId)).isNull()
    }

    @Test
    fun `전송이 실패해 생성 중으로 남아도 판이 바뀌면 다시 요청합니다`() {
        val f = fixtures.memberWithNote()
        MockServers.ai.enqueue(MockResponse().setResponseCode(500))
        val first = requireNotNull(handler.request(f.projectId, f.userId))
        requireNotNull(MockServers.ai.takeRequest(5, TimeUnit.SECONDS))
        assertThat(summaries.findByProjectId(f.projectId)?.status).isEqualTo(ProjectConceptSummaryStatus.GENERATING)

        fixtures.description(f.projectId)
        MockServers.ai.enqueue(MockResponse().setResponseCode(500))
        val second = requireNotNull(handler.request(f.projectId, f.userId))
        val sent = requireNotNull(MockServers.ai.takeRequest(5, TimeUnit.SECONDS))

        assertThat(second).isNotEqualTo(first)
        assertThat(requests.findById(second)?.descriptionRevision).isEqualTo(1)
        assertThat(sent.body.readUtf8()).isEqualTo(requests.findById(second)?.requestBody)
    }

    /** 서비스 → 이벤트 → executor → 요청 보관까지를 잇습니다. 이 배선이 끊기면 어느 단위 검사도 못 잡습니다. */
    @Test
    fun `설명을 고치면 커밋 뒤 계기가 요청을 보관합니다`() {
        val f = fixtures.memberWithNote()

        update(UpdateProjectCommand(f.userId, f.workspaceId, f.projectId, "프로젝트", "계기가 볼 설명"))

        val requestId = awaitGenerationRequestId(f.projectId)
        val request = requireNotNull(requests.findById(requestId))
        assertThat(request.purpose).isEqualTo(ProjectAnalysisPurpose.CONCEPT_SUMMARY)
        assertThat(request.descriptionRevision).isEqualTo(1)
        assertThat(request.requestedBy).isEqualTo(f.userId)
    }

    /** 계기는 커밋 뒤 다른 스레드에서 돕니다. 전송은 응답을 미리 넣지 않아 503 으로 즉시 끝납니다. */
    private fun awaitGenerationRequestId(projectId: String): String {
        val deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos()
        while (System.nanoTime() < deadline) {
            summaries.findByProjectId(projectId)?.generationRequestId?.let { return it }
            Thread.sleep(20)
        }
        throw AssertionError("계기가 개념 요약 요청을 보관하지 않았습니다: projectId=$projectId")
    }

    @Test
    fun `없는 프로젝트는 요청하지 않습니다`() {
        assertThat(handler.request("0000000000000", fixtures.memberWithNote().userId)).isNull()
    }
}
