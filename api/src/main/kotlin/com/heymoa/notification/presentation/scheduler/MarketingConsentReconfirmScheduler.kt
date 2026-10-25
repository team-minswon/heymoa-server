package com.heymoa.notification.presentation.scheduler

import com.heymoa.notification.application.CountMarketingConsentReconfirmTargetsService
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 광고성 정보 수신 동의 2년 재확인 대상을 하루 한 번 센다(APP-1392). 보관 기간 정리와 같은 새벽 시각에 돈다. 세기만 해서 여럿이 돌아도 된다. */
@Component
class MarketingConsentReconfirmScheduler(private val count: CountMarketingConsentReconfirmTargetsService) {
    @Scheduled(cron = "\${record-retention.cron:0 30 4 * * *}", zone = "Asia/Seoul")
    fun run() {
        count()
    }
}
