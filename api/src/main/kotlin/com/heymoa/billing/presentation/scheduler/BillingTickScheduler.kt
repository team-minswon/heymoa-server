package com.heymoa.billing.presentation.scheduler

import com.heymoa.billing.application.BillingExecuteWakePort
import com.heymoa.billing.application.BillingMetrics
import com.heymoa.billing.application.RecoverBillingTickService
import com.heymoa.billing.application.RunBillingRenewalTickService
import com.heymoa.billing.application.RunBillingTickService
import com.heymoa.billing.application.RunBillingWatchTickService
import com.heymoa.shared.infra.BILLING_EXECUTE_SCHEDULER
import com.heymoa.shared.infra.BILLING_RECOVER_SCHEDULER
import com.heymoa.shared.infra.BILLING_RENEW_SCHEDULER
import com.heymoa.shared.infra.BILLING_WATCH_SCHEDULER
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler
import org.springframework.stereotype.Component
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 결제 worker 의 시계(contract.md 「worker」). 승인·환불을 보내는 손은 실행 tick([RunBillingTickService]) 하나다 — 정해진 간격과, 첫 구매
 * 카드 제출의 결과 TX 가 커밋된 뒤의 깨우기([wake])가 그것을 부른다. 조회·complete 재호출은 실행을 트리거하지 않는다(카드 발급은 카드 제출
 * 요청이 한다). 집행 목록도 결제 행도 없으면(운영 기본값) 각 tick 이 존재 확인 한 번으로 0건으로 끝난다. 간격은 `billing.tick.*`.
 *
 * 깨우기는 실행 tick 과 같은 전용 풀(크기 1)에 얹는다 — 둘이 한 스레드에서 차례로 돌아 [RunBillingTickService] 가 같은 JVM 에서 겹쳐 돌지
 * 않는다. 요청 스레드는 얹기만 하고 기다리지 않는다. 깨우기는 tick 하트비트(`billing.tick.runs`)에 세지 않는다. 검사 프로파일에는
 * `@EnableScheduling` 이 없어 tick 은 안 돌고 풀은 남는다 — 시험은 이 포트를 대역으로 갈아 끼운다.
 */
@Component
class BillingTickScheduler(
    private val runBillingTickService: RunBillingTickService,
    private val recoverBillingTickService: RecoverBillingTickService,
    private val runBillingRenewalTickService: RunBillingRenewalTickService,
    private val runBillingWatchTickService: RunBillingWatchTickService,
    private val metrics: BillingMetrics,
    @param:Qualifier(BILLING_EXECUTE_SCHEDULER) private val executeScheduler: ThreadPoolTaskScheduler,
) : BillingExecuteWakePort {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 얹혀서 아직 시작하지 않은 깨우기가 있으면 또 얹지 않는다. 그 깨우기가 이번 시도도 집는다. */
    private val wakePending = AtomicBoolean(false)

    /** 같은 실패가 매 tick 이어지면 유형이 바뀔 때만 적는다. 다음 tick 이 다시 집으므로 WARN 이다. */
    @Volatile
    private var lastExecuteFailure: String? = null

    @Volatile
    private var lastRecoverFailure: String? = null

    @Volatile
    private var lastRenewFailure: String? = null

    @Volatile
    private var lastWatchFailure: String? = null

    @Scheduled(fixedDelayString = "\${billing.tick.execute-interval:PT5S}", scheduler = BILLING_EXECUTE_SCHEDULER)
    fun execute() {
        runCatching { runBillingTickService() }
            .onSuccess { lastExecuteFailure = null }
            .also { metrics.tick(BillingMetrics.TICK_EXECUTE, it.isSuccess) }
            .onFailure {
                val type = it.javaClass.simpleName
                if (type != lastExecuteFailure) log.warn("결제 실행 tick 실패: exception={}", type)
                lastExecuteFailure = type
            }
    }

    /** 커밋 콜백(요청 스레드)에서 불린다. 무엇이 실패해도 던지지 않는다 — 요청은 이미 커밋됐고, 놓친 시도는 다음 tick 이 보낸다. */
    override fun wake() {
        if (!wakePending.compareAndSet(false, true)) return
        try {
            executeScheduler.execute {
                wakePending.set(false)
                runCatching { runBillingTickService() }
                    .onFailure { log.warn("결제 실행 깨우기 실패: exception={}", it.javaClass.simpleName) }
            }
        } catch (e: RuntimeException) {
            // 종료 중이라 풀이 받지 않는다. 플래그를 내려 다음 제출이 다시 얹게 한다
            wakePending.set(false)
            log.warn("결제 실행 깨우기 거절: exception={}", e.javaClass.simpleName)
        }
    }

    @Scheduled(fixedDelayString = "\${billing.tick.recover-interval:PT30S}", scheduler = BILLING_RECOVER_SCHEDULER)
    fun recover() {
        runCatching { recoverBillingTickService() }
            .onSuccess { lastRecoverFailure = null }
            .also { metrics.tick(BillingMetrics.TICK_RECOVER, it.isSuccess) }
            .onFailure {
                val type = it.javaClass.simpleName
                if (type != lastRecoverFailure) log.warn("결제 복구 tick 실패: exception={}", type)
                lastRecoverFailure = type
            }
    }

    @Scheduled(fixedDelayString = "\${billing.tick.watch-interval:PT30S}", scheduler = BILLING_WATCH_SCHEDULER)
    fun watch() {
        runCatching { runBillingWatchTickService() }
            .onSuccess { lastWatchFailure = null }
            .also { metrics.tick(BillingMetrics.TICK_WATCH, it.isSuccess) }
            .onFailure {
                val type = it.javaClass.simpleName
                if (type != lastWatchFailure) log.warn("결제 감시 tick 실패: exception={}", type)
                lastWatchFailure = type
            }
    }

    @Scheduled(fixedDelayString = "\${billing.tick.renew-interval:PT1M}", scheduler = BILLING_RENEW_SCHEDULER)
    fun renew() {
        runCatching { runBillingRenewalTickService() }
            .onSuccess { lastRenewFailure = null }
            .also { metrics.tick(BillingMetrics.TICK_RENEW, it.isSuccess) }
            .onFailure {
                val type = it.javaClass.simpleName
                if (type != lastRenewFailure) log.warn("결제 갱신 tick 실패: exception={}", type)
                lastRenewFailure = type
            }
    }
}
