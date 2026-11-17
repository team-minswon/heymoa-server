package com.heymoa.auth.application

import com.heymoa.shared.domain.SERVICE_ZONE
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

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
