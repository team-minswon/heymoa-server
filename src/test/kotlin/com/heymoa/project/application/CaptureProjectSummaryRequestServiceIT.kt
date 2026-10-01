package com.heymoa.project.application

import com.heymoa.outbox.infra.persistence.OutboxEventJpaRepository
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.domain.ProjectConceptSummaryStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.runConcurrently
import com.heymoa.support.fixture.Fixtures
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import tools.jackson.databind.ObjectMapper
import java.nio.file.Files
import java.nio.file.Path

class CaptureProjectSummaryRequestServiceIT(
    private val capture: CaptureProjectSummaryRequestService,
    private val outboxEvents: OutboxEventJpaRepository,
    private val requests: ProjectAnalysisRequestRepository,
    private val summaries: ProjectConceptSummaryRepository,
    private val summaryViews: ProjectConceptSummaryQueryDao,
    private val fixtures: Fixtures,
    private val mapper: ObjectMapper,
) : AbstractIntegrationTest() {
    @Test
    fun `보관한 원본을 응답으로 돌려주고 요청 행·생성 중 표시·발행 이벤트를 함께 남깁니다`() {
        val f = fixtures.memberWithNote()
        fixtures.description(f.projectId, "회의에서 합의한 업무를 추적합니다.")
        val id = TSID.Factory.getTsid().toString()
        val body = capture(f.userId, f.workspaceId, f.projectId, id, 1, 0)
        assertThat(mapper.readTree(body)["inputs"].propertyNames().asSequence().toList()).containsExactly("project")
        assertThat(requests.findById(id)?.requestBody).isEqualTo(body)
        assertThat(requests.findById(id)?.runId).isNull()
        assertThat(requests.findById(id)?.callbackBody).isNull()
        assertThat(summaries.findByProjectId(f.projectId)?.status).isEqualTo(ProjectConceptSummaryStatus.GENERATING)
        assertThat(outboxEvents.findAll().map { it.eventType to it.aggregateId })
            .containsExactly("PROJECT_ANALYSIS_REQUESTED" to id)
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
        fixtures.description(f.projectId, "변경된 설명")
        val next = TSID.Factory.getTsid().toString()
        capture(f.userId, f.workspaceId, f.projectId, next, 1, 0)
        assertThat(capture(f.userId, f.workspaceId, f.projectId, first, 0, 0)).isEqualTo(body)
        assertThat(summaryViews.find(f.projectId)?.generation?.requestId).isEqualTo(next)
        assertThatThrownBy { capture(f.userId, f.workspaceId, f.projectId, first, 1, 0) }
            .isInstanceOf(ProjectKnowledgeConflictException::class.java)
        val stale = TSID.Factory.getTsid().toString()
        assertThatThrownBy { capture(f.userId, f.workspaceId, f.projectId, stale, 0, 0) }
            .isInstanceOf(ProjectKnowledgeConflictException::class.java)
        assertThat(requests.findById(stale)).isNull()
        // 같은 요청의 재접수와 거절된 요청은 발행 이벤트를 늘리지 않는다
        assertThat(outboxEvents.findAll().map { it.aggregateId }).containsExactlyInAnyOrder(first, next)
    }

    @Test
    fun `동시에 최초 요청을 접수해도 같은 보관 본문 한 개를 반환합니다`() {
        val f = fixtures.memberWithNote()
        val id = TSID.Factory.getTsid().toString()
        val submit = { capture(f.userId, f.workspaceId, f.projectId, id, 0, 0) }

        val bodies = runConcurrently(submit, submit).map { it.getOrThrow() }

        assertThat(bodies[0]).isEqualTo(bodies[1])
        assertThat(requests.findById(id)?.requestBody).isEqualTo(bodies[0])
        assertThat(summaryViews.find(f.projectId)?.generation?.requestId).isEqualTo(id)
        assertThat(outboxEvents.findAll().map { it.aggregateId }).containsExactly(id)
    }
}
