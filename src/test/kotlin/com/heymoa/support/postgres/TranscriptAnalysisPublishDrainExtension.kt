package com.heymoa.support.postgres

import com.heymoa.proposal.application.PublishTranscriptAnalysisRunService
import com.heymoa.proposal.application.TranscriptAnalysisRunQueryDao
import com.heymoa.proposal.infra.TranscriptAnalysisPublishProperties
import org.junit.jupiter.api.extension.BeforeEachCallback
import org.junit.jupiter.api.extension.ExtensionContext
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.getBean
import org.springframework.test.context.junit.jupiter.SpringExtension
import java.time.Duration

/**
 * 앞 검사가 남긴 발행 대기를 비운 뒤 표를 비우게 한다.
 *
 * kick 은 스케줄러 스레드에서 돌아 검사 경계를 넘는다. 그 트랜잭션이 run 행을 잠근 채 판 표를
 * 읽는 동안 다음 검사의 TRUNCATE 가 들어오면 서로 기다려 deadlock 이 되고, Postgres 가 어느
 * 쪽을 죽일지는 정해져 있지 않다.
 *
 * **기다리기만 하지 않고 직접 돈다.** kick 은 원래 best-effort 다 — 얹혀서 아직 시작하지 않은
 * kick 이 있으면 그 사이의 run 은 얹히지 않고, 운영에서는 주기 tick 이 그것을 줍는다. 그런데
 * **검사에는 시계가 없어서**(`SchedulingConfig.Enable` 이 `@Profile("!test")`) 그 run 은 영영
 * 대기로 남는다. 기다리기만 하던 동안 여기서 [DRAIN_TIMEOUT] 을 통째로 태우고 조용히 포기했고,
 * 그 30초가 **스위트에서 가장 느린 한 건**이었다. 여기서 스위퍼를 직접 부르는 것이 곧 tick 이다.
 *
 * kick 을 끈 컨텍스트에는 기다릴 것이 없다. 거기서는 대기가 0 이 될 일도 없으므로 건너뛴다.
 */
class TranscriptAnalysisPublishDrainExtension : BeforeEachCallback {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun beforeEach(context: ExtensionContext) {
        val applicationContext = SpringExtension.getApplicationContext(context)
        val properties = applicationContext.getBean<TranscriptAnalysisPublishProperties>()
        if (!properties.kick) return

        val runQueryDao = applicationContext.getBean<TranscriptAnalysisRunQueryDao>()
        val publishService = applicationContext.getBean<PublishTranscriptAnalysisRunService>()
        val deadline = System.nanoTime() + DRAIN_TIMEOUT.toNanos()
        while (true) {
            val pending = runQueryDao.findPublishBacklog().pending
            if (pending == 0L) return
            if (System.nanoTime() >= deadline) {
                // 넘기면 포기하고 위의 deadlock 을 연다. **조용히 넘어가지는 않는다** — 직접
                // 돌려도 안 빠졌다면 스위퍼가 못 집는 행이 있다는 뜻이고, 그건 여기서 30초를
                // 태울 일이 아니라 볼 일이다.
                log.warn("발행 대기가 안 빠져 그대로 지웁니다: pending={}", pending)
                return
            }
            // 다른 스레드의 kick 이 이미 잡은 행은 SKIP LOCKED 로 비켜 간다. 두 번 발행되지 않는다.
            publishService(properties.batchSize)
            Thread.sleep(POLL_MILLIS)
        }
    }

    private companion object {
        val DRAIN_TIMEOUT: Duration = Duration.ofSeconds(5)
        const val POLL_MILLIS = 20L
    }
}
