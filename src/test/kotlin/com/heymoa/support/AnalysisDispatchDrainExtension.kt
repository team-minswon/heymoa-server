package com.heymoa.support

import com.heymoa.analysis.infra.AnalysisDispatchExecutorConfig.Companion.ANALYSIS_DISPATCH_EXECUTOR
import org.junit.jupiter.api.extension.BeforeEachCallback
import org.junit.jupiter.api.extension.ExtensionContext
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import org.springframework.test.context.junit.jupiter.SpringExtension
import java.time.Duration

/**
 * 앞 검사의 커밋 뒤 계기가 넘긴 요청 보관이 끝나기를 기다린다. 회의 분석 요청과 개념 요약 요청이 여기로 온다.
 *
 * 보관은 분석 전송 executor 스레드에서 돌아 검사 경계를 넘는다. 그 트랜잭션이 프로젝트 지식을 읽는 동안 다음 검사의
 * TRUNCATE 가 들어오면 서로 기다려 deadlock 이 되고, Postgres 가 어느 쪽을 죽일지는 정해져 있지 않다.
 * [com.heymoa.support.postgres.TranscriptAnalysisPublishDrainExtension] 와 같은 규율이다.
 */
class AnalysisDispatchDrainExtension : BeforeEachCallback {
    override fun beforeEach(context: ExtensionContext) {
        val executor = SpringExtension.getApplicationContext(context)
            .getBean(ANALYSIS_DISPATCH_EXECUTOR, ThreadPoolTaskExecutor::class.java)
        val deadline = System.nanoTime() + DRAIN_TIMEOUT.toNanos()
        while (System.nanoTime() < deadline) {
            val pool = executor.threadPoolExecutor
            if (pool.activeCount == 0 && pool.queue.isEmpty()) return
            Thread.sleep(POLL_MILLIS)
        }
        // 시한을 다 쓰고도 안 비었다. 이 검사가 막으려던 deadlock 이 그대로 날 수 있으니 단서를 남긴다
        log.warn("분석 전송 배수 시한 초과: test={}", context.displayName)
    }

    private companion object {
        val log: Logger = LoggerFactory.getLogger(AnalysisDispatchDrainExtension::class.java)

        val DRAIN_TIMEOUT: Duration = Duration.ofSeconds(10)
        const val POLL_MILLIS = 20L
    }
}
