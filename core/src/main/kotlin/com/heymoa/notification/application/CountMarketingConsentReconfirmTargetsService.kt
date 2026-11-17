package com.heymoa.notification.application

import com.heymoa.shared.domain.SERVICE_ZONE
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** 광고성 정보 수신 동의 2년 재확인 대상을 셉니다(정보통신망법 시행령 제62조의3). */
@Service
class CountMarketingConsentReconfirmTargetsService(
    private val notificationSettingsRepository: NotificationSettingsRepository,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional(readOnly = true)
    operator fun invoke(): Long {
        val agreedBefore = clock.instant().atZone(SERVICE_ZONE).minusYears(YEARS).plusDays(MARGIN_DAYS).toInstant()
        val count = notificationSettingsRepository.countMarketingConsentsAgreedBefore(agreedBefore)
        log.info("광고성 정보 수신 동의 재확인 대상 집계 완료: count={}", count)
        return count
    }

    companion object {
        const val YEARS = 2L
        const val MARGIN_DAYS = 30L
    }
}
