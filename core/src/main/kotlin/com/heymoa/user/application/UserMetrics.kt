package com.heymoa.user.application

import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.Metrics
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/**
 * 가입 계측 (APP-1041). 레지스트리를 [Metrics.globalRegistry] 에서 잡는 이유는
 * [com.heymoa.transcription.application.TranscriptionMetrics] 의 주석에 있다.
 *
 * Counter 는 재시작·롤링 배포마다 0 으로 돌아간다 — 대시보드는 `increase()` 로 본다.
 * 태그는 인증 공급자뿐이다. 이메일·이름·id 는 싣지 않는다.
 */
@Component
class UserMetrics(private val userRepository: UserRepository) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val registry = Metrics.globalRegistry

    /** 스케줄러가 갈아 끼운다. 내보내기 스레드가 DB 를 안 부르게 값만 읽는다. */
    @Volatile private var registeredCount = 0.0

    init {
        // 같은 이름의 게이지는 처음 것이 남는다. 빈이 다시 뜨면 앞 인스턴스를 읽게 되니 갈아 끼운다
        registry.find(REGISTERED).gauge()?.let(registry::remove)
        Gauge.builder(REGISTERED) { registeredCount }.description("현재 가입자 총수").register(registry)
    }

    /** 첫 가입에서 계열이 태어나면 `increase()` 가 그 가입을 못 센다 — 알려진 공급자마다 0 으로 미리 낸다 (APP-755). */
    fun prime(providers: Collection<String>) = providers.forEach { counter(it).increment(0.0) }

    /** 새 사용자가 커밋된 뒤에 부른다. */
    fun signedUp(provider: String) = counter(provider).increment()

    /** DB 가 실패하면 마지막 값을 유지한다. */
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
