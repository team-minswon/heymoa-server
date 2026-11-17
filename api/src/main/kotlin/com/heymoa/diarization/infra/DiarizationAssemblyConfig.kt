package com.heymoa.diarization.infra

import com.heymoa.diarization.application.AssembleDiarizationJobService
import com.heymoa.diarization.application.DiarizationAssemblyDrainer
import com.heymoa.shared.infra.DiarizationProperties
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import java.util.concurrent.Executor

@Configuration
class DiarizationAssemblyConfig {
    @Bean(DIARIZATION_ASSEMBLY_EXECUTOR, destroyMethod = "shutdown")
    fun diarizationAssemblyExecutor(properties: DiarizationProperties): ThreadPoolTaskExecutor =
        ThreadPoolTaskExecutor().apply {
            corePoolSize = properties.assembleConcurrency
            maxPoolSize = properties.assembleConcurrency
            queueCapacity = 0
            setThreadNamePrefix("diarization-assembly-")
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
