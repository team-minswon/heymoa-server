package com.heymoa.workspace.application

import io.micrometer.core.instrument.Metrics
import org.springframework.stereotype.Component

/**
 * 초대 사건 계측 (APP-1041). 재시작에서 0 으로 돌아가는 Counter 라 대시보드는 `increase()` 로 본다.
 * 호출은 커밋 뒤([com.heymoa.shared.application.afterCommit])에 한다 — 롤백된 사건을 세지 않는다.
 */
@Component
class WorkspaceInvitationMetrics {
    private val registry = Metrics.globalRegistry

    init {
        // 첫 사건에서 계열이 태어나면 increase() 가 그 사건을 못 센다 (APP-755)
        EVENTS.forEach { counter(it).increment(0.0) }
    }

    fun created() = counter(CREATED).increment()

    fun accepted() = counter(ACCEPTED).increment()

    fun expired() = counter(EXPIRED).increment()

    private fun counter(event: String) = registry.counter(INVITATIONS, "event", event)

    companion object {
        const val INVITATIONS = "heymoa.workspace.invitations"
        private const val CREATED = "created"
        private const val ACCEPTED = "accepted"
        private const val EXPIRED = "expired"
        private val EVENTS = listOf(CREATED, ACCEPTED, EXPIRED)
    }
}
