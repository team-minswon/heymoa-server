package com.heymoa.workspace.presentation.scheduler

import com.heymoa.workspace.application.WatchWorkspaceDeletionsService
import org.springframework.beans.factory.annotation.Value
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Duration

/** 삭제 중인 워크스페이스의 체류 지표와 멈춘 삭제의 재개(PRO-69). 기동 직후에도 한 번 돈다. */
@Component
class WorkspaceDeletionWatchScheduler(
    private val watch: WatchWorkspaceDeletionsService,
    @Value("\${workspace-deletion.stalled-after:PT30M}") private val stalledAfter: Duration,
) {
    @Scheduled(fixedDelayString = "\${workspace-deletion.watch-interval:PT1M}")
    fun run() = watch(stalledAfter)
}
