package com.heymoa.shared.infra.posthog

import com.heymoa.shared.infra.PRODUCT_EVENT_EXECUTOR
import org.slf4j.LoggerFactory
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import java.util.concurrent.RejectedExecutionHandler

/**
 * 제품 사건 전송 전용 풀. 사건은 커밋 콜백에서 넘어오는데, 그 자리는 요청 스레드라 바깥 호출을 하면 응답이 늦고
 * 커넥션도 아직 안 돌아와 있다(`OutboxCommitKick` 과 같은 이유).
 *
 * **가득 차면 버리고 WARN 만 남긴다.** 분석 사건 하나를 잃는 것은 괜찮고, 거부 예외가 커밋 콜백에서 던져져 이미
 * 커밋된 요청이 오류로 끝나는 것은 안 된다. 사건은 사람 행동 단위라 스레드 하나로 충분하다.
 *
 * MDC 를 옮기지 않는다 — `shared` 는 `common`(MDC 데코레이터)보다 아래 층이다. 실패 WARN 은 사건 이름만으로 충분하다.
 */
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
        // 종료 때 남은 사건은 버린다. 분석 사건이라 되살릴 것이 없다
        setWaitForTasksToCompleteOnShutdown(false)
    }

    private companion object {
        const val THREADS = 1
        const val QUEUE = 1_000
    }
}
