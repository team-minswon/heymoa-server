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
 * agent 채팅 전용 executor 둘. 일반 `applicationTaskExecutor`·STOMP 스케줄러와 분리해, 오래
 * 도는 작업이 공용 스레드를 점유하지 않게 한다.
 *
 * **턴 실행과 구독을 한 풀에 두지 않는다.** 한 풀이면 구독 거부가 곧 **턴의 죽음**이 된다 —
 * 브라우저가 하나 더 붙는 것이 답을 만들던 실행을 밀어내는 셈이다. 세는 것이 서로 다르다:
 * 하나는 **동시에 도는 턴**이고 다른 하나는 **붙어 있는 연결**이다.
 */
@Configuration
class AgentChatExecutorConfig {
    /**
     * **동시에 도는 턴**을 센다. 릴레이는 수명 내내 스레드를 점유하므로 큐잉이 곧 굶주림이다 —
     * `queue=0`이라 33번째는 기다리지 않고 즉시 거부되고, 호출부가 그 거부를
     * `FAILED(CAPACITY_EXCEEDED)`로 굳혀 알린다. **거부가 조용히 사라지면 안 된다**: 턴 행이
     * 이미 있어 화면이 영원히 스피너가 된다.
     *
     * 32는 **heymoa-ai의 동시 처리 용량에 묶인 값**이라 서버만 올릴 수 없다. 대화가 여럿 살면
     * 한 사람이 슬롯을 여럿 먹는다. 되짚을 신호는 `agentchat.turn.active`가 32에 붙는 빈도이고,
     * 손대는 순서는 **큐 크기 → 풀 크기**다.
     */
    @Bean(AGENT_CHAT_TURN_EXECUTOR, destroyMethod = "shutdown")
    fun agentChatTurnExecutor(): ThreadPoolTaskExecutor = ThreadPoolTaskExecutor().apply {
        corePoolSize = MAX_CONCURRENT_TURNS
        maxPoolSize = MAX_CONCURRENT_TURNS
        queueCapacity = 0
        setAllowCoreThreadTimeOut(true)
        keepAliveSeconds = 60
        setThreadNamePrefix("agent-chat-turn-")
        // 요청 스레드의 MDC를 중계 스레드로 옮긴다. 안 하면 중계 실패 로그에 requestId가 안 붙어,
        // 상관 ID가 가장 필요한 장시간 작업을 추적할 수 없다.
        setTaskDecorator(mdcPropagating())
        initialize()
    }

    /**
     * **붙어 있는 연결**을 센다. 턴보다 넉넉한 이유: 한 턴에 탭이 여럿 붙을 수 있고, 여기서
     * 거부되는 것은 **503일 뿐 턴은 계속 돈다.** 브라우저가 다시 붙으면 이어받는다.
     *
     * 64도 안 잰 값이다. 「사람당 탭 몇 개」를 재고 다시 정해야 한다.
     */
    @Bean(AGENT_CHAT_SUBSCRIPTION_EXECUTOR, destroyMethod = "shutdown")
    fun agentChatSubscriptionExecutor(): ThreadPoolTaskExecutor = ThreadPoolTaskExecutor().apply {
        corePoolSize = MAX_CONCURRENT_SUBSCRIPTIONS
        maxPoolSize = MAX_CONCURRENT_SUBSCRIPTIONS
        queueCapacity = 0
        setAllowCoreThreadTimeOut(true)
        keepAliveSeconds = 60
        setThreadNamePrefix("agent-chat-sub-")
        setTaskDecorator(mdcPropagating())
        initialize()
    }

    /**
     * web 방향 heartbeat 전용 스케줄러. 중계 executor와 **분리해야** 한다 — 중계 스레드가 상한까지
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
        const val AGENT_CHAT_TURN_EXECUTOR = "agentChatTurnExecutor"
        const val AGENT_CHAT_SUBSCRIPTION_EXECUTOR = "agentChatSubscriptionExecutor"
        const val AGENT_CHAT_HEARTBEAT_SCHEDULER = "agentChatHeartbeatScheduler"

        /** 동시에 **도는 턴**. heymoa-ai의 처리 용량에 묶인 값이라 서버만 못 올린다. */
        const val MAX_CONCURRENT_TURNS = 32

        /** 동시에 **붙어 있는 연결**. 여기서 거부되면 503이고 턴은 계속 돈다. */
        const val MAX_CONCURRENT_SUBSCRIPTIONS = 64

        private const val HEARTBEAT_THREADS = MAX_CONCURRENT_SUBSCRIPTIONS / 4
    }
}
