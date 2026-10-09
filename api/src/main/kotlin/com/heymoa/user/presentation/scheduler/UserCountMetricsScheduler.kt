package com.heymoa.user.presentation.scheduler

import com.heymoa.user.application.UserMetrics
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 가입자 총수 게이지의 값을 주기로 갈아 끼우는 어댑터. 기동 직후에도 한 번 돈다. */
@Component
class UserCountMetricsScheduler(private val userMetrics: UserMetrics) {
    @Scheduled(fixedDelayString = "\${app.metrics.user-count-interval:PT60S}")
    fun run() {
        userMetrics.refresh()
    }
}
