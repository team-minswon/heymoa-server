package com.heymoa.diarization.application

import org.slf4j.LoggerFactory
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicInteger

class DiarizationAssemblyDrainer(
    private val executor: Executor,
    private val concurrency: Int,
    private val assemble: () -> Boolean,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val running = AtomicInteger()

    @Volatile
    private var lastFailure: String? = null

    fun wake() {
        if (!reserve()) return
        try {
            executor.execute(::drain)
        } catch (exception: RejectedExecutionException) {
            running.decrementAndGet()
            log.warn("화자 분리 조립 예약 거절: reason=executor_rejected")
        }
    }

    private fun reserve(): Boolean {
        while (true) {
            val now = running.get()
            if (now >= concurrency) return false
            if (running.compareAndSet(now, now + 1)) return true
        }
    }

    private fun drain() {
        try {
            while (!Thread.currentThread().isInterrupted && assemble()) {
            }
            lastFailure = null
        } catch (exception: Exception) {
            val type = exception.javaClass.simpleName
            if (type != lastFailure) log.warn("화자 분리 조립 루프 중단: exception={}", type)
            lastFailure = type
        } finally {
            running.decrementAndGet()
        }
    }
}
