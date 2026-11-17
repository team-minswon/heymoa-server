package com.heymoa.auth.presentation.scheduler

import com.heymoa.auth.application.PurgeExpiredRecordsService
import com.heymoa.auth.application.WatchUserDeletionsService
import org.springframework.beans.factory.annotation.Value
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Duration

@Component
class UserDeletionWatchScheduler(
    private val watch: WatchUserDeletionsService,
    @Value("\${user-deletion.stalled-after:PT30M}") private val stalledAfter: Duration,
) {
    @Scheduled(fixedDelayString = "\${user-deletion.watch-interval:PT1M}")
    fun run() = watch(stalledAfter)
}

@Component
class RecordRetentionScheduler(private val purge: PurgeExpiredRecordsService) {
    @Scheduled(cron = "\${record-retention.cron:0 30 4 * * *}", zone = "Asia/Seoul")
    fun run() = purge()
}
