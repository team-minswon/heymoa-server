package com.heymoa.diarization.infra

import com.heymoa.diarization.application.AssembleDiarizationJobService
import com.heymoa.diarization.application.DiarizationAssemblyDrainer
import com.heymoa.shared.infra.DiarizationProperties
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import java.util.concurrent.Executor

/**
 * 화자 분리 조립 전용 실행기와 그 위에서 도는 드레이너 (APP-749).
 *
 * **공용 `taskScheduler` 에 얹지 않는다.** 긴 회의는 조립 하나가 30초 남짓(최대 50초) 걸려 그 풀의
 * 다른 주기 작업을 붙잡는다. 늦으면 사용자 작업이 끊기는 것은 이미 전용 풀로 나갔고(전사 리스),
 * 조립도 같은 이유로 나간다.
 */
@Configuration
class DiarizationAssemblyConfig {
    @Bean(DIARIZATION_ASSEMBLY_EXECUTOR, destroyMethod = "shutdown")
    fun diarizationAssemblyExecutor(properties: DiarizationProperties): ThreadPoolTaskExecutor =
        ThreadPoolTaskExecutor().apply {
            // 드레이너가 동시 수를 이미 자르므로 큐가 필요 없다. core 와 max 를 같게 두는 이유는
            // AnalysisDispatchExecutorConfig 에 적혀 있다.
            corePoolSize = properties.assembleConcurrency
            maxPoolSize = properties.assembleConcurrency
            queueCapacity = 0
            setThreadNamePrefix("diarization-assembly-")
            // 종료 때 기다리지 않는다. 배포는 어차피 조립을 끊고(lease 가 풀려 다시 집힌다), 기다리면
            // 최대 수십 초 종료가 늘어난다.
            initialize()
        }

    @Bean
    fun diarizationAssemblyDrainer(
        @Qualifier(DIARIZATION_ASSEMBLY_EXECUTOR) executor: Executor,
        assemble: AssembleDiarizationJobService,
        properties: DiarizationProperties,
    ): DiarizationAssemblyDrainer = DiarizationAssemblyDrainer(executor, properties.assembleConcurrency) { assemble() }

    companion object {
        const val DIARIZATION_ASSEMBLY_EXECUTOR = "diarizationAssemblyExecutor"
    }
}
