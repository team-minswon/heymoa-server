package com.heymoa.common.infra.scheduling

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler
import org.springframework.scheduling.config.TaskManagementConfigUtils

class SchedulingConfigTest {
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

    @Test
    fun `검사가 아니면 시계가 뜬다 — 안 뜨면 주기 작업이 조용히 멈춘다`() {
        assertThat(registersScheduling("prod")).isTrue()
    }

    @Test
    fun `검사에서는 시계가 안 뜬다 — 검사 경계를 넘어 돌면 TRUNCATE 와 부딪힌다`() {
        assertThat(registersScheduling("test")).isFalse()
    }

    private fun registersScheduling(profile: String): Boolean = AnnotationConfigApplicationContext().use { context ->
        context.environment.setActiveProfiles(profile)
        context.register(SchedulingConfig::class.java)
        context.refresh()
        context.containsBean(TaskManagementConfigUtils.SCHEDULED_ANNOTATION_PROCESSOR_BEAN_NAME)
    }
}
