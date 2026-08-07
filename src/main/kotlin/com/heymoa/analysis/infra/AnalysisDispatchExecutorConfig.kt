package com.heymoa.analysis.infra

import org.slf4j.MDC
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.task.TaskDecorator
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor

/**
 * 분석 디스패치 전용 executor. 회의 종료 요청 스레드가 heymoa-ai 왕복을 기다리지 않게
 * 디스패치를 여기로 넘긴다 — 202는 잡을 만들었다는 뜻이지 분석이 접수됐다는 뜻이 아니다.
 *
 * **초대 이메일 executor를 같이 쓰지 않는다.** SES가 밀리면 큐가 이메일로 차고, 그 뒤에 온
 * 분석 디스패치가 메일 발송 뒤로 줄을 선다. 둘은 서로의 지연을 물려받을 이유가 없다.
 */
@Configuration
class AnalysisDispatchExecutorConfig {
    @Bean(ANALYSIS_DISPATCH_EXECUTOR, destroyMethod = "shutdown")
    fun analysisDispatchExecutor(): ThreadPoolTaskExecutor = ThreadPoolTaskExecutor().apply {
        // 디스패치 하나는 전사 조회 + POST 한 번이다. 회의는 정시에 몰려 끝나므로 1개로는
        // 느린 왕복 하나가 뒤를 다 막는다. core와 max를 같게 두는 것은 ThreadPoolExecutor가
        // **큐가 다 찬 뒤에야** core 위로 스레드를 늘리기 때문이다 — 큐가 100이면 max를
        // 키워도 사실상 도달하지 않아, 있으나 마나 한 값이 설정에 남는다.
        corePoolSize = 2
        maxPoolSize = 2
        queueCapacity = 100
        setThreadNamePrefix("analysis-dispatch-")
        // 큐가 넘치면 CallerRunsPolicy로 요청 스레드에 되돌리지 않는다 — 그러면 이 분리가
        // 가장 필요한 순간(밀릴 때)에 정확히 무효가 된다. 기본 거부 정책으로 던지고
        // 호출부가 WARN만 남긴다. 잡은 PENDING으로 남아 워치독이 줍는다.
        //
        // 같은 이유로 종료 시 큐를 기다리지 않는다(setWaitForTasksToCompleteOnShutdown 기본값
        // false). 재배포로 버려진 디스패치도 잡 행이 남아 있어 워치독의 회수 대상이다.
        setTaskDecorator(mdcPropagating())
        initialize()
    }

    /**
     * 제출 시점의 MDC를 작업 스레드에 복사하고 끝나면 되돌린다. 안 하면 디스패치 실패 로그에
     * requestId가 안 붙어, 202를 받은 요청과 그 뒤의 실패를 이을 수 없다.
     */
    private fun mdcPropagating(): TaskDecorator = TaskDecorator { task ->
        val submitted = MDC.getCopyOfContextMap()
        Runnable {
            val previous = MDC.getCopyOfContextMap()
            if (submitted != null) MDC.setContextMap(submitted) else MDC.clear()
            try {
                task.run()
            } finally {
                if (previous != null) MDC.setContextMap(previous) else MDC.clear()
            }
        }
    }

    companion object {
        const val ANALYSIS_DISPATCH_EXECUTOR = "analysisDispatchExecutor"
    }
}
