package com.heymoa.outbox.infra

import com.heymoa.common.infra.scheduling.MdcTaskDecorator
import org.slf4j.LoggerFactory
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.EnableAsync
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import java.util.concurrent.RejectedExecutionHandler

/**
 * `@Async` 를 쓰는 곳은 [com.heymoa.outbox.application.OutboxCommitKick] 하나다. 이름을 지정하지 않은
 * `@Async` 는 쓰지 않는다 -- 기본 실행기로 떨어지면 스레드 수 상한이 어디에도 없다.
 */
@Configuration
@EnableAsync
class OutboxKickExecutorConfig {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 커밋 직후 시도 전용이다. 일 하나가 행 하나를 집어 큐에 보내는 것뿐이라 스레드 둘이면 쓰기
     * 속도를 넘는다. core 와 max 를 같게 두는 이유는 [com.heymoa.analysis.infra.AnalysisDispatchExecutorConfig]
     * 에 적혀 있다.
     *
     * **가득 차면 버리고 WARN 만 남긴다.** 버려진 행은 poller 가 보내므로 유실이 아니다. 예외를 던지지 않는
     * 것이 중요하다 -- `@Async` 는 제출이 요청 스레드의 커밋 콜백 안에서 일어나서, 거부 예외가 던져지면
     * 이미 커밋된 요청이 오류로 끝난다. 호출자 스레드에서 돌리는 정책은 요청을 막아 쓰지 않는다.
     */
    @Bean(OUTBOX_KICK_EXECUTOR)
    fun outboxKickExecutor(): ThreadPoolTaskExecutor = ThreadPoolTaskExecutor().apply {
        corePoolSize = THREADS
        maxPoolSize = THREADS
        queueCapacity = QUEUE
        setThreadNamePrefix("outbox-kick-")
        setTaskDecorator(MdcTaskDecorator())
        setRejectedExecutionHandler(
            RejectedExecutionHandler { _, _ -> log.warn("아웃박스 즉시 발행을 버립니다. poller 가 보냅니다: queue={}", QUEUE) },
        )
        // 종료 때 대기열은 버린다. poller 가 이어받는다
        setWaitForTasksToCompleteOnShutdown(false)
    }

    companion object {
        const val OUTBOX_KICK_EXECUTOR = "outboxKickExecutor"
        private const val THREADS = 2
        private const val QUEUE = 200
    }
}
