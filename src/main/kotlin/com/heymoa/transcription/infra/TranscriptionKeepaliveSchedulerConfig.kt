package com.heymoa.transcription.infra

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler

/**
 * keepalive 만 도는 전용 스케줄러 풀.
 *
 * **늦으면 업체가 연결을 닫는 유일한 주기 작업이라 뺀다.** 공용 `taskScheduler` 에는 화자 분리
 * 조립(몇 분)과 결과 재조회(업체 API 를 건수만큼 동기로)가 같은 주기로 물려 있어, 둘이 같이
 * 길어지면 받을 스레드가 없다. 그동안 keepalive 가 못 돌면 업체가 소켓을 닫고 **조립을 시킨
 * 사람이 아니라 그때 말하고 있던 남의 회의**가 끊긴다.
 *
 * 나머지 주기 작업은 늦어도 다음 주기가 줍는 백스톱이라 공용 풀에 남긴다 — 지연이 곧 손실이
 * 아니다.
 *
 * 스레드 하나면 된다. 이 작업은 살아 있는 세션을 한 번 훑어 21바이트를 보내는 것이 전부다.
 */
@Configuration
class TranscriptionKeepaliveSchedulerConfig {
    @Bean(KEEPALIVE_SCHEDULER)
    fun transcriptionKeepaliveScheduler(): ThreadPoolTaskScheduler = ThreadPoolTaskScheduler().apply {
        poolSize = 1
        setThreadNamePrefix("transcription-keepalive-")
    }

    companion object {
        /**
         * **`TranscriptionKeepaliveScheduler` 와 이름이 겹치면 안 된다.** `@Component` 의 기본
         * 빈 이름이 클래스명을 낮춘 것이라, 풀 이름을 그대로 쓰면 정의가 덮여 기동이 깨진다.
         */
        const val KEEPALIVE_SCHEDULER = "transcriptionKeepaliveTaskScheduler"
    }
}
