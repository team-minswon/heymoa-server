package com.heymoa.shared.infra.posthog

import com.heymoa.shared.infra.PRODUCT_EVENT_EXECUTOR
import org.slf4j.LoggerFactory
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import java.util.concurrent.RejectedExecutionHandler

@Configuration
class PostHogExecutorConfig {
    private val log = LoggerFactory.getLogger(javaClass)

    @Bean(PRODUCT_EVENT_EXECUTOR)
    fun productEventExecutor(): ThreadPoolTaskExecutor = ThreadPoolTaskExecutor().apply {
        corePoolSize = THREADS
        maxPoolSize = THREADS
        queueCapacity = QUEUE
        setThreadNamePrefix("product-event-")
        setRejectedExecutionHandler(
            RejectedExecutionHandler { _, _ -> log.warn("제품 사건 전송 거절: queue={}", QUEUE) },
        )
        setWaitForTasksToCompleteOnShutdown(false)
    }

    private companion object {
        const val THREADS = 1
        const val QUEUE = 1_000
    }
}
