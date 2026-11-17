package com.heymoa.eventstream.presentation.api

import com.heymoa.eventstream.application.exception.EventStreamCapacityExceededException
import com.heymoa.eventstream.application.exception.EventStreamConnectionLimitExceededException
import com.heymoa.shared.application.event.LoadBalancerDrainingEvent
import com.heymoa.shared.domain.UserEventHint
import com.heymoa.shared.infra.UserEventStreamMetrics
import com.heymoa.shared.infra.UserEventStreamMetrics.Companion.CLOSE_CLIENT_GONE
import com.heymoa.shared.infra.UserEventStreamMetrics.Companion.CLOSE_DEGRADED
import com.heymoa.shared.infra.UserEventStreamMetrics.Companion.CLOSE_DRAIN
import com.heymoa.shared.infra.UserEventStreamMetrics.Companion.CLOSE_MAX_AGE
import com.heymoa.shared.infra.UserEventStreamMetrics.Companion.CLOSE_REVOKED
import com.heymoa.shared.infra.UserEventStreamMetrics.Companion.CLOSE_SEND_FAILED
import com.heymoa.shared.infra.UserEventStreamMetrics.Companion.CLOSE_TOKEN_EXPIRED
import com.heymoa.shared.infra.UserEventStreamProperties
import com.heymoa.workspace.application.GetWorkspacesService
import io.hypersistence.tsid.TSID
import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.Metrics
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.event.ContextClosedEvent
import org.springframework.context.event.EventListener
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import tools.jackson.databind.ObjectMapper
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

/** 열린 SSE 는 처리 중 요청이라, 드레인 때 연결이 스스로 닫지 않으면 graceful shutdown 이 끝까지 기다립니다. */
@Component
@ConditionalOnProperty("user-event-stream.enabled", havingValue = "true")
class EventStreamRegistry(
    private val properties: UserEventStreamProperties,
    private val workspaces: GetWorkspacesService,
    private val metrics: UserEventStreamMetrics,
    private val objectMapper: ObjectMapper,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val connections: MutableSet<Connection> = ConcurrentHashMap.newKeySet()
    private val openLock = Any()

    private val threads = Thread.ofVirtual().name("event-stream-", 0).factory()

    @Volatile
    private var lastUnreadable: String? = null

    @Volatile
    private var closeWindow: Pair<Instant, Duration>? = null

    val openCount: Int get() = connections.size

    init {
        Metrics.globalRegistry.find(UserEventStreamMetrics.ACTIVE).gauge()?.let(Metrics.globalRegistry::remove)
        Gauge.builder(UserEventStreamMetrics.ACTIVE) { connections.size.toDouble() }
            .description("이 인스턴스에 붙어 있는 이벤트 스트림 연결 수")
            .register(Metrics.globalRegistry)
    }

    fun open(userId: String, tokenExpiresAt: Instant?, emitter: SseEmitter): Connection {
        val allowed = allowedWorkspaces(userId)
        val now = clock.instant()
        val lifetime = properties.maxLifetime.plusMillis(
            Random.nextLong(-properties.maxLifetimeJitter.toMillis(), properties.maxLifetimeJitter.toMillis() + 1),
        )
        val byLifetime = now.plus(lifetime)
        val tokenFirst = tokenExpiresAt != null && tokenExpiresAt.isBefore(byLifetime)
        val connection = Connection(
            id = TSID.Factory.getTsid().toString(),
            userId = userId,
            allowed = allowed,
            openedAt = now,
            deadline = if (tokenFirst) tokenExpiresAt else byLifetime,
            deadlineReason = if (tokenFirst) CLOSE_TOKEN_EXPIRED else CLOSE_MAX_AGE,
            emitter = emitter,
        )
        synchronized(openLock) {
            if (connections.size >= properties.maxConnectionsPerInstance) {
                metrics.rejected(UserEventStreamMetrics.REJECT_INSTANCE_LIMIT)
                throw EventStreamCapacityExceededException(properties.retryAfter.toSeconds().toInt())
            }
            if (connections.count { it.userId == userId } >= properties.maxConnectionsPerUser) {
                metrics.rejected(UserEventStreamMetrics.REJECT_USER_LIMIT)
                throw EventStreamConnectionLimitExceededException()
            }
            connections += connection
        }
        closeWindow?.let { (from, width) -> connection.closeBy(from.plusMillis(Random.nextLong(width.toMillis() + 1))) }
        log.info("이벤트 스트림 연결 완료: connectionId={}, userId={}", connection.id, userId)
        threads.newThread(connection::run).start()
        return connection
    }

    fun dispatch(channel: String, body: ByteArray) {
        val hint = try {
            objectMapper.readValue(body, WireHint::class.java)
        } catch (e: Exception) {
            metrics.dropped(UserEventStreamMetrics.DROP_UNREADABLE)
            val exception = e.javaClass.simpleName
            if (exception != lastUnreadable) {
                log.warn("힌트 배달 무시: reason=unreadable, exception={}", exception)
                lastUnreadable = exception
            }
            return
        }
        lastUnreadable = null
        if (hint.name.isBlank()) {
            metrics.dropped(UserEventStreamMetrics.DROP_UNNAMED)
            return
        }
        when {
            channel.startsWith(UserEventHint.WORKSPACE_CHANNEL_PREFIX) -> {
                val workspaceId = channel.removePrefix(UserEventHint.WORKSPACE_CHANNEL_PREFIX)
                connections.filter { workspaceId in it.allowed }.forEach { it.offer(hint) }
            }

            channel.startsWith(UserEventHint.USER_CHANNEL_PREFIX) -> {
                val userId = channel.removePrefix(UserEventHint.USER_CHANNEL_PREFIX)
                val membership = hint.name == UserEventHint.MEMBERSHIP_CHANGED
                connections.filter { it.userId == userId }.forEach {
                    if (membership) it.recheckNow()
                    it.offer(hint)
                }
            }
        }
    }

    fun subscriptionLost() {
        if (closeWindow != null) return
        log.warn("이벤트 스트림 구독 끊김: count={}", connections.size)
        connections.forEach { it.degrade(DEGRADED_VALKEY) }
    }

    fun revoke(userId: String) {
        val revoked = connections.filter { it.userId == userId }
        revoked.forEach { it.revoke() }
        if (revoked.isNotEmpty()) log.info("이벤트 스트림 접근 차단 종료 예약 완료: userId={}, count={}", userId, revoked.size)
    }

    @EventListener(LoadBalancerDrainingEvent::class)
    fun onDraining() = scheduleClose(properties.drainWindow)

    @Order(Ordered.LOWEST_PRECEDENCE - 1)
    @EventListener(ContextClosedEvent::class)
    fun onShutdown() = scheduleClose(properties.shutdownWindow)

    private fun scheduleClose(window: Duration) {
        val now = clock.instant()
        closeWindow = now to window
        connections.forEach { it.closeBy(now.plusMillis(Random.nextLong(window.toMillis() + 1))) }
        log.info("이벤트 스트림 선제 종료 예약 완료: count={}, windowSeconds={}", connections.size, window.seconds)
    }

    private fun allowedWorkspaces(userId: String): Set<String> = workspaces(userId).mapTo(HashSet()) { it.workspaceId }

    private fun nextRecheck(from: Instant): Instant {
        val base = properties.membershipRecheckInterval.toMillis()
        return from.plusMillis(Random.nextLong(base * 2 / 3, base * 4 / 3 + 1))
    }

    /** 모르는 필드는 무시하고 빠진 필드는 기본값입니다. 롤링 배포 중 신구 인스턴스가 같은 채널을 읽습니다. */
    data class WireHint(val name: String = "", val data: Map<String, Any?> = emptyMap())

    inner class Connection(
        val id: String,
        val userId: String,
        @Volatile var allowed: Set<String>,
        private val openedAt: Instant,
        private val deadline: Instant,
        private val deadlineReason: String,
        private val emitter: SseEmitter,
    ) {
        private val pending = LinkedHashMap<String, WireHint>()
        private var overflowed = false
        private val wake = Semaphore(0)
        private val closed = AtomicBoolean(false)

        @Volatile
        private var degradedReason: String? = null

        @Volatile
        private var drainAt: Instant? = null

        @Volatile
        private var recheckRequested = false

        @Volatile
        private var revoked = false

        private var sendFailure = CLOSE_CLIENT_GONE

        init {
            emitter.onCompletion { closeFromClient() }
            emitter.onTimeout { closeFromClient() }
            emitter.onError { closeFromClient() }
        }

        fun offer(hint: WireHint) {
            synchronized(pending) {
                if (overflowed) return
                val key = "${hint.name}|${hint.data["noteId"] ?: hint.data["workspaceId"] ?: ""}"
                pending[key] = pending[key]?.let { merge(it, hint) } ?: hint
                if (pending.size > properties.maxPendingHints) {
                    pending.clear()
                    overflowed = true
                }
            }
            wake.release()
        }

        fun recheckNow() {
            recheckRequested = true
        }

        fun revoke() {
            revoked = true
            wake.release()
        }

        fun degrade(reason: String) {
            degradedReason = reason
            wake.release()
        }

        fun closeBy(at: Instant) {
            val current = drainAt
            if (current == null || at.isBefore(current)) drainAt = at
            wake.release()
        }

        private fun closeFromClient() {
            closed.set(true)
            wake.release()
        }

        internal fun run() {
            var reason = CLOSE_CLIENT_GONE
            try {
                reason = loop()
            } finally {
                connections.remove(this)
                metrics.closed(reason)
                log.info(
                    "이벤트 스트림 연결 종료 완료: connectionId={}, userId={}, reason={}, elapsedMs={}",
                    id,
                    userId,
                    reason,
                    Duration.between(openedAt, clock.instant()).toMillis(),
                )
                if (reason != CLOSE_CLIENT_GONE) runCatching { emitter.complete() }
            }
        }

        private fun loop(): String {
            val ready = mapOf(
                "v" to PROTOCOL_VERSION,
                "connectionId" to id,
                "serverTime" to openedAt.toString(),
                "maxAgeSec" to Duration.between(openedAt, deadline).seconds.coerceAtLeast(0),
            )
            if (!send(event(READY, ready))) return sendFailure
            var lastSentAt = clock.instant()
            var recheckAt = nextRecheck(openedAt)
            while (true) {
                if (closed.get()) return CLOSE_CLIENT_GONE
                if (revoked) return CLOSE_REVOKED
                degradedReason?.let {
                    send(event(DEGRADED, mapOf("reason" to it)))
                    return CLOSE_DEGRADED
                }
                var now = clock.instant()
                drainAt?.let { if (!now.isBefore(it)) return CLOSE_DRAIN }
                if (!now.isBefore(deadline)) return deadlineReason
                if (recheckRequested || !now.isBefore(recheckAt)) {
                    recheckRequested = false
                    if (!recheck()) continue
                    recheckAt = nextRecheck(now)
                }
                val (hints, overflow) = take()
                if (overflow) {
                    metrics.resync(UserEventStreamMetrics.RESYNC_OVERFLOW)
                    if (!send(event(RESYNC, mapOf("reason" to UserEventStreamMetrics.RESYNC_OVERFLOW)))) {
                        return sendFailure
                    }
                    lastSentAt = now
                }
                for (hint in hints) {
                    val workspaceId = hint.data["workspaceId"] as? String
                    if (workspaceId != null && workspaceId !in allowed &&
                        hint.name != UserEventHint.MEMBERSHIP_CHANGED
                    ) {
                        continue
                    }
                    if (!send(event(hint.name, hint.data))) return sendFailure
                    metrics.delivered(hint.name)
                    lastSentAt = now
                }
                if (Duration.between(lastSentAt, now) >= properties.heartbeatInterval) {
                    if (!send(SseEmitter.event().comment(KEEPALIVE))) return sendFailure
                    lastSentAt = now
                }
                now = clock.instant()
                val wakeAt = listOfNotNull(deadline, recheckAt, lastSentAt.plus(properties.heartbeatInterval), drainAt)
                    .min()
                val waitMs = Duration.between(now, wakeAt).toMillis().coerceAtLeast(1)
                try {
                    wake.tryAcquire(waitMs, TimeUnit.MILLISECONDS)
                    wake.drainPermits()
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return CLOSE_DRAIN
                }
            }
        }

        private fun recheck(): Boolean = try {
            allowed = allowedWorkspaces(userId)
            true
        } catch (e: Exception) {
            log.warn(
                "이벤트 스트림 권한 재확인 실패: connectionId={}, userId={}, exception={}",
                id,
                userId,
                e.javaClass.simpleName,
            )
            degrade(DEGRADED_SERVER)
            false
        }

        private fun take(): Pair<List<WireHint>, Boolean> = synchronized(pending) {
            val hints = pending.values.toList()
            val overflow = overflowed
            pending.clear()
            overflowed = false
            hints to overflow
        }

        private fun merge(old: WireHint, new: WireHint): WireHint {
            val a = old.data["aspects"] as? List<*>
            val b = new.data["aspects"] as? List<*>
            if (a != null && b != null) {
                return new.copy(data = new.data + ("aspects" to (a + b).distinct().map { it.toString() }.sorted()))
            }
            if (old.data["projectId"] != new.data["projectId"]) return new.copy(data = new.data - "projectId")
            return new
        }

        private fun send(event: SseEmitter.SseEventBuilder): Boolean {
            try {
                emitter.send(event)
                return true
            } catch (_: IOException) {
                sendFailure = CLOSE_CLIENT_GONE
            } catch (_: IllegalStateException) {
                sendFailure = CLOSE_CLIENT_GONE
            } catch (e: Exception) {
                sendFailure = CLOSE_SEND_FAILED
                log.error("이벤트 스트림 전송 실패: connectionId={}, userId={}", id, userId, e)
            }
            return false
        }

        private fun event(name: String, data: Any): SseEmitter.SseEventBuilder =
            SseEmitter.event().name(name).data(data, MediaType.APPLICATION_JSON)
    }

    companion object {
        const val PROTOCOL_VERSION = 1
        const val READY = "ready"
        const val RESYNC = "resync"
        const val DEGRADED = "degraded"
        const val KEEPALIVE = "keepalive"
        const val DEGRADED_VALKEY = "valkey"
        const val DEGRADED_SERVER = "server"
    }
}
