package com.heymoa.support.postgres

import com.heymoa.proposal.application.PublishTranscriptAnalysisRunService
import com.heymoa.proposal.application.TranscriptAnalysisRunQueryDao
import com.heymoa.proposal.infra.TranscriptAnalysisPublishProperties
import org.junit.jupiter.api.extension.BeforeEachCallback
import org.junit.jupiter.api.extension.ExtensionContext
import org.springframework.beans.factory.getBean
import org.springframework.context.ApplicationContext
import org.springframework.test.context.junit.jupiter.SpringExtension
import java.time.Duration

/** 앞 검사가 남긴 발행 대기를 비운 뒤 표를 비웁니다. kick 트랜잭션에 다음 검사의 TRUNCATE 가 겹치면 deadlock 이 되고, Postgres 가 어느 쪽을 죽일지는 정해져 있지 않습니다. */
class TranscriptAnalysisPublishDrainExtension : BeforeEachCallback {
    override fun beforeEach(context: ExtensionContext) {
        drain(SpringExtension.getApplicationContext(context), context.displayName)
    }

    internal fun drain(applicationContext: ApplicationContext, testName: String, timeout: Duration = DRAIN_TIMEOUT) {
        val properties = applicationContext.getBean<TranscriptAnalysisPublishProperties>()
        if (!properties.kick) return

        val runQueryDao = applicationContext.getBean<TranscriptAnalysisRunQueryDao>()
        val publishService = applicationContext.getBean<PublishTranscriptAnalysisRunService>()
        val deadline = System.nanoTime() + timeout.toNanos()
        while (true) {
            val pending = runQueryDao.findPublishBacklog().pending
            if (pending == 0L) return
            if (System.nanoTime() >= deadline) {
                throw AssertionError("발행 대기 정리 시한 초과: test=$testName, pending=$pending")
            }
            publishService(properties.batchSize)
            Thread.sleep(POLL_MILLIS)
        }
    }

    private companion object {
        val DRAIN_TIMEOUT: Duration = Duration.ofSeconds(5)
        const val POLL_MILLIS = 20L
    }
}
