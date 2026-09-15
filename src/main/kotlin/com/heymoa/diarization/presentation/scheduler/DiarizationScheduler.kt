package com.heymoa.diarization.presentation.scheduler

import com.heymoa.diarization.application.AssembleDiarizationJobService
import com.heymoa.diarization.application.RecoverStaleDiarizationJobsService
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 조립 유스케이스를 주기 실행하는 어댑터. */
@Component
@ConditionalOnProperty(
    prefix = "diarization.watchdog",
    name = ["enabled"],
    havingValue = "true",
    matchIfMissing = true,
)
class DiarizationScheduler(
    private val assembleDiarizationJob: AssembleDiarizationJobService,
    private val recoverStaleDiarizationJobs: RecoverStaleDiarizationJobsService,
) {
    /**
     * **한 주기에 하나만 집는다.** 여럿을 돌리면 조립 하나가 몇 분인데 그동안 스케줄러
     * 스레드가 묶이고, 다음 주기가 밀려 lease 갱신까지 늦어진다.
     */
    @Scheduled(fixedDelayString = "\${diarization.watchdog.interval:PT1M}")
    fun run() {
        assembleDiarizationJob()
    }

    /**
     * webhook 이 유실된 잡을 조회로 줍는다. 조립과 **주기를 나누지 않는다** — 둘 다 가볍고,
     * 나누면 설정이 하나 더 늘면서 「어느 쪽이 안 도는가」를 가리기만 어려워진다.
     */
    @Scheduled(fixedDelayString = "\${diarization.watchdog.interval:PT1M}")
    fun recover() {
        recoverStaleDiarizationJobs()
    }
}
