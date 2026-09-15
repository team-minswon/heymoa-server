package com.heymoa.common.infra.scheduling

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.context.annotation.Bean
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler

class SchedulingConfigTest {
    /**
     * **크기 값 자체는 안 본다.** 선언을 되읽는 거울이라 고치면 검사도 같이 고치게 된다.
     * 지키는 것은 둘이다 — `taskScheduler` 를 무는 것이 이 앱 전용 풀인 것, 그리고
     * **하나가 아닌 것.** 1이면 긴 작업 하나가 앱 전체의 주기 작업을 막는다.
     *
     * STOMP heartbeat 풀과 섞이지 않는 것은 `TranscriptionStompConfigTest` 가 반대편에서 본다.
     */
    @Test
    fun `일반 scheduled 작업이 무는 풀은 하나가 아니다`() {
        val method = SchedulingConfig::class.java.declaredMethods.single {
            val bean = it.getAnnotation(Bean::class.java)
            bean != null && "taskScheduler" in bean.name + bean.value
        }

        assertThat(method.name).isEqualTo("applicationTaskScheduler")
        val scheduler = method.invoke(SchedulingConfig()) as ThreadPoolTaskScheduler
        scheduler.initialize()
        try {
            assertThat(scheduler.scheduledThreadPoolExecutor.corePoolSize).isGreaterThan(1)
        } finally {
            scheduler.shutdown()
        }
    }
}
