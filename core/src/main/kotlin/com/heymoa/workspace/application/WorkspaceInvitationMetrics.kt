package com.heymoa.workspace.application

import io.micrometer.core.instrument.Metrics
import org.springframework.stereotype.Component

@Component
class WorkspaceInvitationMetrics {
    private val registry = Metrics.globalRegistry

    init {
        // 첫 사건에서 계열이 태어나면 increase() 가 그 사건을 못 셉니다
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
