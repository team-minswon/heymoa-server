package com.heymoa.shared.infra

import com.heymoa.shared.domain.UserEventHint
import io.micrometer.core.instrument.Metrics
import org.springframework.stereotype.Component

/**
 * 사용자 단위 이벤트 스트림의 지표 (APP-1331). 힌트를 만드는 리스너(core)·발행기(infra)·스트림(api)이 함께 쓴다.
 *
 * `Metrics.globalRegistry` 에 기록한다 — 주입받은 `MeterRegistry` 는 OTel 로 안 나간다(APP-405). 셀 수 있는 라벨 조합마다
 * 0 을 먼저 더해 드문 사건이 `increase()` 에서 사라지지 않게 한다(APP-716). 라벨은 종류·사유 코드뿐이고 id 는 싣지 않는다.
 * 연결 수 게이지(`events.stream.active`)는 연결을 쥔 api 쪽이 단다.
 */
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

    /** 롤링 배포 중 새 인스턴스가 낸 모르는 이름이 라벨을 늘리지 않게 한다. */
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

        /** 구독자가 받은 본문을 읽지 못했다(깨진 JSON). */
        const val DROP_UNREADABLE = "unreadable"

        /** 읽었지만 힌트 이름이 비었다. */
        const val DROP_UNNAMED = "unnamed"
        val DROP_REASONS = listOf(DROP_QUEUE_FULL, DROP_UNRESOLVED, DROP_UNREADABLE, DROP_UNNAMED)

        val PUBLISH_FAILURE_REASONS = listOf("timeout", "connection", "other")

        const val CLOSE_MAX_AGE = "max_age"
        const val CLOSE_TOKEN_EXPIRED = "token_expired"
        const val CLOSE_DRAIN = "drain"
        const val CLOSE_DEGRADED = "degraded"
        const val CLOSE_CLIENT_GONE = "client_gone"

        /** 브라우저 끊김이 아닌 전송 오류(직렬화·컨버터). 서버 결함이라 `client_gone` 과 가른다. */
        const val CLOSE_SEND_FAILED = "send_failed"

        /** 탈퇴로 접근이 끊긴 사용자의 연결(PRO-69, APP-1378) */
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
