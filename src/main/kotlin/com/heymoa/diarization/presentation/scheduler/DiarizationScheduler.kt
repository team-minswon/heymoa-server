package com.heymoa.diarization.presentation.scheduler

import com.heymoa.diarization.application.AssembleDiarizationJobService
import com.heymoa.diarization.application.RecoverStaleDiarizationJobsService
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 조립 유스케이스를 주기 실행하는 어댑터. */
@Component
class DiarizationScheduler(
    private val assembleDiarizationJob: AssembleDiarizationJobService,
    private val recoverStaleDiarizationJobs: RecoverStaleDiarizationJobsService,
) {
    /**
     * **한 주기에 하나만 집는다.** 여럿을 돌리면 조립 하나가 몇 분인데 그동안 스케줄러
     * 스레드가 묶이고, 다음 주기가 밀려 lease 갱신까지 늦어진다.
     */
    @Scheduled(fixedDelayString = "\${diarization.assemble-interval}")
    fun run() {
        assembleDiarizationJob()
    }

    /**
     * webhook 이 유실된 잡을 조회로 줍는다. 조립과 **주기가 다르다** — 이쪽은 잡마다 업체를
     * 조회해서, 조립 주기를 따라가면 업체 호출이 그만큼 늘어난다 (APP-734).
     */
    @Scheduled(fixedDelayString = "\${diarization.watchdog.interval}")
    fun recover() {
        recoverStaleDiarizationJobs()
    }
}
