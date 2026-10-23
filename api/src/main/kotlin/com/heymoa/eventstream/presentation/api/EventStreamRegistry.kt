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

/**
 * 이 인스턴스에 붙은 이벤트 스트림 연결들 (APP-1331). 인스턴스당 구독자([EventStreamHintSubscriber]) 하나가 Valkey 에서 받은
 * 힌트를 여기로 넘기면 받을 연결에 로컬로 나눠 준다(노트 토픽 릴레이와 같은 방식). **연결마다 Valkey 를 읽는 루프는 없다.**
 *
 * 연결마다 가상 스레드 하나가 [Connection.run] 에서 잠들어 있다가 힌트·하트비트·마감에 깬다. 같은 `(종류, 대상)` 은 합쳐지고
 * 쌓인 수가 상한을 넘으면 `resync` 한 건으로 대체하므로 느린 클라이언트도 메모리가 유계다.
 *
 * - **보내기 전에 거른다.** 연결마다 허용 워크스페이스를 30~60초마다 다시 계산한다(정본). 추방 힌트가 유실돼도 한 주기 안에 멈춘다.
 *   `membership.changed` 를 받으면 그 사용자의 연결은 다음 깸에 곧바로 다시 계산한다(APP-1343)
 * - **수명** = `min(시작 + 최대 수명 ± 지터, 인증 토큰 만료)`. 토큰이 만료된 연결을 열어 두지 않는다
 * - **드레인**: ALB 가 이 태스크를 뺐을 때(`LoadBalancerDrainingEvent`)와 종료(`ContextClosedEvent`) 때 연결마다 창 안의
 *   난수 시각에 스스로 닫는다. 열린 SSE 는 처리 중 요청이라 스스로 끝내지 않으면 graceful shutdown 을 다 기다린다
 * - **조용한 실패**: Valkey 구독이 끊기면 열린 연결 모두에 `degraded` 를 보내고 닫는다. web 은 원래 간격의 폴링으로 돌아간다
 */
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

    /** 연결마다 가상 스레드 하나. 이름에 번호가 붙어 스레드 덤프에서 센다. */
    private val threads = Thread.ofVirtual().name("event-stream-", 0).factory()

    /** 직전에 버린 깨진 본문의 예외. 같은 이유가 이어지면 한 번만 찍고, 읽히는 본문이 오면 지운다. */
    @Volatile
    private var lastUnreadable: String? = null

    /** 드레인이 시작된 시각과 창. 그 뒤에 붙은 연결도 같은 창 안에서 닫는다. */
    @Volatile
    private var closeWindow: Pair<Instant, Duration>? = null

    val openCount: Int get() = connections.size

    init {
        Metrics.globalRegistry.find(UserEventStreamMetrics.ACTIVE).gauge()?.let(Metrics.globalRegistry::remove)
        Gauge.builder(UserEventStreamMetrics.ACTIVE) { connections.size.toDouble() }
            .description("이 인스턴스에 붙어 있는 이벤트 스트림 연결 수")
            .register(Metrics.globalRegistry)
    }

    /**
     * 연결을 등록하고 가상 스레드에서 돌린다. 등록이 `ready` 보다 먼저다 — `ready` 뒤에 커밋된 변경은 반드시 이 연결로 온다.
     * 상한 검사는 스트림을 열기 전이라 상태 코드로 거절한다.
     */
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
            // ponytail: 연결 전체를 훑는다. 인스턴스 상한(기본 1000) 안이라 충분하고, 커지면 사용자별 색인을 둔다
            if (connections.count { it.userId == userId } >= properties.maxConnectionsPerUser) {
                metrics.rejected(UserEventStreamMetrics.REJECT_USER_LIMIT)
                throw EventStreamConnectionLimitExceededException()
            }
            connections += connection
        }
        closeWindow?.let { (from, width) -> connection.closeBy(from.plusMillis(Random.nextLong(width.toMillis() + 1))) }
        // 한 사용자의 여러 탭을 가르는 키는 connectionId 다. 종료 줄과 짝을 이룬다
        log.info("이벤트 스트림 연결 완료: connectionId={}, userId={}", connection.id, userId)
        threads.newThread(connection::run).start()
        return connection
    }

    /** 인스턴스당 구독자가 부른다. 모르는 채널·깨진 본문은 버린다. */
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
        // ponytail: 힌트마다 연결 전체를 훑는다. 인스턴스 상한 안이고 힌트는 사람 행동 단위라 충분하다
        when {
            channel.startsWith(UserEventHint.WORKSPACE_CHANNEL_PREFIX) -> {
                val workspaceId = channel.removePrefix(UserEventHint.WORKSPACE_CHANNEL_PREFIX)
                connections.filter { workspaceId in it.allowed }.forEach { it.offer(hint) }
            }

            channel.startsWith(UserEventHint.USER_CHANNEL_PREFIX) -> {
                val userId = channel.removePrefix(UserEventHint.USER_CHANNEL_PREFIX)
                val membership = hint.name == UserEventHint.MEMBERSHIP_CHANGED
                connections.filter { it.userId == userId }.forEach {
                    // 구독자 스레드에서 DB 를 읽지 않는다. 표시만 하고 연결 스레드가 보내기 전에 다시 계산한다
                    if (membership) it.recheckNow()
                    it.offer(hint)
                }
            }
        }
    }

    /**
     * Valkey 구독 연결이 끊겼다. 그 사이의 힌트는 잃었을 수 있으니 열린 연결 모두를 폴링으로 돌린다(다시 붙으면 `ready` 뒤 전체를
     * 다시 읽는다). 드레인 중이면 드레인이 닫는다.
     *
     * ponytail: Lettuce 클라이언트의 Pub/Sub 연결이면 어느 컨테이너 것이든 끊김으로 본다(노트 토픽 컨테이너 포함). 끊겨 있는 동안
     * 새로 붙은 연결은 Lettuce 가 구독을 되살릴 때까지 힌트를 못 받을 수 있고, 그 틈은 안전망 폴링이 메운다. 이 컨테이너의 연결만
     * 가려 상태로 들고 싶으면 컨테이너의 구독 연결을 직접 감시한다.
     */
    fun subscriptionLost() {
        if (closeWindow != null) return
        log.warn("이벤트 스트림 구독 끊김: count={}", connections.size)
        connections.forEach { it.degrade(DEGRADED_VALKEY) }
    }

    /** 탈퇴로 접근이 끊긴 사용자의 연결을 닫는다(PRO-69, APP-1378). 다시 붙으려 해도 토큰 검증이 401 로 막는다. */
    fun revoke(userId: String) {
        val revoked = connections.filter { it.userId == userId }
        revoked.forEach { it.revoke() }
        if (revoked.isNotEmpty()) log.info("이벤트 스트림 접근 차단 종료 예약 완료: userId={}, count={}", userId, revoked.size)
    }

    @EventListener(LoadBalancerDrainingEvent::class)
    fun onDraining() = scheduleClose(properties.drainWindow)

    /** 전사 종료 드레인(최대 25초 막음)보다 먼저 예약해야 하므로 `@Order` 로 앞에 둔다(채팅 펌프와 같다). */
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

    /** 재확인 주기를 연결마다 2/3~4/3 배로 흩어 같은 시각에 몰리지 않게 한다. */
    private fun nextRecheck(from: Instant): Instant {
        val base = properties.membershipRecheckInterval.toMillis()
        return from.plusMillis(Random.nextLong(base * 2 / 3, base * 4 / 3 + 1))
    }

    /** Valkey 로 오가는 힌트. 모르는 필드는 무시하고 빠진 필드는 기본값이다 — 롤링 배포 중 신구 인스턴스가 같은 채널을 읽는다. */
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

        /** 마지막 전송 실패의 닫힘 사유. 브라우저 끊김이면 `client_gone`, 그 밖이면 `send_failed` 다. */
        private var sendFailure = CLOSE_CLIENT_GONE

        init {
            emitter.onCompletion { closeFromClient() }
            emitter.onTimeout { closeFromClient() }
            emitter.onError { closeFromClient() }
        }

        /** 구독자 스레드가 부른다. 막지 않는다. */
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

        /** 다음 깸에서 허용 워크스페이스를 다시 계산하게 한다. 깨우기는 뒤따르는 [offer] 가 한다. */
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
                    // 계산 전에 내린다 — 계산하는 동안 들어온 요청은 다음 바퀴에서 다시 계산한다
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
                    // 보내기 직전에 거른다. 구독자가 넣은 뒤 재확인으로 빠진 워크스페이스일 수 있다. 멤버십 힌트는 빠진
                    // 워크스페이스의 것이어도 그 사용자에게 간다 — 추방을 알리는 힌트다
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

        /** 허용 워크스페이스를 다시 읽는다. 읽지 못하면 거를 근거가 없으니 폴링으로 돌린다. */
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
            // notes.changed: 다른 프로젝트 둘이 합쳐지면 워크스페이스 전체 목록으로 넓힌다
            if (old.data["projectId"] != new.data["projectId"]) return new.copy(data = new.data - "projectId")
            return new
        }

        /**
         * 보낸다. 실패하면 사유를 [sendFailure] 에 남긴다. 입출력 오류·이미 끝난 emitter 는 브라우저가 끊긴 것이라 조용히 나가고,
         * 그 밖(직렬화·컨버터)은 서버 결함이라 ERROR 로 남겨 `client_gone` 에 섞이지 않게 한다.
         */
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
                // 힌트 본문은 식별자뿐이라 스택을 붙인다
                log.error("이벤트 스트림 전송 실패: connectionId={}, userId={}", id, userId, e)
            }
            return false
        }

        /** `id:` 줄을 쓰지 않는다 — 재생이 없으므로 브라우저가 `Last-Event-ID` 를 보낼 이유를 만들지 않는다. */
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
