package com.heymoa.workspace.infra.email

import org.slf4j.MDC
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.task.TaskDecorator
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor

/**
 * 초대 이메일 발송 전용 executor. AFTER_COMMIT 콜백 안에서 SES를 동기 호출하면
 * 트랜잭션 동기화가 끝나기 전이라 발송 왕복 내내 Hikari 커넥션을 붙잡는다 —
 * 콜백은 여기에 넘기고 즉시 반환해 커넥션을 풀로 돌려보낸다.
 */
@Configuration
class InvitationEmailExecutorConfig {
    @Bean(INVITATION_EMAIL_EXECUTOR, destroyMethod = "shutdown")
    fun invitationEmailExecutor(): ThreadPoolTaskExecutor = ThreadPoolTaskExecutor().apply {
        // 발송은 짧은 단발 작업이라 스레드 1개 + 큐로 충분하다. 큐가 넘치면(즉, 발송이
        // 심각하게 밀리면) CallerRunsPolicy 대신 기본 거부 → 리스너 catch가 WARN으로 남긴다.
        corePoolSize = 1
        maxPoolSize = 2
        queueCapacity = 100
        setThreadNamePrefix("invitation-email-")
        // 종료 시 큐에 남은 발송을 버리지 않는다 — 초대는 이미 커밋됐는데 메일만 유실되면
        // 미가입자는 합류 경로가 없다. 10초 안에 못 비우면 그때는 재초대가 복구 경로
        setWaitForTasksToCompleteOnShutdown(true)
        setAwaitTerminationSeconds(10)
        // 요청 스레드의 MDC(requestId)를 발송 스레드로 옮긴다 — 발송 실패 로그를 요청과 연결한다
        setTaskDecorator(mdcPropagating())
        initialize()
    }

    private fun mdcPropagating(): TaskDecorator = TaskDecorator { task ->
        val context = MDC.getCopyOfContextMap()
        Runnable {
            val previous = MDC.getCopyOfContextMap()
            if (context != null) MDC.setContextMap(context) else MDC.clear()
            try {
                task.run()
            } finally {
                if (previous != null) MDC.setContextMap(previous) else MDC.clear()
            }
        }
    }

    companion object {
        const val INVITATION_EMAIL_EXECUTOR = "invitationEmailExecutor"
    }
}
