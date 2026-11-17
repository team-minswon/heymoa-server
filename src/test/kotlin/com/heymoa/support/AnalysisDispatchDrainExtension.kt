package com.heymoa.support

import com.heymoa.shared.infra.ANALYSIS_DISPATCH_EXECUTOR
import org.junit.jupiter.api.extension.BeforeEachCallback
import org.junit.jupiter.api.extension.ExtensionContext
import org.springframework.context.ApplicationContext
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import org.springframework.test.context.junit.jupiter.SpringExtension
import java.time.Duration

/** 앞 검사가 넘긴 요청 보관이 끝나기를 기다립니다. 그 트랜잭션에 다음 검사의 TRUNCATE 가 겹치면 deadlock 이 되고, Postgres 가 어느 쪽을 죽일지는 정해져 있지 않습니다. */
class AnalysisDispatchDrainExtension : BeforeEachCallback {
    override fun beforeEach(context: ExtensionContext) {
        drain(SpringExtension.getApplicationContext(context), context.displayName)
    }

    internal fun drain(applicationContext: ApplicationContext, testName: String, timeout: Duration = DRAIN_TIMEOUT) {
        val executor = applicationContext
            .getBean(ANALYSIS_DISPATCH_EXECUTOR, ThreadPoolTaskExecutor::class.java)
        val deadline = System.nanoTime() + timeout.toNanos()
        while (System.nanoTime() < deadline) {
            val pool = executor.threadPoolExecutor
            if (pool.activeCount == 0 && pool.queue.isEmpty()) return
            Thread.sleep(POLL_MILLIS)
        }
        throw AssertionError("분석 전송 배수 시한 초과: test=$testName")
    }

    private companion object {
        val DRAIN_TIMEOUT: Duration = Duration.ofSeconds(10)
        const val POLL_MILLIS = 20L
    }
}
