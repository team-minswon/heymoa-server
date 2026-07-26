package com.heymoa.agentchat.infra

import org.slf4j.MDC
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.task.TaskDecorator
import org.springframework.scheduling.concurrent.CustomizableThreadFactory
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService

/**
 * agent 채팅 SSE 중계 전용 executor. 일반 applicationTaskExecutor·STOMP 스케줄러(heartbeat)와 분리해,
 * 오래 열리는 스트림이 공용 스레드를 점유하지 않게 한다.
 */
@Configuration
class AgentChatExecutorConfig {
    @Bean(AGENT_CHAT_SSE_EXECUTOR, destroyMethod = "shutdown")
    fun agentChatSseExecutor(): ThreadPoolTaskExecutor = ThreadPoolTaskExecutor().apply {
        // SSE 스트림은 수명 내내 스레드를 점유하므로 큐잉이 곧 굶주림이다.
        // core=max로 즉시 확장하고 queue=0(SynchronousQueue)으로 초과 요청은 즉시 거부한다.
        corePoolSize = MAX_CONCURRENT_STREAMS
        maxPoolSize = MAX_CONCURRENT_STREAMS
        queueCapacity = 0
        setAllowCoreThreadTimeOut(true) // 유휴 스레드는 keepAlive 후 회수
        keepAliveSeconds = 60
        setThreadNamePrefix("agent-chat-sse-")
        // 요청 스레드의 MDC를 중계 스레드로 옮긴다. 안 하면 SSE 중계 실패 로그에 requestId가
        // 안 붙어, 상관 ID가 가장 필요한 장시간 요청을 추적할 수 없다.
        setTaskDecorator(mdcPropagating())
        initialize()
    }

    /**
     * web 방향 heartbeat 전용 스케줄러. 중계 executor와 **분리해야** 한다 — 중계 스레드가 상한(32)까지
     * 다 차도 이미 열린 스트림의 keepalive는 계속 나가야 하기 때문이다.
     *
     * 작업은 comment 한 줄 전송이지만 emitter.send는 서블릿 출력의 blocking write다 — 읽지 않는
     * 클라이언트로 소켓 버퍼가 차면 그 스레드는 실패도 반환도 하지 않고 묶인다. 스레드가 소수면
     * 느린 클라이언트 몇이 나머지 스트림의 keepalive를 통째로 굶길 수 있어 스트림 상한의 1/4로 잡았다.
     * ponytail: 고정 풀. 스트림 상한을 크게 올릴 때는 스트림당 하나가 아니라 이 비율을 다시 본다.
     */
    @Bean(AGENT_CHAT_HEARTBEAT_SCHEDULER, destroyMethod = "shutdownNow")
    fun agentChatHeartbeatScheduler(): ScheduledExecutorService = Executors.newScheduledThreadPool(
        HEARTBEAT_THREADS,
        CustomizableThreadFactory("agent-chat-heartbeat-"),
    )

    /**
     * 제출 시점의 MDC를 작업 스레드에 복사하고 끝나면 되돌립니다.
     *
     * 되돌리는 것이 지우는 것보다 중요합니다 — 풀 스레드는 재사용되므로, 그냥 clear 하면
     * 그 스레드가 원래 들고 있던 맥락까지 날아갑니다.
     */
    private fun mdcPropagating() = TaskDecorator { runnable ->
        val submitted = MDC.getCopyOfContextMap()
        Runnable {
            val previous = MDC.getCopyOfContextMap()
            if (submitted != null) MDC.setContextMap(submitted) else MDC.clear()
            try {
                runnable.run()
            } finally {
                if (previous != null) MDC.setContextMap(previous) else MDC.clear()
            }
        }
    }

    companion object {
        const val AGENT_CHAT_SSE_EXECUTOR = "agentChatSseExecutor"
        const val AGENT_CHAT_HEARTBEAT_SCHEDULER = "agentChatHeartbeatScheduler"
        private const val MAX_CONCURRENT_STREAMS = 32
        private const val HEARTBEAT_THREADS = MAX_CONCURRENT_STREAMS / 4
    }
}
