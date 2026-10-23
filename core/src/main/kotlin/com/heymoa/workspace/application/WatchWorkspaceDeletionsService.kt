package com.heymoa.workspace.application

import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.shared.infra.DeletionMetrics
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration

/**
 * 삭제 중인 워크스페이스를 지켜본다(PRO-69, APP-1380). 체류 지표를 갈아 끼우고, 오래 남았는데 진행 중인 걸음이 없는 것(걸음이
 * 재시도를 다 써서 FAILED 로 격리됐다)은 걸음을 다시 건다 — 원인이 고쳐지면 사람이 손대지 않아도 남은 것부터 잇는다.
 */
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
        /** 재개한 걸음의 행위자. 노트 삭제의 정리 포트가 받는 값이고, 재연결을 걸지 않아 사용자 행을 가리키지 않는다. */
        const val SYSTEM = "system"
    }
}
