package com.heymoa.common.infra.scheduling

import com.heymoa.shared.infra.ScheduledTaskErrorHandler
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler

@Configuration
class SchedulingConfig {
    /** 앱 전체의 `@Scheduled` 기본 풀입니다. 빈 이름이 `taskScheduler` 라 Spring 기본 빈을 덮습니다. */
    @Bean("taskScheduler")
    fun applicationTaskScheduler(): ThreadPoolTaskScheduler = ThreadPoolTaskScheduler().apply {
        poolSize = 4
        setThreadNamePrefix("application-scheduler-")
        setErrorHandler(ScheduledTaskErrorHandler())
    }

    /**
     * `@Scheduled` 를 등록하는 유일한 자리이고 검사에서는 안 뜹니다. 풀을 여기 두면 검사에서 Boot 대체 빈도 안 뜹니다(`TaskSchedulingAutoConfiguration` 이
     * `@Scheduled` 처리기를 조건으로 겁니다).
     */
    @Configuration
    @Profile("!test")
    @EnableScheduling
    class Enable
}
