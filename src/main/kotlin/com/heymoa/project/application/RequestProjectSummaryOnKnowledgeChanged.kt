package com.heymoa.project.application

import com.heymoa.analysis.infra.AnalysisDispatchExecutorConfig.Companion.ANALYSIS_DISPATCH_EXECUTOR
import com.heymoa.common.domain.BaseException
import com.heymoa.project.application.event.ProjectKnowledgeChangedEvent
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.core.task.TaskExecutor
import org.springframework.core.task.TaskRejectedException
import org.springframework.dao.ConcurrencyFailureException
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

/**
 * 개념 요약의 계기입니다. 근거가 바뀐 커밋 뒤에 요청을 시도하고, 요청할지는 [RequestProjectSummaryHandler.request] 가 정합니다.
 *
 * 원본 읽기와 요청 보관을 이벤트를 낸 스레드가 기다리지 않게 분석 전송 executor 로 넘깁니다. 회의 분석 요청 보관과 같은 풀을
 * 씁니다 — 둘 다 커밋 뒤의 배경 일이고 서로 순서가 없습니다.
 */
@Component
class RequestProjectSummaryOnKnowledgeChanged(
    private val handler: RequestProjectSummaryHandler,
    @Qualifier(ANALYSIS_DISPATCH_EXECUTOR) private val executor: TaskExecutor,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun on(event: ProjectKnowledgeChangedEvent) {
        try {
            executor.execute { request(event) }
        } catch (error: TaskRejectedException) {
            log.warn("개념 요약 요청을 넘기지 못했습니다: projectId={}, reason={}", event.projectId, error.javaClass.simpleName)
        }
    }

    /** executor 스레드에서 난 예외는 기본 핸들러가 stderr 로만 찍어 로그 수집에 남지 않으므로 여기서 남깁니다. */
    private fun request(event: ProjectKnowledgeChangedEvent) {
        try {
            handler.request(event.projectId, event.requestedBy)
        } catch (error: BaseException) {
            log.warn("개념 요약 요청 실패: projectId={}, reason={}", event.projectId, error.javaClass.simpleName)
        } catch (error: ConcurrencyFailureException) {
            // 접수가 재시도 상한까지 락 경합에 졌다. 요약은 파생 설명이고 다음 변경 계기가 다시 요청하므로 사람을 부르지 않는다
            log.warn(
                "개념 요약 접수 경합이 재시도 뒤에도 풀리지 않았습니다: projectId={}, reason={}",
                event.projectId,
                error.javaClass.simpleName,
            )
        } catch (error: RuntimeException) {
            log.error("개념 요약 요청 실패: projectId={}", event.projectId, error)
        }
    }
}
