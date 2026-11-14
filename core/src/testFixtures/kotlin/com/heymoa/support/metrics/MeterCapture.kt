package com.heymoa.support.metrics

import io.micrometer.core.instrument.Metrics
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import java.util.concurrent.TimeUnit

/**
 * `Metrics.globalRegistry` 에 자식 레지스트리를 붙여 **붙인 뒤에 기록된 것만** 본다. OTel 브릿지가 붙는 자리와 같다.
 *
 * `use` 로 감싼다. 전역이라 안 떼면 뒤 테스트의 계측까지 쌓인다. 게이지는 함수라 붙이기 전 값도 보인다 — 차이로 본다.
 */
class MeterCapture : AutoCloseable {
    val registry = SimpleMeterRegistry().also(Metrics::addRegistry)

    // 주지 않은 태그는 더한다 — PromQL 의 `sum` 과 같다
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
