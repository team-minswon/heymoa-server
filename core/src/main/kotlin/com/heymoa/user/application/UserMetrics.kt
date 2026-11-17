package com.heymoa.user.application

import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.Metrics
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

@Component
class UserMetrics(private val userRepository: UserRepository) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val registry = Metrics.globalRegistry

    @Volatile private var registeredCount = 0.0

    init {
        // Micrometer 는 같은 이름의 게이지를 처음 것만 남깁니다. 빈이 다시 뜨면 앞 인스턴스를 읽게 되니 갈아 끼웁니다
        registry.find(REGISTERED).gauge()?.let(registry::remove)
        Gauge.builder(REGISTERED) { registeredCount }.description("현재 가입자 총수").register(registry)
    }

    /** 계열이 첫 가입에서 태어나면 `increase()` 가 그 가입을 못 셉니다. 알려진 공급자마다 0 으로 미리 냅니다. */
    fun prime(providers: Collection<String>) = providers.forEach { counter(it).increment(0.0) }

    fun signedUp(provider: String) = counter(provider).increment()

    fun refresh() {
        try {
            registeredCount = userRepository.count().toDouble()
        } catch (e: RuntimeException) {
            log.warn("가입자 수 갱신 실패: exception={}", e.javaClass.simpleName)
        }
    }

    private fun counter(provider: String) = registry.counter(SIGNUPS, "provider", provider)

    companion object {
        const val SIGNUPS = "heymoa.user.signups"
        const val REGISTERED = "heymoa.users.registered"
    }
}
