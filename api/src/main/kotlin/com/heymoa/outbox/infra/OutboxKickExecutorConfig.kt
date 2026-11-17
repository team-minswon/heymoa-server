package com.heymoa.outbox.infra

import com.heymoa.common.infra.scheduling.MdcTaskDecorator
import com.heymoa.shared.infra.OUTBOX_KICK_EXECUTOR
import org.slf4j.LoggerFactory
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.EnableAsync
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import java.util.concurrent.RejectedExecutionHandler

@Configuration
@EnableAsync
class OutboxKickExecutorConfig {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 가득 차면 버리고 WARN 만 남깁니다(poller 가 보냅니다). `@Async` 제출은 커밋 콜백 안이라 거부 예외를 던지면 커밋된 요청이 오류로 끝납니다. */
    @Bean(OUTBOX_KICK_EXECUTOR)
    fun outboxKickExecutor(): ThreadPoolTaskExecutor = ThreadPoolTaskExecutor().apply {
        corePoolSize = THREADS
        maxPoolSize = THREADS
        queueCapacity = QUEUE
        setThreadNamePrefix("outbox-kick-")
        setTaskDecorator(MdcTaskDecorator())
        setRejectedExecutionHandler(
            RejectedExecutionHandler { _, _ -> log.warn("아웃박스 즉시 발행 거절: queue={}", QUEUE) },
        )
        setWaitForTasksToCompleteOnShutdown(false)
    }

    companion object {
        private const val THREADS = 2
        private const val QUEUE = 200
    }
}
