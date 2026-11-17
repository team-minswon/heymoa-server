package com.heymoa.diarization.presentation.scheduler

import com.heymoa.diarization.application.DiarizationAssemblyDrainer
import com.heymoa.diarization.application.RecoverStaleDiarizationJobsService
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
class DiarizationScheduler(
    private val assemblyDrainer: DiarizationAssemblyDrainer,
    private val recoverStaleDiarizationJobs: RecoverStaleDiarizationJobsService,
) {
    @Scheduled(fixedDelayString = "\${diarization.assemble-interval}")
    fun wakeAssembly() {
        assemblyDrainer.wake()
    }

    @Scheduled(fixedDelayString = "\${diarization.watchdog.interval}")
    fun recover() {
        recoverStaleDiarizationJobs()
    }
}
