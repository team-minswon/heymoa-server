package com.heymoa.diarization.presentation.scheduler

import com.heymoa.diarization.application.DiarizationAssemblyDrainer
import com.heymoa.diarization.application.RecoverStaleDiarizationJobsService
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 조립 유스케이스를 주기 실행하는 어댑터. */
@Component
class DiarizationScheduler(
    private val assemblyDrainer: DiarizationAssemblyDrainer,
    private val recoverStaleDiarizationJobs: RecoverStaleDiarizationJobsService,
) {
    /**
     * 조립을 직접 하지 않고 조립 실행기를 깨운다. 조립은 전용 실행기에서 밀린 잡이 없어질 때까지 이어
     * 돌므로 스케줄러 스레드가 몇십 초씩 묶이지 않는다 (APP-749). 이 주기는 커밋 직후 깨움이 놓친 잡과,
     * 회의 종료 요청을 받지 않은 다른 서버가 밀린 잡을 집는 통로다.
     */
    @Scheduled(fixedDelayString = "\${diarization.assemble-interval}")
    fun wakeAssembly() {
        assemblyDrainer.wake()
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
