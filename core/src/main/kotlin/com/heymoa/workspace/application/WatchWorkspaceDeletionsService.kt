package com.heymoa.workspace.application

import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.shared.infra.DeletionMetrics
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration

@Service
class WatchWorkspaceDeletionsService(
    private val store: WorkspaceDeletionStorePort,
    private val outbox: OutboxEventRepository,
    private val metrics: DeletionMetrics,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(stalledAfter: Duration) {
        val now = clock.instant()
        val stats = store.deletingStats()
        metrics.deletingWorkspaces(stats.count, stats.oldestSince?.let { Duration.between(it, now).seconds } ?: 0)
        store.stalledDeletions(now.minus(stalledAfter)).forEach { workspaceId ->
            outbox.save(WorkspaceDeletionHandler.step(workspaceId, SYSTEM, now))
            log.warn("워크스페이스 삭제 재개 완료: workspaceId={}, reason=stalled", workspaceId)
        }
    }

    private companion object {
        const val SYSTEM = "system"
    }
}
