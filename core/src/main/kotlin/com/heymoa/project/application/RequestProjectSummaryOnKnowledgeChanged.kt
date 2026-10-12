package com.heymoa.project.application

import com.heymoa.project.application.event.ProjectKnowledgeChangedEvent
import com.heymoa.shared.domain.BaseException
import com.heymoa.shared.infra.ANALYSIS_DISPATCH_EXECUTOR
import com.heymoa.shared.infra.AnalysisProperties
import com.heymoa.shared.infra.SUMMARY_REDISPATCH_SCHEDULER
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.DisposableBean
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.core.task.TaskExecutor
import org.springframework.core.task.TaskRejectedException
import org.springframework.dao.ConcurrencyFailureException
import org.springframework.scheduling.TaskScheduler
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener
import java.time.Clock
import java.util.concurrent.ConcurrentHashMap

/**
 * 개념 요약의 계기입니다. 근거가 바뀐 커밋 뒤에 요청을 시도하고, 요청할지는 [RequestProjectSummaryHandler.request] 가 정합니다.
 *
 * 원본 읽기와 요청 보관을 이벤트를 낸 스레드가 기다리지 않게 분석 전송 executor 로 넘깁니다. 회의 분석 요청 보관과 같은 풀을
 * 씁니다 — 둘 다 커밋 뒤의 배경 일이고 서로 순서가 없습니다.
 *
 * 같은 프로젝트의 변경은 [AnalysisProperties.summaryRedispatchDelay] 동안 조용해진 뒤 마지막 것 하나로 요청합니다. 에이전트
 * 일괄 수정처럼 항목마다 커밋하는 버스트에 커밋마다 접수를 띄우면, 접수끼리·뒤따르는 항목 커밋과 프로젝트 잠금을 다퉈 직렬화
 * 실패와 낡은 판 충돌이 나고 판마다 요청이 하나씩 쌓였습니다(APP-1059). 요청은 실행 시점의 최신 판을 읽으므로 마지막 하나면
 * 됩니다.
 */
@Component
class RequestProjectSummaryOnKnowledgeChanged(
    private val handler: RequestProjectSummaryHandler,
    @Qualifier(ANALYSIS_DISPATCH_EXECUTOR) private val executor: TaskExecutor,
    @Qualifier(SUMMARY_REDISPATCH_SCHEDULER) private val scheduler: TaskScheduler,
    private val properties: AnalysisProperties,
    private val clock: Clock,
) : DisposableBean {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 프로젝트마다 아직 요청하지 않은 마지막 변경입니다. 값은 동일성으로 비교해 더 늦은 변경이 왔는지 가립니다. */
    private val latest = ConcurrentHashMap<String, Pending>()

    private class Pending(val event: ProjectKnowledgeChangedEvent)

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun on(event: ProjectKnowledgeChangedEvent) {
        val pending = Pending(event)
        latest[event.projectId] = pending
        try {
            // 시각이 되었을 때 그사이 더 늦은 변경이 왔으면 그 변경의 예약이 요청합니다
            scheduler.schedule(
                { if (latest.remove(event.projectId, pending)) dispatch(event, 0) },
                clock.instant().plus(properties.summaryRedispatchDelay),
            )
        } catch (rejected: TaskRejectedException) {
            latest.remove(event.projectId, pending)
            log.warn(
                "개념 요약 요청 예약 실패: projectId={}, exception={}",
                event.projectId,
                rejected.javaClass.simpleName,
            )
        }
    }

    /**
     * 종료할 때 아직 조용해지기를 기다리던 변경을 이 스레드에서 바로 요청합니다. 이 빈이 쓰는 executor·스케줄러보다 먼저 닫히고,
     * 둘 다 남은 일을 기다리지 않아 그대로 두면 그 프로젝트의 요약이 다음 변경까지 낡습니다. 경합은 재요청 없이 포기로 남깁니다.
     */
    override fun destroy() {
        latest.keys.forEach { projectId ->
            latest.remove(projectId)?.let { request(it.event, properties.summaryRedispatchRounds) }
        }
    }

    private fun dispatch(event: ProjectKnowledgeChangedEvent, round: Int) {
        try {
            executor.execute { request(event, round) }
        } catch (error: TaskRejectedException) {
            retryLater(event, round, error)
        }
    }

    /** executor 스레드에서 난 예외는 기본 핸들러가 stderr 로만 찍어 로그 수집에 남지 않으므로 여기서 남깁니다. */
    private fun request(event: ProjectKnowledgeChangedEvent, round: Int) {
        try {
            handler.request(event.projectId, event.requestedBy)
        } catch (error: BaseException) {
            log.warn("개념 요약 요청 거절: projectId={}, exception={}", event.projectId, error.javaClass.simpleName)
        } catch (error: ConcurrencyFailureException) {
            retryLater(event, round, error)
        } catch (error: RuntimeException) {
            log.error("개념 요약 요청 실패: projectId={}", event.projectId, error)
        }
    }

    /**
     * 접수가 락 경합으로 소진됐거나 접수 큐가 거부했다. 요약 요청은 실행 시점의 최신 판을 읽고 이미 그 판으로 요청했으면
     * 아무것도 하지 않아서, 같은 이벤트로 시간을 두고 다시 불러도 안전하다. 마지막 변경의 요청 하나만 살아남으면 요약은 변경이
     * 멈춘 뒤 최신으로 간다. 기다리는 일은 전용 스케줄러가 하고 이 스레드는 쉬지 않는다.
     */
    private fun retryLater(event: ProjectKnowledgeChangedEvent, round: Int, error: RuntimeException) {
        if (round >= properties.summaryRedispatchRounds) {
            log.warn(
                "개념 요약 재요청 포기: projectId={}, round={}, exception={}",
                event.projectId,
                round,
                error.javaClass.simpleName,
            )
            return
        }
        log.warn(
            "개념 요약 재요청 예약 완료: projectId={}, round={}, exception={}",
            event.projectId,
            round + 1,
            error.javaClass.simpleName,
        )
        try {
            scheduler.schedule({ dispatch(event, round + 1) }, clock.instant().plus(properties.summaryRedispatchDelay))
        } catch (rejected: TaskRejectedException) {
            // 종료 중인 스케줄러는 예약을 거부한다. 던지면 이 스레드의 호출자가 모르는 실패가 되므로 여기서 남기고 끝낸다
            log.warn(
                "개념 요약 재요청 예약 실패: projectId={}, round={}, exception={}",
                event.projectId,
                round + 1,
                rejected.javaClass.simpleName,
            )
        }
    }
}
