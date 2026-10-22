package com.heymoa.eventstream.presentation.api

import ch.qos.logback.classic.Level
import com.heymoa.eventstream.application.exception.EventStreamCapacityExceededException
import com.heymoa.shared.application.UserEventHintPort
import com.heymoa.shared.domain.NoteChangeAspect
import com.heymoa.shared.domain.UserEventHint
import com.heymoa.shared.infra.UserEventStreamMetrics
import com.heymoa.shared.infra.UserEventStreamProperties
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.support.log.LogCapture
import com.heymoa.support.metrics.MeterCapture
import com.heymoa.workspace.application.GetWorkspacesService
import com.heymoa.workspace.application.WorkspaceMemberRepository
import com.sun.management.HotSpotDiagnosticMXBean
import io.lettuce.core.pubsub.StatefulRedisPubSubConnectionImpl
import io.mockk.mockk
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.data.redis.connection.RedisConnectionFactory
import org.springframework.data.redis.listener.PatternTopic
import org.springframework.data.redis.listener.RedisMessageListenerContainer
import org.springframework.http.converter.HttpMessageNotWritableException
import org.springframework.test.util.ReflectionTestUtils
import tools.jackson.databind.ObjectMapper
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CountDownLatch

/**
 * 연결 레지스트리 (APP-1331). 소켓 없이 [RecordingEmitter] 로 연결을 돌린다. 설정을 바꿔야 하는 검사는 레지스트리를 새로
 * 만든다 — 컨텍스트를 갈라 띄우지 않는다. Valkey 를 거치는 검사는 실제 발행기와 구독 컨테이너를 쓴다.
 */
class EventStreamRegistryIT(
    private val registry: EventStreamRegistry,
    private val hints: UserEventHintPort,
    private val fixtures: Fixtures,
    private val members: WorkspaceMemberRepository,
    private val workspaces: GetWorkspacesService,
    private val metrics: UserEventStreamMetrics,
    private val objectMapper: ObjectMapper,
    private val clock: Clock,
    private val redisConnectionFactory: RedisConnectionFactory,
    private val properties: UserEventStreamProperties,
) : AbstractIntegrationTest() {
    private val emitters = mutableListOf<RecordingEmitter>()

    private fun newRegistry(properties: UserEventStreamProperties = this.properties) =
        EventStreamRegistry(properties, workspaces, metrics, objectMapper, clock)

    private fun recorder(gate: CountDownLatch? = null) = RecordingEmitter(gate).also(emitters::add)

    /** 같은 컨텍스트의 다른 검사(`DrainSignalIT`)가 드레인 신호를 냈을 수 있다. 이 레지스트리의 창을 지운다. */
    @BeforeEach
    fun resetDrain() = ReflectionTestUtils.setField(registry, "closeWindow", null)

    @AfterEach
    fun disconnect() = emitters.forEach(RecordingEmitter::disconnect)

    private fun ready(emitter: RecordingEmitter): EmittedFrame {
        val ready = emitter.nextEvent()
        assertThat(ready?.name).isEqualTo("ready")
        return ready!!
    }

    private fun noteChanged(f: MemberWithNote, vararg aspects: NoteChangeAspect = arrayOf(NoteChangeAspect.ANALYSIS)) =
        UserEventHint.NoteChanged(f.workspaceId, f.noteId, aspects.toSet())

    private fun wire(hint: UserEventHint): ByteArray =
        objectMapper.writeValueAsBytes(mapOf("name" to hint.name, "data" to hint.data))

    @Test
    fun `서로 다른 두 구독자가 같은 힌트를 각자의 연결에 전달한다`() {
        val f = fixtures.memberWithNote()
        val other = newRegistry()
        val container = RedisMessageListenerContainer().apply {
            setConnectionFactory(redisConnectionFactory)
            addMessageListener(EventStreamHintSubscriber(other), PatternTopic("${UserEventHint.CHANNEL_PREFIX}*"))
            afterPropertiesSet()
            start()
        }
        try {
            val here = recorder().also { registry.open(f.userId, null, it) }
            val there = recorder().also { other.open(f.userId, null, it) }
            ready(here)
            ready(there)

            // 두 번째 컨테이너의 구독은 비동기로 붙는다. 닿을 때까지 다시 보낸다 — 같은 힌트는 합쳐지므로 여러 번 가도 된다
            var hereGot: EmittedFrame? = null
            var thereGot: EmittedFrame? = null
            val deadline = Instant.now().plusSeconds(10)
            while ((hereGot == null || thereGot == null) && Instant.now().isBefore(deadline)) {
                hints.publish(noteChanged(f))
                hereGot = hereGot ?: here.nextEvent(Duration.ofMillis(300))
                thereGot = thereGot ?: there.nextEvent(Duration.ofMillis(300))
            }

            listOf(hereGot, thereGot).forEach {
                assertThat(it?.name).isEqualTo("note.changed")
                assertThat(it?.payload).containsEntry("noteId", f.noteId).containsEntry("workspaceId", f.workspaceId)
            }
        } finally {
            container.stop()
            container.destroy()
        }
    }

    @Test
    fun `추방된 사용자는 멤버십 힌트 없이도 재확인 주기 안에 그 워크스페이스 힌트를 더 받지 않는다`() {
        val f = fixtures.memberWithNote()
        val emitter = recorder().also { registry.open(f.userId, null, it) }
        ready(emitter)

        members.delete(requireNotNull(members.findByWorkspaceIdAndUserId(f.workspaceId, f.userId)))
        // 재확인 주기(시험 0.6초)의 최댓값 4/3 배를 넘겨 기다린다
        Thread.sleep(properties.membershipRecheckInterval.toMillis() * 2)
        registry.dispatch(UserEventHint.channel(UserEventHint.Scope.Workspace(f.workspaceId)), wire(noteChanged(f)))
        registry.dispatch(
            UserEventHint.channel(UserEventHint.Scope.User(f.userId)),
            wire(UserEventHint.NotificationsChanged(f.userId)),
        )

        // 사용자 힌트는 오므로 연결은 살아 있고, 워크스페이스 힌트만 걸러졌다
        assertThat(emitter.nextEvent()?.name).isEqualTo(UserEventHint.NOTIFICATIONS_CHANGED)
        assertThat(emitter.nextEvent(Duration.ofMillis(500))).isNull()
    }

    /** 재확인 주기를 길게 잡아 `membership.changed` 만으로 다시 계산하는지 본다(APP-1343). */
    private fun slowRecheckRegistry() = newRegistry(properties.copy(membershipRecheckInterval = Duration.ofMinutes(10)))

    private fun notesChanged(workspaceId: String) = wire(UserEventHint.NotesChanged(workspaceId, null)) to
        UserEventHint.channel(UserEventHint.Scope.Workspace(workspaceId))

    private fun EventStreamRegistry.deliver(hint: Pair<ByteArray, String>) = dispatch(hint.second, hint.first)

    private fun EventStreamRegistry.membershipChanged(userId: String, workspaceId: String) = dispatch(
        UserEventHint.channel(UserEventHint.Scope.User(userId)),
        wire(UserEventHint.MembershipChanged(userId, workspaceId)),
    )

    @Test
    fun `추방 힌트를 받으면 그 워크스페이스 힌트를 곧바로 거르고 다른 워크스페이스 힌트는 계속 받는다`() {
        val f = fixtures.memberWithNote()
        val other = fixtures.workspace("다른팀").also { fixtures.member(it, f.user) }
        val otherId = requireNotNull(other.id)
        val slow = slowRecheckRegistry()
        val emitter = recorder().also { slow.open(f.userId, null, it) }
        ready(emitter)

        members.delete(requireNotNull(members.findByWorkspaceIdAndUserId(f.workspaceId, f.userId)))
        slow.membershipChanged(f.userId, f.workspaceId)

        // 추방을 알리는 힌트는 빠진 워크스페이스의 것이어도 그 사용자에게 간다
        val membership = emitter.nextEvent()
        assertThat(membership?.name).isEqualTo(UserEventHint.MEMBERSHIP_CHANGED)
        assertThat(membership?.payload).containsEntry("workspaceId", f.workspaceId)
        slow.deliver(notesChanged(f.workspaceId))
        slow.dispatch(UserEventHint.channel(UserEventHint.Scope.Workspace(f.workspaceId)), wire(noteChanged(f)))
        slow.deliver(notesChanged(otherId))

        val next = emitter.nextEvent()
        assertThat(next?.name).isEqualTo(UserEventHint.NOTES_CHANGED)
        assertThat(next?.payload).containsEntry("workspaceId", otherId)
        assertThat(emitter.nextEvent(Duration.ofMillis(500))).isNull()
    }

    @Test
    fun `멤버가 추가됐다는 힌트를 받으면 재확인 주기를 기다리지 않고 새 워크스페이스를 구독한다`() {
        val f = fixtures.memberWithNote()
        val joined = fixtures.workspace("새팀")
        val joinedId = requireNotNull(joined.id)
        val slow = slowRecheckRegistry()
        val emitter = recorder().also { slow.open(f.userId, null, it) }
        ready(emitter)

        fixtures.member(joined, f.user)
        slow.deliver(notesChanged(joinedId))
        assertThat(emitter.nextEvent(Duration.ofMillis(500))).isNull()

        slow.membershipChanged(f.userId, joinedId)
        assertThat(emitter.nextEvent()?.name).isEqualTo(UserEventHint.MEMBERSHIP_CHANGED)
        slow.deliver(notesChanged(joinedId))
        assertThat(emitter.nextEvent()?.payload).containsEntry("workspaceId", joinedId)
    }

    @Test
    fun `프로젝트가 다른 노트 목록 힌트가 합쳐지면 워크스페이스 전체로 넓힌다`() {
        val f = fixtures.memberWithNote()
        val gate = CountDownLatch(1)
        val emitter = recorder(gate).also { registry.open(f.userId, null, it) }
        ready(emitter)
        val channel = UserEventHint.channel(UserEventHint.Scope.Workspace(f.workspaceId))

        // 첫 힌트를 보내는 자리에서 막아 두고, 그동안 온 둘이 대기 집합에서 합쳐지게 한다
        registry.dispatch(
            UserEventHint.channel(UserEventHint.Scope.User(f.userId)),
            wire(UserEventHint.NotificationsChanged(f.userId)),
        )
        val deadline = Instant.now().plusSeconds(5)
        while (!emitter.blocked && Instant.now().isBefore(deadline)) Thread.sleep(10)
        registry.dispatch(channel, wire(UserEventHint.NotesChanged(f.workspaceId, "0K9GVJT2C4Q5A")))
        registry.dispatch(channel, wire(UserEventHint.NotesChanged(f.workspaceId, "0K9GVJT2C4Q5B")))
        gate.countDown()

        assertThat(emitter.nextEvent()?.name).isEqualTo(UserEventHint.NOTIFICATIONS_CHANGED)
        val merged = emitter.nextEvent()
        assertThat(merged?.name).isEqualTo(UserEventHint.NOTES_CHANGED)
        assertThat(merged?.payload).containsEntry("workspaceId", f.workspaceId).doesNotContainKey("projectId")
        assertThat(emitter.nextEvent(Duration.ofMillis(500))).isNull()
    }

    @Test
    fun `토큰 만료가 최대 수명보다 이르면 그 시각에 닫힌다`() {
        val f = fixtures.memberWithNote()
        val emitter = recorder()

        MeterCapture().use { meters ->
            registry.open(f.userId, clock.instant().plusSeconds(1), emitter)

            assertThat((ready(emitter).payload["maxAgeSec"] as Number).toLong()).isLessThanOrEqualTo(1L)
            assertThat(emitter.awaitCompleted(Duration.ofSeconds(3))).isTrue()
            assertThat(meters.counter(UserEventStreamMetrics.CLOSED, "reason", "token_expired")).isEqualTo(1.0)
        }
    }

    @Test
    fun `최대 수명을 줄이면 서버가 정상 종료한다`() {
        val f = fixtures.memberWithNote()
        val short = newRegistry(properties.copy(maxLifetime = Duration.ofSeconds(1), maxLifetimeJitter = Duration.ZERO))
        val emitter = recorder()

        MeterCapture().use { meters ->
            short.open(f.userId, clock.instant().plusSeconds(3600), emitter)

            assertThat(ready(emitter).payload["maxAgeSec"]).isEqualTo(1L)
            assertThat(emitter.awaitCompleted(Duration.ofSeconds(3))).isTrue()
            assertThat(meters.counter(UserEventStreamMetrics.CLOSED, "reason", "max_age")).isEqualTo(1.0)
        }
    }

    @Test
    fun `연결과 종료를 connectionId 로 한 번씩 남긴다`() {
        val f = fixtures.memberWithNote()
        val short = newRegistry(properties.copy(maxLifetime = Duration.ofSeconds(1), maxLifetimeJitter = Duration.ZERO))
        val emitter = recorder()

        LogCapture(EventStreamRegistry::class).use { logs ->
            short.open(f.userId, clock.instant().plusSeconds(3600), emitter)
            val connectionId = ready(emitter).payload["connectionId"]
            assertThat(emitter.awaitCompleted(Duration.ofSeconds(3))).isTrue()

            // 다른 검사의 연결도 같은 로거로 남으므로 이 연결의 줄만 본다
            assertThat(logs.lines("이벤트 스트림 연결 완료").filter { it.contains("connectionId=$connectionId,") })
                .singleElement().asString().contains("userId=${f.userId}")
            assertThat(logs.lines("이벤트 스트림 연결 종료 완료").filter { it.contains("connectionId=$connectionId,") })
                .singleElement().asString().contains("reason=max_age", "elapsedMs=")
        }
    }

    @Test
    fun `브라우저 끊김이 아닌 전송 오류는 client_gone 에 섞지 않고 ERROR 로 남긴다`() {
        val f = fixtures.memberWithNote()
        val emitter = recorder()

        MeterCapture().use { meters ->
            LogCapture(EventStreamRegistry::class).use { logs ->
                registry.open(f.userId, null, emitter)
                val connectionId = ready(emitter).payload["connectionId"]
                emitter.breakWith(HttpMessageNotWritableException("직렬화 실패"))
                registry.dispatch(
                    UserEventHint.channel(UserEventHint.Scope.Workspace(f.workspaceId)),
                    wire(noteChanged(f)),
                )

                assertThat(emitter.awaitCompleted(Duration.ofSeconds(3))).isTrue()
                assertThat(meters.counter(UserEventStreamMetrics.CLOSED, "reason", "send_failed")).isEqualTo(1.0)
                assertThat(meters.counter(UserEventStreamMetrics.CLOSED, "reason", "client_gone")).isZero()
                assertThat(logs.lines("이벤트 스트림 전송 실패", Level.ERROR))
                    .singleElement().asString().contains("connectionId=$connectionId")
            }
        }
    }

    @Test
    fun `읽지 못한 본문과 이름 없는 힌트는 버림으로 세고 같은 이유는 한 번만 찍는다`() {
        val channel = UserEventHint.channel(UserEventHint.Scope.User("0HZX2K7M9Q4AA"))
        val fresh = newRegistry()
        val unnamed = objectMapper.writeValueAsBytes(mapOf("name" to "", "data" to emptyMap<String, Any>()))

        MeterCapture().use { meters ->
            LogCapture(EventStreamRegistry::class).use { logs ->
                fresh.dispatch(channel, "{깨짐".toByteArray())
                fresh.dispatch(channel, "{깨짐".toByteArray())
                fresh.dispatch(channel, unnamed)

                assertThat(meters.counter(UserEventStreamMetrics.DROPPED, "reason", "unreadable")).isEqualTo(2.0)
                assertThat(meters.counter(UserEventStreamMetrics.DROPPED, "reason", "unnamed")).isEqualTo(1.0)
                assertThat(logs.lines("힌트 배달 무시", Level.WARN)).hasSize(1)
            }
        }
    }

    @Test
    fun `드레인 신호를 받으면 연결마다 창 안의 난수 지연 뒤 스스로 닫는다`() {
        val f = fixtures.memberWithNote()
        val draining = newRegistry(properties.copy(drainWindow = Duration.ofSeconds(1)))
        val streams = List(3) { recorder().also { e -> draining.open(f.userId, null, e) } }
        streams.forEach(::ready)

        MeterCapture().use { meters ->
            draining.onDraining()

            // 예약만 하고 그 자리에서 끊지 않는다
            assertThat(streams.none { it.isCompleted }).isTrue()
            streams.forEach { assertThat(it.awaitCompleted(Duration.ofSeconds(3))).isTrue() }
            assertThat(meters.counter(UserEventStreamMetrics.CLOSED, "reason", "drain")).isEqualTo(3.0)
        }
        assertThat(draining.openCount).isZero()
    }

    @Test
    fun `구독 상실을 주입하면 degraded 를 보내고 닫는다`() {
        val f = fixtures.memberWithNote()
        val lost = newRegistry()
        val emitter = recorder().also { lost.open(f.userId, null, it) }
        ready(emitter)

        EventStreamHintSubscriber(lost).subscriptionListener()
            .onRedisDisconnected(mockk<StatefulRedisPubSubConnectionImpl<String, String>>(relaxed = true))

        val degraded = emitter.nextEvent()
        assertThat(degraded?.name).isEqualTo("degraded")
        assertThat(degraded?.payload).containsEntry("reason", "valkey")
        assertThat(emitter.awaitCompleted(Duration.ofSeconds(3))).isTrue()
    }

    @Test
    fun `인스턴스 상한을 넘으면 Retry-After 를 싣고 거절한다`() {
        val f = fixtures.memberWithNote()
        val full = newRegistry(properties.copy(maxConnectionsPerInstance = 1))
        full.open(f.userId, null, recorder())

        assertThatThrownBy { full.open(f.userId, null, recorder()) }
            .isInstanceOfSatisfying(EventStreamCapacityExceededException::class.java) {
                assertThat(it.retryAfterSeconds).isEqualTo(properties.retryAfter.toSeconds().toInt())
            }
        assertThat(full.openCount).isEqualTo(1)
    }

    @Test
    fun `느린 연결에서 같은 노트의 힌트는 면을 합쳐 한 번만 보낸다`() {
        val f = fixtures.memberWithNote()
        val gate = CountDownLatch(1)
        val emitter = recorder(gate).also { registry.open(f.userId, null, it) }
        ready(emitter)
        val channel = UserEventHint.channel(UserEventHint.Scope.Workspace(f.workspaceId))
        val first = fixtures.note(f.project)

        registry.dispatch(
            channel,
            wire(UserEventHint.NoteChanged(f.workspaceId, requireNotNull(first.id), setOf(NoteChangeAspect.MEETING))),
        )
        awaitBlocked(emitter)
        registry.dispatch(channel, wire(noteChanged(f, NoteChangeAspect.MEETING)))
        registry.dispatch(channel, wire(noteChanged(f, NoteChangeAspect.ANALYSIS)))
        gate.countDown()

        assertThat(emitter.nextEvent()?.payload).containsEntry("noteId", first.id)
        val merged = emitter.nextEvent()
        assertThat(merged?.payload).containsEntry("noteId", f.noteId).containsEntry(
            "aspects",
            listOf("analysis", "meeting"),
        )
        assertThat(emitter.nextEvent(Duration.ofMillis(500))).isNull()
    }

    @Test
    fun `쌓인 힌트가 상한을 넘으면 resync 한 건으로 대체한다`() {
        val f = fixtures.memberWithNote()
        val small = newRegistry(properties.copy(maxPendingHints = 2))
        val gate = CountDownLatch(1)
        val emitter = recorder(gate).also { small.open(f.userId, null, it) }
        ready(emitter)
        val channel = UserEventHint.channel(UserEventHint.Scope.Workspace(f.workspaceId))

        MeterCapture().use { meters ->
            small.dispatch(channel, wire(noteChanged(f)))
            awaitBlocked(emitter)
            List(4) { requireNotNull(fixtures.note(f.project).id) }.forEach { noteId ->
                val hint = UserEventHint.NoteChanged(f.workspaceId, noteId, setOf(NoteChangeAspect.MEETING))
                small.dispatch(channel, wire(hint))
            }
            gate.countDown()

            assertThat(emitter.nextEvent()?.name).isEqualTo("note.changed")
            val resync = emitter.nextEvent()
            assertThat(resync?.name).isEqualTo("resync")
            assertThat(resync?.payload).containsEntry("reason", "overflow")
            assertThat(emitter.nextEvent(Duration.ofMillis(500))).isNull()
            assertThat(meters.counter(UserEventStreamMetrics.RESYNC, "reason", "overflow")).isEqualTo(1.0)
        }
    }

    /**
     * 완료 기준의 스레드 덤프 확인을 시험으로 남긴다. 연결을 여럿 열어도 연결마다 도는 것은 대기 큐에서 잠든 가상 스레드 하나이고,
     * Valkey 를 읽는 스택은 없다. 가상 스레드는 `Thread.getAllStackTraces` 에 안 나오므로 HotSpot 스레드 덤프(JSON)로 본다.
     */
    @Test
    fun `연결을 여럿 열어도 연결마다 Valkey 를 읽는 루프가 돌지 않는다`() {
        val f = fixtures.memberWithNote()
        val many = newRegistry(properties.copy(maxConnectionsPerUser = 50))
        val streams = List(20) { recorder().also { e -> many.open(f.userId, null, e) } }
        streams.forEach(::ready)

        val dump = Files.createTempDirectory("event-stream").resolve("threads.json")
        ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean::class.java)
            .dumpThreads(dump.toString(), HotSpotDiagnosticMXBean.ThreadDumpFormat.JSON)
        val threads = threadsOf(objectMapper.readValue(dump.toFile(), Map::class.java))
            .filter { (it["name"] as? String).orEmpty().startsWith("event-stream-") }
            .filterNot { (it["name"] as? String).orEmpty().startsWith("event-stream-relay") }

        assertThat(threads.size).isGreaterThanOrEqualTo(20)
        threads.forEach { thread ->
            val stack = (thread["stack"] as List<*>).joinToString("\n")
            assertThat(stack).contains("java.util.concurrent.Semaphore.tryAcquire")
            assertThat(stack).doesNotContainIgnoringCase("lettuce").doesNotContainIgnoringCase("redis")
        }
        many.onShutdown()
    }

    private fun threadsOf(node: Any?): List<Map<*, *>> = when (node) {
        is Map<*, *> -> (node["threads"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>() +
            node.values.flatMap(::threadsOf)

        is List<*> -> node.flatMap(::threadsOf)

        else -> emptyList()
    }

    private fun awaitBlocked(emitter: RecordingEmitter) {
        val deadline = Instant.now().plusSeconds(5)
        while (!emitter.blocked && Instant.now().isBefore(deadline)) Thread.sleep(10)
        assertThat(emitter.blocked).isTrue()
    }
}
