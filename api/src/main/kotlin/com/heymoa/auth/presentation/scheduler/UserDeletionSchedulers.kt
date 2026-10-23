package com.heymoa.auth.presentation.scheduler

import com.heymoa.auth.application.PurgeExpiredRecordsService
import com.heymoa.auth.application.WatchUserDeletionsService
import org.springframework.beans.factory.annotation.Value
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Duration

/** 탈퇴 정리의 미처리 지표와 멈춘 정리의 재개(PRO-69). 기동 직후에도 한 번 돈다. */
@Component
class UserDeletionWatchScheduler(
    private val watch: WatchUserDeletionsService,
    @Value("\${user-deletion.stalled-after:PT30M}") private val stalledAfter: Duration,
) {
    @Scheduled(fixedDelayString = "\${user-deletion.watch-interval:PT1M}")
    fun run() = watch(stalledAfter)
}

/**
 * 보관 기간이 지난 기록(로그인 3개월, 탈퇴자 동의·문의 1년)을 하루 한 번 지운다(PRO-69). 여러 태스크가 같이 돌아도 같은 행을 지울 뿐이라
 * 결과가 같다.
 */
@Component
class RecordRetentionScheduler(private val purge: PurgeExpiredRecordsService) {
    @Scheduled(cron = "\${record-retention.cron:0 30 4 * * *}", zone = "Asia/Seoul")
    fun run() = purge()
}
