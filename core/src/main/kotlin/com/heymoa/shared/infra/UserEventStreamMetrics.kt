package com.heymoa.shared.infra

import com.heymoa.shared.domain.UserEventHint
import io.micrometer.core.instrument.Metrics
import org.springframework.stereotype.Component

@Component
class UserEventStreamMetrics {
    private val registry = Metrics.globalRegistry

    init {
        UserEventHint.NAMES.forEach { kind ->
            registry.counter(PUBLISHED, "kind", kind).increment(0.0)
            registry.counter(DELIVERED, "kind", kind).increment(0.0)
        }
        PUBLISH_FAILURE_REASONS.forEach { registry.counter(PUBLISH_FAILURE, "reason", it).increment(0.0) }
        DROP_REASONS.forEach { registry.counter(DROPPED, "reason", it).increment(0.0) }
        CLOSE_REASONS.forEach { registry.counter(CLOSED, "reason", it).increment(0.0) }
        RESYNC_REASONS.forEach { registry.counter(RESYNC, "reason", it).increment(0.0) }
        REJECT_REASONS.forEach { registry.counter(REJECTED, "reason", it).increment(0.0) }
    }

    fun published(kind: String) = registry.counter(PUBLISHED, "kind", known(kind)).increment()

    fun delivered(kind: String) = registry.counter(DELIVERED, "kind", known(kind)).increment()

    fun publishFailed(reason: String) = registry.counter(PUBLISH_FAILURE, "reason", reason).increment()

    fun dropped(reason: String) = registry.counter(DROPPED, "reason", reason).increment()

    fun closed(reason: String) = registry.counter(CLOSED, "reason", reason).increment()

    fun resync(reason: String) = registry.counter(RESYNC, "reason", reason).increment()

    fun rejected(reason: String) = registry.counter(REJECTED, "reason", reason).increment()

    private fun known(kind: String) = if (kind in UserEventHint.NAMES) kind else UNKNOWN

    companion object {
        const val ACTIVE = "events.stream.active"
        const val CLOSED = "events.stream.closed"
        const val RESYNC = "events.stream.resync"
        const val REJECTED = "events.stream.rejected"
        const val PUBLISHED = "events.hint.published"
        const val DELIVERED = "events.hint.delivered"
        const val PUBLISH_FAILURE = "events.hint.publish.failure"
        const val DROPPED = "events.hint.dropped"

        const val UNKNOWN = "unknown"

        const val DROP_QUEUE_FULL = "queue_full"
        const val DROP_UNRESOLVED = "unresolved"

        const val DROP_UNREADABLE = "unreadable"

        const val DROP_UNNAMED = "unnamed"
        val DROP_REASONS = listOf(DROP_QUEUE_FULL, DROP_UNRESOLVED, DROP_UNREADABLE, DROP_UNNAMED)

        val PUBLISH_FAILURE_REASONS = listOf("timeout", "connection", "other")

        const val CLOSE_MAX_AGE = "max_age"
        const val CLOSE_TOKEN_EXPIRED = "token_expired"
        const val CLOSE_DRAIN = "drain"
        const val CLOSE_DEGRADED = "degraded"
        const val CLOSE_CLIENT_GONE = "client_gone"

        const val CLOSE_SEND_FAILED = "send_failed"

        const val CLOSE_REVOKED = "revoked"
        val CLOSE_REASONS =
            listOf(
                CLOSE_MAX_AGE,
                CLOSE_TOKEN_EXPIRED,
                CLOSE_DRAIN,
                CLOSE_DEGRADED,
                CLOSE_CLIENT_GONE,
                CLOSE_SEND_FAILED,
                CLOSE_REVOKED,
            )

        const val RESYNC_OVERFLOW = "overflow"
        val RESYNC_REASONS = listOf(RESYNC_OVERFLOW)

        const val REJECT_USER_LIMIT = "user_limit"
        const val REJECT_INSTANCE_LIMIT = "instance_limit"
        val REJECT_REASONS = listOf(REJECT_USER_LIMIT, REJECT_INSTANCE_LIMIT)
    }
}
