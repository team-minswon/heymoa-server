package com.heymoa.common.infra.scheduling

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler

@Configuration
@EnableScheduling
class SchedulingConfig {
    /**
     * 앱 전체의 `@Scheduled` 기본 풀이다. 빈 이름이 `taskScheduler` 라 Spring 기본 빈을 덮는다.
     *
     * 크기는 **같이 길어질 수 있는 작업 수 + 짧은 것들이 밀리지 않을 여유**다. 화자 분리의
     * 조립(몇 분)과 결과 재조회(업체 API 를 건수만큼 동기로)가 같은 주기라 둘이 같이 깨어나
     * 두 스레드를 문다. 남은 짧은 주기 작업들과, 분석 apply 마다 이 풀에 얹히는 kick 이
     * 그 뒤에 서지 않아야 한다.
     *
     * 늦으면 **외부 상한을 넘겨 사용자 작업이 끊기는** 것은 이 풀에 두지 않는다. keepalive 가
     * 그래서 전용 풀로 나갔다 (`TranscriptionKeepaliveSchedulerConfig`).
     */
    @Bean("taskScheduler")
    fun applicationTaskScheduler(): ThreadPoolTaskScheduler = ThreadPoolTaskScheduler().apply {
        poolSize = 4
        setThreadNamePrefix("application-scheduler-")
    }
}
