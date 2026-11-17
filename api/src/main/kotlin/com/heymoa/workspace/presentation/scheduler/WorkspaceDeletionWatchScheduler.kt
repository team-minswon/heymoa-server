package com.heymoa.workspace.presentation.scheduler

import com.heymoa.workspace.application.WatchWorkspaceDeletionsService
import org.springframework.beans.factory.annotation.Value
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Duration

@Component
class WorkspaceDeletionWatchScheduler(
    private val watch: WatchWorkspaceDeletionsService,
    @Value("\${workspace-deletion.stalled-after:PT30M}") private val stalledAfter: Duration,
) {
    @Scheduled(fixedDelayString = "\${workspace-deletion.watch-interval:PT1M}")
    fun run() = watch(stalledAfter)
}
