package com.heymoa.auth.application

import com.heymoa.shared.domain.SERVICE_ZONE
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 보관 기간이 지난 기록을 지운다(PRO-69, APP-1382). 로그인 기록은 3개월, 탈퇴한 사람의 동의 기록·문의 기록은 탈퇴 뒤 1년이다(처리방침
 * 보관 표). 탈퇴 사유의 자유 입력도 1년 뒤 비운다(APP-1420). 기간은 서비스 달력(KST) 기준 개월·연 단위다.
 */
@Service
class PurgeExpiredRecordsService(private val store: UserDataPurgePort, private val clock: Clock) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke() {
        val now = clock.instant().atZone(SERVICE_ZONE)
        val result = store.deleteExpiredRecords(
            loginBefore = now.minusMonths(LOGIN_RECORD_MONTHS).toInstant(),
            deletedBefore = now.minusYears(DELETED_USER_RECORD_YEARS).toInstant(),
        )
        log.info(
            "보관 기간 지난 기록 삭제 완료: loginRecords={}, consents={}, feedbacks={}, reasonDetails={}",
            result.loginRecords,
            result.consents,
            result.feedbacks,
            result.reasonDetails,
        )
    }

    private companion object {
        const val LOGIN_RECORD_MONTHS = 3L
        const val DELETED_USER_RECORD_YEARS = 1L
    }
}
