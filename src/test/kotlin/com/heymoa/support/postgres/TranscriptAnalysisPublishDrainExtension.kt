package com.heymoa.support.postgres

import com.heymoa.proposal.application.TranscriptAnalysisRunQueryDao
import com.heymoa.proposal.presentation.scheduler.TranscriptAnalysisPublishScheduler
import org.junit.jupiter.api.extension.BeforeEachCallback
import org.junit.jupiter.api.extension.ExtensionContext
import org.springframework.beans.factory.getBean
import org.springframework.test.context.junit.jupiter.SpringExtension
import java.time.Duration

/**
 * 앞 검사의 apply 가 얹은 발행 kick 이 끝나기를 기다린 뒤 표를 비운다.
 *
 * kick 은 스케줄러 스레드에서 돌아 검사 경계를 넘는다. 그 트랜잭션이 run 행을 잠근 채 판 표를
 * 읽는 동안 다음 검사의 TRUNCATE 가 들어오면 서로 기다려 deadlock 이 되고, Postgres 가 어느
 * 쪽을 죽일지는 정해져 있지 않다 — 스위퍼가 죽으면 그 run 은 다음 tick(테스트에서는 한 시간)까지
 * 발행되지 않는다. 대기가 0 이면 마지막 스위퍼가 커밋한 것이다.
 *
 * 발행을 끈 컨텍스트에는 기다릴 kick 이 없다. 거기서는 대기가 0 이 될 일도 없으므로 건너뛴다.
 */
class TranscriptAnalysisPublishDrainExtension : BeforeEachCallback {
    override fun beforeEach(context: ExtensionContext) {
        val applicationContext = SpringExtension.getApplicationContext(context)
        if (applicationContext.getBeanNamesForType(TranscriptAnalysisPublishScheduler::class.java).isEmpty()) return

        val runQueryDao = applicationContext.getBean<TranscriptAnalysisRunQueryDao>()
        val deadline = System.nanoTime() + DRAIN_TIMEOUT.toNanos()
        while (runQueryDao.findPublishBacklog().pending > 0 && System.nanoTime() < deadline) {
            Thread.sleep(POLL_MILLIS)
        }
    }

    private companion object {
        /** 넘기면 **조용히 포기하고** 위의 deadlock 을 연다. 5 초는 CI 에서 모자랐다. */
        val DRAIN_TIMEOUT: Duration = Duration.ofSeconds(30)
        const val POLL_MILLIS = 20L
    }
}
