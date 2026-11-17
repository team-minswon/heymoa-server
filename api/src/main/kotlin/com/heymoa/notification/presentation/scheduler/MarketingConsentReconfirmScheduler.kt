package com.heymoa.notification.presentation.scheduler

import com.heymoa.notification.application.CountMarketingConsentReconfirmTargetsService
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
class MarketingConsentReconfirmScheduler(private val count: CountMarketingConsentReconfirmTargetsService) {
    @Scheduled(cron = "\${record-retention.cron:0 30 4 * * *}", zone = "Asia/Seoul")
    fun run() {
        count()
    }
}
