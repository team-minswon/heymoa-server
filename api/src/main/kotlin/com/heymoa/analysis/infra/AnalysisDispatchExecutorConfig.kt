package com.heymoa.analysis.infra

import com.heymoa.common.infra.scheduling.MdcTaskDecorator
import com.heymoa.shared.infra.ANALYSIS_DISPATCH_EXECUTOR
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor

@Configuration
class AnalysisDispatchExecutorConfig {
    @Bean(ANALYSIS_DISPATCH_EXECUTOR, destroyMethod = "shutdown")
    fun analysisDispatchExecutor(): ThreadPoolTaskExecutor = ThreadPoolTaskExecutor().apply {
        // ThreadPoolExecutor 는 큐가 다 찬 뒤에야 core 위로 스레드를 늘리므로 core 와 max 를 같게 둡니다.
        corePoolSize = 2
        maxPoolSize = 2
        queueCapacity = 100
        setThreadNamePrefix("analysis-dispatch-")
        setTaskDecorator(MdcTaskDecorator())
        initialize()
    }
}
