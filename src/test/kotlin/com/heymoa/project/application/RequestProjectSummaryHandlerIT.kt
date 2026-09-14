package com.heymoa.project.application

import com.heymoa.project.domain.ProjectAnalysisPurpose
import com.heymoa.project.domain.ProjectConceptSummaryStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.mockserver.MockServers
import okhttp3.mockwebserver.MockResponse
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.util.concurrent.TimeUnit

class RequestProjectSummaryHandlerIT(
    private val handler: RequestProjectSummaryHandler,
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
        assertThat(summaries.findByProjectId(f.projectId)?.status).isEqualTo(ProjectConceptSummaryStatus.GENERATING)

        fixtures.description(f.projectId)
        MockServers.ai.enqueue(MockResponse().setResponseCode(500))
        val second = requireNotNull(handler.request(f.projectId, f.userId))

        assertThat(second).isNotEqualTo(first)
        assertThat(requests.findById(second)?.descriptionRevision).isEqualTo(1)
    }

    @Test
    fun `없는 프로젝트는 요청하지 않습니다`() {
        assertThat(handler.request("0000000000000", fixtures.memberWithNote().userId)).isNull()
    }
}
