package com.heymoa.project.application

import com.heymoa.analysis.infra.ai.AnalysisProperties
import com.heymoa.outbox.infra.persistence.OutboxEventJpaRepository
import com.heymoa.project.application.dto.UpdateProjectCommand
import com.heymoa.project.domain.ProjectAnalysisPurpose
import com.heymoa.project.domain.ProjectConceptSummaryStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.mockserver.MockServers
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit

class RequestProjectSummaryHandlerIT(
    private val handler: RequestProjectSummaryHandler,
    private val update: UpdateProjectService,
    private val requests: ProjectAnalysisRequestRepository,
    private val summaries: ProjectConceptSummaryRepository,
    private val projects: ProjectRepository,
    private val capture: CaptureProjectSummaryRequestService,
    private val properties: AnalysisProperties,
    private val outboxEvents: OutboxEventJpaRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `요청을 현재 설명 판과 승인 판으로 보관하고 같은 트랜잭션의 발행 이벤트로 남기며 ai 를 직접 부르지 않습니다`() {
        val f = fixtures.memberWithNote()
        val requestId = requireNotNull(handler.request(f.projectId, f.userId))
        val request = requireNotNull(requests.findById(requestId))
        assertThat(request.purpose).isEqualTo(ProjectAnalysisPurpose.CONCEPT_SUMMARY)
        assertThat(request.descriptionRevision).isZero()
        assertThat(request.approvalVersion).isZero()
        assertThat(summaries.findByProjectId(f.projectId)?.status).isEqualTo(ProjectConceptSummaryStatus.GENERATING)
        val event = outboxEvents.findAll().single()
        assertThat(event.eventType).isEqualTo("PROJECT_ANALYSIS_REQUESTED")
        assertThat(event.aggregateId).isEqualTo(requestId)
        assertThat(event.groupKey).isNull()
        // 본문(전사)은 큐에 안 싣는다. ai 가 요청 ID 로 되받아 간다
        assertThat(event.payload.keys).containsExactlyInAnyOrder("requestId", "projectId", "requestedAt")
        assertThat(event.payload["requestId"]).isEqualTo(requestId)
        assertThat(event.payload["projectId"]).isEqualTo(f.projectId)
        // ai 는 오프셋 없는 시각을 거절한다. DB jsonb 를 거쳐 나온 값도 오프셋을 달고 있어야 한다
        val requestedAt = event.payload["requestedAt"] as String
        assertThat(requestedAt).matches(".+(Z|[+-]\\d{2}:\\d{2})$")
        assertThat(Instant.parse(requestedAt)).isBeforeOrEqualTo(Instant.now())
        assertThat(MockServers.ai.takeRequest(200, TimeUnit.MILLISECONDS)).isNull()

        assertThat(handler.request(f.projectId, f.userId)).isNull()
        assertThat(outboxEvents.findAll()).hasSize(1)
    }

    @Test
    fun `생성 중이어도 판이 바뀌면 다시 요청하고 발행 이벤트를 하나 더 남깁니다`() {
        val f = fixtures.memberWithNote()
        val first = requireNotNull(handler.request(f.projectId, f.userId))
        assertThat(summaries.findByProjectId(f.projectId)?.status).isEqualTo(ProjectConceptSummaryStatus.GENERATING)

        fixtures.description(f.projectId)
        val second = requireNotNull(handler.request(f.projectId, f.userId))

        assertThat(second).isNotEqualTo(first)
        assertThat(requests.findById(second)?.descriptionRevision).isEqualTo(1)
        assertThat(outboxEvents.findAll().map { it.aggregateId }).containsExactlyInAnyOrder(first, second)
    }

    @Test
    fun `같은 판이 시한 넘게 생성 중이면 다시 요청하고 시한 전에는 요청하지 않습니다`() {
        val f = fixtures.memberWithNote()
        val first = requireNotNull(handler.request(f.projectId, f.userId))
        val deadline = requireNotNull(requests.findById(first)).createdAt.plus(properties.projectSummaryTimeout)
        fun handlerAt(now: Instant) = RequestProjectSummaryHandler(
            projects,
            summaries,
            requests,
            capture,
            Clock.fixed(now, ZoneOffset.UTC),
            properties,
        )

        assertThat(handlerAt(deadline).request(f.projectId, f.userId)).isNull()
        val second = requireNotNull(handlerAt(deadline.plusSeconds(1)).request(f.projectId, f.userId))

        assertThat(second).isNotEqualTo(first)
        assertThat(summaries.findByProjectId(f.projectId)?.generationRequestId).isEqualTo(second)
        assertThat(
            requests.findById(second)?.descriptionRevision,
        ).isEqualTo(requests.findById(first)?.descriptionRevision)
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

    /** 계기는 커밋 뒤 다른 스레드에서 돕니다.  */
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
