package com.heymoa.auth.application

import com.heymoa.auth.infra.persistence.DesktopAuthFlowJpaRepository
import com.heymoa.shared.infra.DesktopAuthProperties
import io.micrometer.core.instrument.MeterRegistry
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Duration
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

@Service
class CleanupDesktopAuthService(
    private val handler: DesktopAuthHandler,
    private val repository: DesktopAuthFlowJpaRepository,
    private val properties: DesktopAuthProperties,
    private val registry: MeterRegistry,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val backlog = AtomicLong()
    private val oldestDelay = AtomicLong()
    private var lastFailure: String? = null

    init {
        registry.gauge("heymoa.desktop.login.expired.backlog", backlog)
        registry.gauge("heymoa.desktop.login.expired.oldest.seconds", oldestDelay)
    }

    operator fun invoke(): Int {
        val started = System.nanoTime()
        var deleted = 0
        try {
            for (batch in 1..properties.cleanupMaxBatches) {
                if (System.nanoTime() - started >= properties.cleanupBudget.toNanos()) break
                // handler 프록시 호출마다 별도 트랜잭션이 종료됩니다.
                val count = handler.deleteExpiredBatch(properties.cleanupBatchSize)
                deleted += count
                registry.counter("heymoa.desktop.login.cleanup.deleted").increment(count.toDouble())
                if (count < properties.cleanupBatchSize) break
            }
            val now = clock.instant()
            backlog.set(repository.countExpired(now))
            oldestDelay.set(
                repository.oldestExpired(now)?.let {
                    Duration.between(it, now).seconds.coerceAtLeast(0)
                } ?: 0,
            )
            registry.counter("heymoa.desktop.login.cleanup.runs", "result", "success").increment()
            lastFailure = null
            if (deleted > 0) log.info("데스크톱 로그인 만료 정리 완료: count={}, backlog={}", deleted, backlog.get())
        } catch (e: Exception) {
            registry.counter("heymoa.desktop.login.cleanup.runs", "result", "failure").increment()
            val failure = e.javaClass.name
            if (lastFailure != failure) log.warn("데스크톱 로그인 만료 정리 실패: exception={}", e.javaClass.simpleName)
            lastFailure = failure
            throw e
        } finally {
            registry.timer(
                "heymoa.desktop.login.cleanup.elapsed",
            ).record(System.nanoTime() - started, TimeUnit.NANOSECONDS)
        }
        return deleted
    }
}
