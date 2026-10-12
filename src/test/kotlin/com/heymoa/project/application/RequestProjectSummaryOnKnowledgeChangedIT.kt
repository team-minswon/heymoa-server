package com.heymoa.project.application

import com.heymoa.project.application.dto.PatchProjectTaskCommand
import com.heymoa.shared.application.FieldPatch
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.OutboxEventStore
import com.heymoa.support.log.LogCapture
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CyclicBarrier

/**
 * 항목마다 커밋하는 일괄 수정과 동시 수정에서 개념 요약 요청이 마지막 판 하나로만 보관되는지 봅니다(APP-1059). 예전에는 커밋마다
 * 접수가 떠 프로젝트 잠금을 다투며 직렬화 실패·낡은 판 충돌 WARN 을 남기고 요청이 판마다 쌓였습니다.
 */
class RequestProjectSummaryOnKnowledgeChangedIT(
    private val patch: PatchProjectTaskHandler,
    private val projects: ProjectRepository,
    private val requests: ProjectAnalysisRequestRepository,
    private val summaries: ProjectConceptSummaryRepository,
    private val outboxEvents: OutboxEventStore,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `일괄 수정이 항목마다 커밋해도 마지막 판으로 요청 하나만 보관하고 경합 로그를 남기지 않는다`() {
        val f = fixtures.memberWithNote()
        val tasks = List(5) { requireNotNull(fixtures.task(f.projectId, "할 일 $it").id) }

        LogCapture(RequestProjectSummaryOnKnowledgeChanged::class).use { listenerLog ->
            LogCapture(CaptureProjectSummaryRequestService::class).use { captureLog ->
                tasks.forEach { complete(f.userId, f.workspaceId, f.projectId, it) }

                assertSingleRequestAtLatest(f.projectId)
                assertThat(captureLog.lines("프로젝트 분석 접수 경합 재시도")).isEmpty()
                assertThat(listenerLog.lines("개념 요약 요청 거절")).isEmpty()
                assertThat(listenerLog.lines("개념 요약 재요청 예약 완료")).isEmpty()
            }
        }
    }

    @Test
    fun `두 사람이 같은 프로젝트를 동시에 고쳐도 둘 다 반영되고 요청은 하나다`() {
        val f = fixtures.memberWithNote()
        val other = requireNotNull(fixtures.addMember(f.workspace).id)
        val first = requireNotNull(fixtures.task(f.projectId, "첫 할 일").id)
        val second = requireNotNull(fixtures.task(f.projectId, "둘째 할 일").id)
        val barrier = CyclicBarrier(2)

        listOf(f.userId to first, other to second)
            .map { (userId, taskId) ->
                CompletableFuture.runAsync {
                    barrier.await()
                    complete(userId, f.workspaceId, f.projectId, taskId)
                }
            }.forEach { it.join() }

        assertThat(projects.findById(f.projectId)?.approvalVersion).isEqualTo(2)
        assertSingleRequestAtLatest(f.projectId)
    }

    private fun complete(userId: String, workspaceId: String, projectId: String, taskId: String) {
        patch(
            PatchProjectTaskCommand(
                userId,
                workspaceId,
                projectId,
                taskId,
                taskStatus = FieldPatch("taskStatus", KnowledgeTaskStatus.COMPLETED, KnowledgeTaskStatus.OPEN),
            ),
        )
    }

    /** 계기는 변경이 멈춘 뒤 다른 스레드에서 돕니다. 보관된 뒤에도 더 오는 요청이 없는지 한 간격 더 봅니다. */
    private fun assertSingleRequestAtLatest(projectId: String) {
        val latest = requireNotNull(projects.findById(projectId)).approvalVersion
        val deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos()
        var requestId: String? = null
        while (requestId == null && System.nanoTime() < deadline) {
            requestId = summaries.findByProjectId(projectId)?.generationRequestId
            if (requestId == null) Thread.sleep(50)
        }
        assertThat(requestId).describedAs("계기가 개념 요약 요청을 보관하지 않았습니다").isNotNull()
        Thread.sleep(QUIET.toMillis())

        assertThat(requests.findById(requireNotNull(requestId))?.approvalVersion).isEqualTo(latest)
        assertThat(outboxEvents.findAll().filter { it.payload["projectId"] == projectId }).hasSize(1)
    }

    private companion object {
        /** `analysis.summary-redispatch-delay` 보다 길게 둡니다. */
        val QUIET: Duration = Duration.ofMillis(2500)
    }
}
