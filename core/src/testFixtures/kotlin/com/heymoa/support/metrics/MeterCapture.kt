package com.heymoa.support.metrics

import io.micrometer.core.instrument.Metrics
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import java.util.concurrent.TimeUnit

/** 전역 레지스트리에 붙인 뒤 기록된 것만 봅니다. 게이지는 함수라 붙이기 전 값도 보여 차이로 봅니다. */
class MeterCapture : AutoCloseable {
    val registry = SimpleMeterRegistry().also(Metrics::addRegistry)

    fun counter(name: String, vararg tags: String): Double =
        registry.find(name).tags(*tags).counters().sumOf { it.count() }

    fun timerCount(name: String, vararg tags: String): Long = registry.find(name).tags(*tags).timers().sumOf {
        it.count()
    }

    fun timerTotalMs(name: String, vararg tags: String): Double =
        registry.find(name).tags(*tags).timers().sumOf { it.totalTime(TimeUnit.MILLISECONDS) }

    fun gauge(name: String, vararg tags: String): Double =
        registry.find(name).tags(*tags).gauge()?.value() ?: Double.NaN

    override fun close() = Metrics.removeRegistry(registry)
}
