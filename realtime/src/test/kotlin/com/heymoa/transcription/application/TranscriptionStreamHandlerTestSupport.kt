package com.heymoa.transcription.application

import ch.qos.logback.classic.Level
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.shared.infra.TranscriptionProperties
import com.heymoa.support.log.LogCapture
import com.heymoa.transcription.application.dto.AttachedTranscriptionSession
import com.heymoa.transcription.application.dto.CompleteResult
import com.heymoa.transcription.application.dto.LeaseState
import com.heymoa.transcription.application.dto.PersistTranscriptSegmentCommand
import com.heymoa.transcription.application.dto.ReconnectReport
import com.heymoa.transcription.application.dto.TranscriptSegmentResult
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent
import com.heymoa.transcription.domain.SessionAudioBuffer
import com.heymoa.transcription.domain.TranscriptGap
import com.heymoa.transcription.infra.ecs.EcsTaskMetadataClient
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionClient
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionConnection
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionEvent
import io.hypersistence.tsid.TSID
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import org.springframework.context.ApplicationEventPublisher
import org.springframework.util.unit.DataSize
import java.net.URI
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList

internal class RecordingSink : TranscriptionAttachmentSink {
    val events = CopyOnWriteArrayList<TranscriptionStreamEvent>()

    @Volatile
    var closed = false

    override fun emit(event: TranscriptionStreamEvent) {
        events += event
    }

    override fun close() {
        closed = true
    }

    inline fun <reified T : TranscriptionStreamEvent> all(): List<T> = events.filterIsInstance<T>()
}

internal class Fixture(
    val handler: TranscriptionStreamHandler,
    val lifecycle: TranscriptionSessionLifecycleHandler,
    val handover: TranscriptionHandoverHandler,
    val persistence: PersistTranscriptSegmentHandler,
    val client: SonioxRealtimeTranscriptionClient,
    val connection: SonioxRealtimeTranscriptionConnection,
    val ingest: AudioIngestHandler,
    val onProvider: io.mockk.CapturingSlot<(SonioxRealtimeTranscriptionEvent) -> Unit>,
    val puts: MutableList<SessionAudioBuffer.PendingObject>,
    val gaps: MutableList<TranscriptGap>,
)

internal class MutableClock(@Volatile var now: Instant = Instant.parse("2026-09-26T00:00:00Z")) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId?): Clock = this

    override fun instant(): Instant = now
}

internal infix fun Duration.shouldBeLessThan(other: Duration) {
    check(this < other) { "$this 가 $other 보다 작아야 합니다." }
}

internal abstract class TranscriptionStreamHandlerSpec(body: TranscriptionStreamHandlerSpec.() -> Unit) :
    DescribeSpec() {
    val userId = "0HZX2K7M9Q4AA"

    var sessionId = TSID.fast().toString()
    val noteId = "0HZX2K7M9Q4AN"
    val frameBytes = 3_200

    fun LogCapture.of(event: String, level: Level? = null): List<String> =
        lines(event, level).filter { "sessionId=" !in it || "sessionId=$sessionId" in it }

    fun eventually(timeout: Duration = Duration.ofSeconds(3), condition: () -> Boolean) {
        val deadline = System.nanoTime() + timeout.toNanos()
        while (System.nanoTime() < deadline) {
            if (condition()) return
            Thread.sleep(10)
        }
        check(condition()) { "조건이 ${timeout.toMillis()}ms 안에 참이 되지 않았습니다." }
    }

    fun awaitInside(thread: Thread, type: kotlin.reflect.KClass<*>, method: String) = eventually {
        thread.stackTrace.any { it.className == type.java.name && it.methodName == method }
    }

    val periodsShortened = TranscriptionWaits(poll = Duration.ofMillis(10), uploadRetry = Duration.ofMillis(100))

    val drainWithin = Duration.ofSeconds(60)

    val noEndpointWait = periodsShortened.copy(drainEndpoint = Duration.ZERO)

    fun properties(
        flushBytes: Long,
        responseTimeout: Duration,
        bufferLimit: DataSize = DataSize.ofMegabytes(10),
        reconcileBeforeAttach: Duration = Duration.ofSeconds(2),
        finalDrainTimeout: Duration = Duration.ofSeconds(2),
        flushInterval: Duration = Duration.ofSeconds(5),
    ) = TranscriptionProperties(
        readyTimeout = Duration.ofMinutes(1),
        websocket = TranscriptionProperties.WebSocketProperties(
            maxBinaryMessageSize = DataSize.ofMegabytes(1),
            maxTextMessageSize = DataSize.ofKilobytes(16),
            idleTimeout = Duration.ofSeconds(60),
            sendTimeLimit = Duration.ofSeconds(10),
            sendBufferSize = DataSize.ofMegabytes(4),
        ),
        soniox = TranscriptionProperties.SonioxProperties(
            apiKey = "key",
            endpoint = URI.create("wss://example.test"),
            model = "stt-rt-v5",
            connectTimeout = Duration.ofSeconds(5),
            finalDrainTimeout = finalDrainTimeout,
            endpointDetection = TranscriptionProperties.EndpointDetectionProperties(
                2,
                0.3,
                Duration.ofMillis(1500),
            ),
            keepalive = TranscriptionProperties.KeepaliveProperties(
                idleAfter = Duration.ofSeconds(8),
                maxIdle = Duration.ofSeconds(60),
            ),
            sendTimeout = Duration.ofSeconds(2),
            responseTimeout = responseTimeout,
        ),
        watchdog = TranscriptionProperties.WatchdogProperties(Duration.ofSeconds(30), Duration.ofSeconds(60)),
        audio = TranscriptionProperties.AudioProperties(
            bucket = "bucket",
            region = "ap-northeast-2",
            flushInterval = flushInterval,
            flushBytes = DataSize.ofBytes(flushBytes),
            bufferLimit = bufferLimit,
            reconcileBeforeAttach = reconcileBeforeAttach,
        ),
    )

    fun fixture(
        flushBytes: Long = frameBytes.toLong(),
        responseTimeout: Duration = Duration.ofSeconds(15),
        bufferLimit: DataSize = DataSize.ofMegabytes(10),
        attached: AttachedTranscriptionSession = AttachedTranscriptionSession(
            sessionId = sessionId,
            noteId = noteId,
            epoch = 1,
            noteOffsetMs = 0,
            durableThroughSeq = -1,
            captureOriginSamples = null,
        ),
        clock: Clock = Clock.systemUTC(),
        reconcileBeforeAttach: Duration = Duration.ofSeconds(2),
        waits: TranscriptionWaits = periodsShortened,
        finalDrainTimeout: Duration = Duration.ofSeconds(2),
        flushInterval: Duration = Duration.ofSeconds(5),
    ): Fixture {
        val lifecycle = mockk<TranscriptionSessionLifecycleHandler>()
        val handover = mockk<TranscriptionHandoverHandler>()
        val persistence = mockk<PersistTranscriptSegmentHandler>()
        val client = mockk<SonioxRealtimeTranscriptionClient>()
        val connection = mockk<SonioxRealtimeTranscriptionConnection>(relaxed = true)
        val ingest = mockk<AudioIngestHandler>()
        val onProvider = slot<(SonioxRealtimeTranscriptionEvent) -> Unit>()
        val puts = CopyOnWriteArrayList<SessionAudioBuffer.PendingObject>()
        val props =
            properties(
                flushBytes,
                responseTimeout,
                bufferLimit,
                reconcileBeforeAttach,
                finalDrainTimeout,
                flushInterval,
            )
        val gaps = CopyOnWriteArrayList<TranscriptGap>()
        val gapRepository = mockk<TranscriptGapRepository> {
            every { save(any()) } answers { firstArg<TranscriptGap>().also(gaps::add) }
        }

        every { lifecycle.attach(userId, sessionId, any()) } returns attached
        every { lifecycle.renewLease(sessionId, any()) } returns LeaseState.HELD
        every { lifecycle.sealAudio(any(), any(), any(), any(), any(), any(), any()) } just Runs
        every { lifecycle.beginStop(sessionId, any(), any()) } returns true
        every { lifecycle.complete(sessionId, any()) } returns CompleteResult.COMPLETED
        every { lifecycle.interrupt(any(), any(), any()) } returns true
        every { lifecycle.closedReason(sessionId) } returns TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT
        every { handover.openHandover(any(), any()) } returns false
        every { handover.closeHandover(any(), any(), any(), any(), any()) } returns true
        every { handover.handoverAccepted(any(), any()) } returns true
        every { handover.handoverCut(any(), any()) } returns null
        every { handover.handoverHeard(any(), any()) } returns null
        every { handover.recordHandoverHeard(any(), any(), any(), any()) } just Runs
        every { handover.abandonHandover(any(), any()) } just Runs
        every { handover.markHandoverAlive(any(), any()) } just Runs
        every { handover.handoverFromStalledMs(any(), any()) } returns null
        every { handover.lastTranscribed(any(), any()) } returns null
        val storedOrigin = java.util.concurrent.atomic.AtomicReference<Long?>()
        every { lifecycle.fixCaptureOrigin(sessionId, any()) } answers {
            storedOrigin.updateAndGet { it ?: secondArg() }!!
        }
        every { ingest.enabled } returns true
        every { ingest.retryPendingRows() } just Runs
        every { ingest.reconcileSession(any()) } just Runs
        every { ingest.captureOriginSamples(any()) } returns attached.captureOriginSamples
        every { ingest.newBuffer() } answers {
            SessionAudioBuffer(props.audio.flushBytes.toBytes(), props.audio.flushInterval)
        }
        every { ingest.put(noteId, sessionId, any(), any()) } answers {
            puts += arg<SessionAudioBuffer.PendingObject>(3)
            true
        }
        every { client.connect(any(), any(), any(), capture(onProvider)) } returns connection
        every { connection.finish() } answers { onProvider.captured(SonioxRealtimeTranscriptionEvent.Finished) }
        every { persistence(any()) } answers {
            val command = firstArg<PersistTranscriptSegmentCommand>()
            TranscriptSegmentResult(
                segmentId = "0HZX2K7M9Q4A1",
                transcriptionSessionId = command.sessionId,
                sequence = 1,
                text = command.utterance.text,
                startedAtMs = command.utterance.startedAtMs,
                endedAtMs = command.utterance.endedAtMs,
            )
        }
        val handler = TranscriptionStreamHandler(
            lifecycle,
            handover,
            persistence,
            client,
            mockk<TranscriptionContextPort>(relaxed = true),
            props,
            TranscriptionMetrics(),
            mockk<ApplicationEventPublisher>(relaxed = true),
            ingest,
            clock,
            mockk<EcsTaskMetadataClient> { every { taskId } returns "task-1" },
            gapRepository,
            waits,
        )
        return Fixture(
            handler,
            lifecycle,
            handover,
            persistence,
            client,
            connection,
            ingest,
            onProvider,
            puts,
            gaps,
        )
    }

    fun Fixture.attach(
        socketId: String = "socket-1",
        clientInstanceId: String? = null,
        resendFromSeq: Int? = null,
        report: ReconnectReport = ReconnectReport.INITIAL,
    ): RecordingSink = RecordingSink().also {
        handler.attach(userId, sessionId, clientInstanceId, resendFromSeq, socketId, it, report)
    }

    fun Fixture.frame(seq: Int, socketId: String = "socket-1") =
        handler.receiveAudio(sessionId, socketId, seq, seq * 1_600L, ByteArray(frameBytes))

    init {
        beforeEach { sessionId = TSID.fast().toString() }
        body()
    }
}
