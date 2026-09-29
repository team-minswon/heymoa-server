package com.heymoa.analysis.infra

import org.slf4j.MDC
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.task.TaskDecorator
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor

/**
 * 분석 요청 전용 executor. 회의 분석은 요청 보관(원본 전체 읽기와 본문 굳히기)을, 개념 요약은 보관과 heymoa-ai
 * 전송을 여기로 넘겨 커밋 뒤 계기가 기다리지 않게 한다. 회의 분석을 ai 로 보내는 것은 아웃박스다(APP-752).
 *
 * **초대 이메일 executor를 같이 쓰지 않는다.** SES가 밀리면 큐가 이메일로 차고, 그 뒤에 온
 * 분석 디스패치가 메일 발송 뒤로 줄을 선다. 둘은 서로의 지연을 물려받을 이유가 없다.
 */
@Configuration
class AnalysisDispatchExecutorConfig {
    @Bean(ANALYSIS_DISPATCH_EXECUTOR, destroyMethod = "shutdown")
    fun analysisDispatchExecutor(): ThreadPoolTaskExecutor = ThreadPoolTaskExecutor().apply {
        // 요청 하나는 원본 조회 + 보관(개념 요약은 + POST 한 번)이다. 회의는 정시에 몰려 끝나므로 1개로는
        // 느린 왕복 하나가 뒤를 다 막는다. core와 max를 같게 두는 것은 ThreadPoolExecutor가
        // **큐가 다 찬 뒤에야** core 위로 스레드를 늘리기 때문이다 — 큐가 100이면 max를
        // 키워도 사실상 도달하지 않아, 있으나 마나 한 값이 설정에 남는다.
        corePoolSize = 2
        maxPoolSize = 2
        queueCapacity = 100
        setThreadNamePrefix("analysis-dispatch-")
        // 큐가 넘치면 CallerRunsPolicy로 요청 스레드에 되돌리지 않는다 — 그러면 이 분리가
        // 가장 필요한 순간(밀릴 때)에 정확히 무효가 된다. 기본 거부 정책으로 던지고
        // 호출부가 WARN만 남긴다. 요청 행이 없으니 흐름 상태가 요청 전으로 남아 회의 시작자가 재요청한다.
        //
        // 같은 이유로 종료 시 큐를 기다리지 않는다(setWaitForTasksToCompleteOnShutdown 기본값
        // false). 재배포로 버려지는 것은 아직 보관 전인 회의 분석 요청뿐이라 흐름 상태가 요청 전으로 남고, 다음 계기나
        // 재요청으로 푼다. 보관한 요청은 아웃박스 행이라 버려지지 않는다.
        setTaskDecorator(mdcPropagating())
        initialize()
    }

    /**
     * 제출 시점의 MDC를 작업 스레드에 복사하고 끝나면 되돌린다. 안 하면 전송 실패 로그에
     * requestId가 안 붙어, 계기를 만든 요청과 그 뒤의 실패를 이을 수 없다.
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
