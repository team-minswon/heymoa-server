package com.heymoa.common.infra.scheduling

import com.heymoa.shared.infra.ScheduledTaskErrorHandler
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler

@Configuration
class SchedulingConfig {
    /**
     * 앱 전체의 `@Scheduled` 기본 풀이다. 빈 이름이 `taskScheduler` 라 Spring 기본 빈을 덮는다.
     *
     * 크기는 **같이 길어질 수 있는 작업 수 + 짧은 것들이 밀리지 않을 여유**다. 화자 분리의
     * 조립(몇 분)과 결과 재조회(업체 API 를 건수만큼 동기로)가 같은 주기라 둘이 같이 깨어나
     * 두 스레드를 문다. 남은 짧은 주기 작업들과, 분석 apply 마다 이 풀에 얹히는 kick 이
     * 그 뒤에 서지 않아야 한다.
     *
     * 늦으면 **사용자 작업이 끊기는** 것은 이 풀에 두지 않는다. 전사 리스가
     * 그래서 전용 풀로 나갔다 (`TranscriptionLeaseSchedulerConfig`).
     */
    @Bean("taskScheduler")
    fun applicationTaskScheduler(): ThreadPoolTaskScheduler = ThreadPoolTaskScheduler().apply {
        poolSize = 4
        setThreadNamePrefix("application-scheduler-")
        setErrorHandler(ScheduledTaskErrorHandler())
    }

    /**
     * `@Scheduled` 를 실제로 등록하는 유일한 자리. **검사에서는 안 뜬다** — 시계가 검사 경계를
     * 넘어 돌면 표를 비우는 TRUNCATE 와 부딪히고, 그 실패는 재현이 안 된다. 스케줄러마다 끄는
     * 플래그를 두는 대신 여기 하나를 가른다.
     *
     * **풀은 그대로 남는다.** 위 `taskScheduler` 는 이 설정 밖에 있어서, 커밋 직후 kick 처럼
     * 풀에 직접 얹는 경로는 검사에서도 그대로 돈다. 여기 같이 뒀으면 Spring Boot 의 대체 빈도
     * 안 뜬다 — `TaskSchedulingAutoConfiguration` 이 `@Scheduled` 처리기의 존재를 조건으로 건다.
     */
    @Configuration
    @Profile("!test")
    @EnableScheduling
    class Enable
}
