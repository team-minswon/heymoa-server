package com.heymoa.common.infra.scheduling

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler
import org.springframework.scheduling.config.TaskManagementConfigUtils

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

    /**
     * `@Scheduled` 를 등록하는 처리기가 **검사에서만** 빠지는 것을 양쪽으로 본다.
     *
     * 한쪽만 보면 안 된다. 검사 전체가 시계를 끈 채 돌기 때문에, 프로파일 표현이 틀려 운영에서도
     * 안 뜨면 **어떤 검사도 안 깨지고** 주기 작업이 조용히 멈춘다. 중첩 설정이라 등록 자체를
     * 놓치기도 쉽다.
     */
    @Test
    fun `검사가 아니면 시계가 뜬다 — 안 뜨면 주기 작업이 조용히 멈춘다`() {
        assertThat(registersScheduling("prod")).isTrue()
    }

    @Test
    fun `검사에서는 시계가 안 뜬다 — 검사 경계를 넘어 돌면 TRUNCATE 와 부딪힌다`() {
        assertThat(registersScheduling("test")).isFalse()
    }

    /** Boot 를 안 띄우고 이 설정만 올린다 — 컨텍스트 캐시를 가르지 않는다. */
    private fun registersScheduling(profile: String): Boolean = AnnotationConfigApplicationContext().use { context ->
        context.environment.setActiveProfiles(profile)
        context.register(SchedulingConfig::class.java)
        context.refresh()
        context.containsBean(TaskManagementConfigUtils.SCHEDULED_ANNOTATION_PROCESSOR_BEAN_NAME)
    }
}
