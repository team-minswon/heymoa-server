package com.heymoa.shared.infra

import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.Metrics
import org.springframework.stereotype.Component
import java.util.concurrent.atomic.AtomicLong

@Component
class DeletionMetrics {
    private val deletingWorkspaces = AtomicLong()
    private val oldestDeletingSeconds = AtomicLong()
    private val unpurgedUsers = AtomicLong()

    init {
        val registry = Metrics.globalRegistry
        listOf(DELETING, OLDEST_DELETING, UNPURGED).forEach { name ->
            registry.find(name).gauge()?.let(registry::remove)
        }
        Gauge.builder(DELETING) { deletingWorkspaces.get().toDouble() }
            .description("삭제 중(DELETING)인 워크스페이스 수").register(registry)
        Gauge.builder(OLDEST_DELETING) { oldestDeletingSeconds.get().toDouble() }
            .description("가장 오래 삭제 중인 워크스페이스의 나이(초)").register(registry)
        Gauge.builder(UNPURGED) { unpurgedUsers.get().toDouble() }
            .description("탈퇴했는데 개인 데이터 정리(USER_DELETED)가 안 끝난 사용자 수").register(registry)
    }

    fun deletingWorkspaces(count: Long, oldestAgeSeconds: Long) {
        deletingWorkspaces.set(count)
        oldestDeletingSeconds.set(oldestAgeSeconds)
    }

    fun unpurgedUsers(count: Long) = unpurgedUsers.set(count)

    private companion object {
        const val DELETING = "deletion.workspaces.deleting"
        const val OLDEST_DELETING = "deletion.workspaces.oldest.deleting.seconds"
        const val UNPURGED = "deletion.users.unpurged"
    }
}
