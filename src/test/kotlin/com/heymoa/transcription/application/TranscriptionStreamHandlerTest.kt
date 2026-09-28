package com.heymoa.transcription.application

import ch.qos.logback.classic.Level
import com.heymoa.diarization.application.MergePlanFactory
import com.heymoa.note.application.event.NoteTopicEvent
import com.heymoa.note.presentation.ws.NoteTopicEventListener
import com.heymoa.note.presentation.ws.NoteTopicMessageMapper
import com.heymoa.note.presentation.ws.NoteTopicRelay
import com.heymoa.support.log.LogCapture
import com.heymoa.support.metrics.MeterCapture
import com.heymoa.transcription.application.dto.AttachedTranscriptionSession
import com.heymoa.transcription.application.dto.HandoverCut
import com.heymoa.transcription.application.dto.LeaseState
import com.heymoa.transcription.application.dto.PersistTranscriptSegmentCommand
import com.heymoa.transcription.application.dto.ReconnectReason
import com.heymoa.transcription.application.dto.ReconnectReport
import com.heymoa.transcription.application.dto.TranscriptSegmentResult
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.ChunkSeqCoverage
import com.heymoa.transcription.domain.SessionAudioBuffer
import com.heymoa.transcription.domain.TranscriptGap
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.infra.TranscriptionMetrics
import com.heymoa.transcription.infra.TranscriptionProperties
import com.heymoa.transcription.infra.ecs.EcsTaskMetadataClient
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionClient
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionConnection
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionEvent
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionException
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.longs.shouldBeInRange
import io.kotest.matchers.longs.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.springframework.context.ApplicationEventPublisher
import org.springframework.dao.QueryTimeoutException
import org.springframework.transaction.CannotCreateTransactionException
import org.springframework.util.unit.DataSize
import java.net.URI
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class TranscriptionStreamHandlerTest :
    DescribeSpec({
        val userId = "0HZX2K7M9Q4AA"
        val sessionId = "0HZX2K7M9Q4AB"
        val noteId = "0HZX2K7M9Q4AN"
        val frameBytes = 3_200

        class RecordingSink : TranscriptionAttachmentSink {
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

        fun eventually(timeout: Duration = Duration.ofSeconds(3), condition: () -> Boolean) {
            val deadline = System.nanoTime() + timeout.toNanos()
            while (System.nanoTime() < deadline) {
                if (condition()) return
                Thread.sleep(10)
            }
            check(condition()) { "조건이 ${timeout.toMillis()}ms 안에 참이 되지 않았습니다." }
        }

        // 주기만 줄인다. 시한은 운영 값 그대로라 시한을 넘기는 시험만 제 시한을 줄여 넣는다
        val periodsShortened = TranscriptionWaits(poll = Duration.ofMillis(10), uploadRetry = Duration.ofMillis(100))

        // 드레인 시한. 시한을 보는 시험만 줄인다
        val drainWithin = Duration.ofSeconds(60)

        fun properties(
            flushBytes: Long,
            responseTimeout: Duration,
            bufferLimit: DataSize = DataSize.ofMegabytes(10),
            reconcileBeforeAttach: Duration = Duration.ofSeconds(2),
            finalDrainTimeout: Duration = Duration.ofSeconds(2),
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
                flushInterval = Duration.ofSeconds(5),
                flushBytes = DataSize.ofBytes(flushBytes),
                bufferLimit = bufferLimit,
                reconcileBeforeAttach = reconcileBeforeAttach,
            ),
        )

        class Fixture(
            val handler: TranscriptionStreamHandler,
            val lifecycle: TranscriptionSessionLifecycleHandler,
            val persistence: PersistTranscriptSegmentHandler,
            val client: SonioxRealtimeTranscriptionClient,
            val connection: SonioxRealtimeTranscriptionConnection,
            val ingest: AudioIngestHandler,
            val onProvider: io.mockk.CapturingSlot<(SonioxRealtimeTranscriptionEvent) -> Unit>,
            val puts: MutableList<SessionAudioBuffer.PendingObject>,
            val gaps: MutableList<TranscriptGap>,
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
            eventPublisher: ApplicationEventPublisher = mockk(relaxed = true),
        ): Fixture {
            val lifecycle = mockk<TranscriptionSessionLifecycleHandler>()
            val persistence = mockk<PersistTranscriptSegmentHandler>()
            val client = mockk<SonioxRealtimeTranscriptionClient>()
            val connection = mockk<SonioxRealtimeTranscriptionConnection>(relaxed = true)
            val ingest = mockk<AudioIngestHandler>()
            val onProvider = slot<(SonioxRealtimeTranscriptionEvent) -> Unit>()
            val puts = CopyOnWriteArrayList<SessionAudioBuffer.PendingObject>()
            val props = properties(flushBytes, responseTimeout, bufferLimit, reconcileBeforeAttach, finalDrainTimeout)
            val gaps = CopyOnWriteArrayList<TranscriptGap>()
            val gapRepository = mockk<TranscriptGapRepository> {
                every { save(any()) } answers { firstArg<TranscriptGap>().also(gaps::add) }
            }

            every { lifecycle.attach(userId, sessionId, any()) } returns attached
            every { lifecycle.renewLease(sessionId, any()) } returns LeaseState.HELD
            every { lifecycle.sealAudio(any(), any(), any(), any(), any(), any()) } just Runs
            every { lifecycle.complete(sessionId, any()) } returns true
            every { lifecycle.interrupt(any(), any(), any()) } just Runs
            every { lifecycle.closedReason(sessionId) } returns TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT
            // 두 스트림 겹치기(APP-728)는 시험이 켤 때만. 안 열리면 드레인은 한 스트림으로 넘긴다
            every { lifecycle.openHandover(any(), any()) } returns false
            every { lifecycle.closeHandover(any(), any(), any(), any(), any()) } returns true
            every { lifecycle.handoverAccepted(any(), any()) } returns true
            every { lifecycle.handoverCut(any(), any()) } returns null
            every { lifecycle.handoverHeard(any(), any()) } returns null
            every { lifecycle.recordHandoverHeard(any(), any(), any(), any()) } just Runs
            every { lifecycle.abandonHandover(any(), any()) } just Runs
            every { lifecycle.markHandoverAlive(any(), any()) } just Runs
            every { lifecycle.clearHandoverAlive(any()) } just Runs
            every { lifecycle.handoverFromStalledMs(any(), any()) } returns null
            every { lifecycle.lastTranscribed(any(), any()) } returns null
            // 행의 조건부 UPDATE 처럼 먼저 적은 값이 이기고, 진 쪽은 이긴 값을 돌려받는다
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
            every { client.connect(any(), any(), capture(onProvider)) } returns connection
            // 진짜 업체처럼 finish 에 곧바로 답한다. 안 답하면 끊긴 부착마다 3초를 기다린다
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
                persistence,
                client,
                props,
                TranscriptionMetrics(),
                eventPublisher,
                ingest,
                clock,
                mockk<EcsTaskMetadataClient> { every { taskId } returns "task-1" },
                gapRepository,
                waits,
            )
            return Fixture(handler, lifecycle, persistence, client, connection, ingest, onProvider, puts, gaps)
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

        describe("부착은") {
            it("에포크와 이미 저장된 조각 번호를 connected 로 알린다") {
                val fixture = fixture(
                    attached = AttachedTranscriptionSession(sessionId, noteId, 3, 0, 9, 0),
                )

                val sink = fixture.attach()

                sink.events.first() shouldBe
                    TranscriptionStreamEvent.Connected(sessionId, epoch = 3, durableThroughSeq = 9)
            }

            // 다른 인스턴스가 ACK 한 뒤 행을 남기기 전에 죽었으면 그 오브젝트는 S3 에만 있다. 행만 보고 durable 을 세면
            // 브라우저가 이미 지운 번호를 기다린다
            it("S3 에만 있던 오브젝트를 행으로 맞춘 뒤 durable 을 센다") {
                val fixture = fixture()
                fun row(seqs: IntRange) = AudioObject.create(
                    transcriptionSessionId = sessionId,
                    objectSeq = seqs.first,
                    s3Key = "1-${seqs.first}.pcm",
                    bytes = 3_200L * seqs.count(),
                    checksum = "c",
                    firstChunkSeq = seqs.first,
                    lastChunkSeq = seqs.last,
                    captureStartSamples = seqs.first * 1_600L,
                    epoch = 1,
                )
                val rows = CopyOnWriteArrayList(listOf(row(0..9)))
                every { fixture.ingest.reconcileSession(sessionId) } answers { rows += row(10..19) }
                every { fixture.lifecycle.attach(userId, sessionId, any()) } answers {
                    AttachedTranscriptionSession(sessionId, noteId, 2, 0, ChunkSeqCoverage.throughSeqOf(rows), 0)
                }

                val sink = fixture.attach()

                sink.all<TranscriptionStreamEvent.Connected>().single().durableThroughSeq shouldBe 19
            }

            // docker QA p51s3 stop-s3-slow-8s: S3 LIST 를 부착 경로에서 기다려 재부착 줄이 15초 늦었고 web stop 상한(25초)을
            // 넘겼다. 대조를 건너뛴 durable 은 행만 센 값이라 실제보다 작을 수만 있다 — 브라우저가 더 보낼 뿐이다
            it("S3 대조가 느리면 상한만 기다리고 행이 아는 durable 로 붙은 뒤 대조는 뒤에서 마친다") {
                val fixture = fixture(reconcileBeforeAttach = Duration.ofMillis(200))
                fun row(seqs: IntRange) = AudioObject.create(
                    transcriptionSessionId = sessionId,
                    objectSeq = seqs.first,
                    s3Key = "1-${seqs.first}.pcm",
                    bytes = 3_200L * seqs.count(),
                    checksum = "c",
                    firstChunkSeq = seqs.first,
                    lastChunkSeq = seqs.last,
                    captureStartSamples = seqs.first * 1_600L,
                    epoch = 1,
                )
                val rows = CopyOnWriteArrayList(listOf(row(0..9)))
                val inS3 = listOf(row(0..9), row(10..19))
                val listed = CountDownLatch(1)
                every { fixture.ingest.reconcileSession(sessionId) } answers {
                    listed.await(5, TimeUnit.SECONDS)
                    rows += inS3.filterNot { obj -> rows.any { it.s3Key == obj.s3Key } }
                }
                every { fixture.lifecycle.attach(userId, sessionId, any()) } answers {
                    AttachedTranscriptionSession(sessionId, noteId, 2, 0, ChunkSeqCoverage.throughSeqOf(rows), 0)
                }

                val startedAt = System.nanoTime()
                val (sink, warns) = LogCapture(TranscriptionStreamHandler::class).use { logs ->
                    fixture.attach() to logs.lines("부착 전 오디오 대조가 늦어 뒤로 미룹니다", Level.WARN)
                }
                val attachMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)

                attachMs shouldBeLessThan 1_000L
                val reported = sink.all<TranscriptionStreamEvent.Connected>().single().durableThroughSeq
                reported shouldBe 9
                (reported <= ChunkSeqCoverage.throughSeqOf(inS3)) shouldBe true
                warns.single().let { it.contains("sessionId=$sessionId") && it.contains("elapsedMs=") } shouldBe true
                listed.countDown()
                eventually { rows.size == 2 }
            }

            // codex astra #2. 대조를 미뤄 행 없이 붙으면 이미 ACK 된 5초 뒤 조각이 원점이 되어 발화가 5초 앞당겨졌고,
            // 전사 커서(4초)와 견주면 새 소리까지 이미 전사된 것으로 버렸다
            it("대조를 미뤄 행 없이 붙었으면 원점을 행에서 다시 읽을 때까지 업체로 안 보내고 그 원점으로 보낸다") {
                val fixture = fixture(
                    reconcileBeforeAttach = Duration.ofMillis(100),
                    attached = AttachedTranscriptionSession(
                        sessionId,
                        noteId,
                        epoch = 2,
                        noteOffsetMs = 0,
                        durableThroughSeq = -1,
                        captureOriginSamples = null,
                        transcribedThroughMs = 4_000,
                    ),
                )
                val listed = CountDownLatch(1)
                every { fixture.ingest.reconcileSession(sessionId) } answers { listed.await(5, TimeUnit.SECONDS) }
                every { fixture.ingest.captureOriginSamples(sessionId) } answers {
                    if (listed.count == 0L) 0L else null
                }
                val sink = fixture.attach(resendFromSeq = 50)

                (50..54).forEach { fixture.frame(it) }
                Thread.sleep(200)
                verify(exactly = 0) { fixture.connection.sendAudio(any()) }

                listed.countDown()

                verify(timeout = 2_000, exactly = 5) { fixture.connection.sendAudio(any()) }
                fixture.onProvider.captured(
                    SonioxRealtimeTranscriptionEvent.Tokens(
                        listOf(
                            SonioxRealtimeTranscriptionEvent.Token("안녕", 0, 400, true, null, null),
                            SonioxRealtimeTranscriptionEvent.Token("<end>", 400, 400, true, null, null),
                        ),
                    ),
                )
                sink.all<TranscriptionStreamEvent.Final>().single().startedAtMs shouldBe 5_000
            }

            // codex astra 2차 #7. 행에 원점이 있는데도 S3 대조가 늦다는 것만으로 업체 몫을 들고 있다가 한꺼번에 넘겨, 따라잡기가
            // 최신 3초 앞을 버렸다
            // 드레인하는 옛 태스크가 flush 로 행까지 남기고 보낸 재부착이다. 대조가 찾을 것이 없는데 첫 S3 LIST(운영 약 200ms)를
            // 끊김 공백에 얹고 있었다
            it("서버가 보낸 재부착이면 S3 대조를 기다리지 않고 붙는다") {
                val fixture = fixture(reconcileBeforeAttach = Duration.ofSeconds(5))
                val listed = CountDownLatch(1)
                every { fixture.ingest.reconcileSession(sessionId) } answers { listed.await(5, TimeUnit.SECONDS) }

                val startedAt = System.nanoTime()
                val (sink, warns) = LogCapture(TranscriptionStreamHandler::class).use { logs ->
                    fixture.attach(report = ReconnectReport(ReconnectReason.SERVER_REATTACH, 0, 0)) to
                        logs.lines("부착 전 오디오 대조가 늦어 뒤로 미룹니다", Level.WARN)
                }
                val attachMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
                listed.countDown()

                attachMs shouldBeLessThan 1_000L
                sink.all<TranscriptionStreamEvent.Connected>().size shouldBe 1
                warns shouldBe emptyList()
                verify(timeout = 1_000) { fixture.ingest.reconcileSession(sessionId) }
            }

            it("원점을 행에서 이미 알면 S3 대조가 늦어도 들지 않고 곧바로 업체로 보낸다") {
                val fixture = fixture(
                    reconcileBeforeAttach = Duration.ofMillis(100),
                    attached = AttachedTranscriptionSession(sessionId, noteId, 2, 0, 49, captureOriginSamples = 0),
                )
                val listed = CountDownLatch(1)
                every { fixture.ingest.reconcileSession(sessionId) } answers { listed.await(5, TimeUnit.SECONDS) }
                fixture.attach(resendFromSeq = 50)

                (50..54).forEach { fixture.frame(it) }

                verify(timeout = 1_000, exactly = 5) { fixture.connection.sendAudio(any()) }
                listed.countDown()
            }

            // codex astra 2차 #1. 보류가 대조의 시간 초과에만 걸려, 대조가 상한 안에 끝났는데 원점을 모르는 부착은 먼저 온 조각을
            // 원점으로 잡았다. 대조가 끝난 뒤 행에서 한 번 다시 읽는다(그사이 다른 서버가 행을 남겼을 수 있다)
            it("대조가 상한 안에 끝났어도 원점을 모르면 행에서 다시 읽은 원점으로 보낸다") {
                val fixture = fixture(
                    attached = AttachedTranscriptionSession(
                        sessionId,
                        noteId,
                        epoch = 2,
                        noteOffsetMs = 0,
                        durableThroughSeq = -1,
                        captureOriginSamples = null,
                        transcribedThroughMs = 4_000,
                    ),
                )
                every { fixture.ingest.captureOriginSamples(sessionId) } returns 0L
                val sink = fixture.attach(resendFromSeq = 50)

                (50..54).forEach { fixture.frame(it) }

                verify(timeout = 2_000, exactly = 5) { fixture.connection.sendAudio(any()) }
                fixture.onProvider.captured(
                    SonioxRealtimeTranscriptionEvent.Tokens(
                        listOf(
                            SonioxRealtimeTranscriptionEvent.Token("안녕", 0, 400, true, null, null),
                            SonioxRealtimeTranscriptionEvent.Token("<end>", 400, 400, true, null, null),
                        ),
                    ),
                )
                sink.all<TranscriptionStreamEvent.Final>().single().startedAtMs shouldBe 5_000
            }

            // codex astra 3차. 0~3초가 발화로 남고 첫 S3 올리기 전에 서버가 죽었다. 행도 ACK 도 없어(durable -1) 보류하지 않아
            // 먼저 온 실시간 30번이 원점이 됐고, 3~6초를 0~3초로 셈해 이미 전사된 구간으로 버렸다. 공백도 안 남았다
            it("행도 ACK 도 없이 전사된 발화만 있으면 브라우저가 가진 가장 앞 조각이 올 때까지 원점을 보류한다") {
                val fixture = fixture(
                    attached = AttachedTranscriptionSession(
                        sessionId,
                        noteId,
                        epoch = 2,
                        noteOffsetMs = 0,
                        durableThroughSeq = -1,
                        captureOriginSamples = null,
                        transcribedThroughMs = 3_000,
                    ),
                )
                val sink = fixture.attach(resendFromSeq = 0)

                (30..59).forEach { fixture.frame(it) }
                (0..29).forEach { fixture.frame(it) }

                verify(timeout = 2_000, exactly = 30) { fixture.connection.sendAudio(any()) }
                fixture.gaps shouldBe emptyList()
                fixture.onProvider.captured(
                    SonioxRealtimeTranscriptionEvent.Tokens(
                        listOf(
                            SonioxRealtimeTranscriptionEvent.Token("안녕", 0, 400, true, null, null),
                            SonioxRealtimeTranscriptionEvent.Token("<end>", 400, 400, true, null, null),
                        ),
                    ),
                )
                sink.all<TranscriptionStreamEvent.Final>().single().startedAtMs shouldBe 3_000
            }

            it("같은 세션에 새 부착이 오면 옛 부착에 superseded 를 보내고 닫는다") {
                val fixture = fixture()
                val first = fixture.attach("socket-1")
                every { fixture.lifecycle.attach(userId, sessionId, any()) } returns
                    AttachedTranscriptionSession(sessionId, noteId, 2, 0, -1, null)

                val second = fixture.attach("socket-2")

                first.all<TranscriptionStreamEvent.Superseded>().single().sessionId shouldBe sessionId
                first.closed shouldBe true
                second.closed shouldBe false
                // 옛 소켓에 늦게 도착한 조각과 stop 은 새 부착의 것이 아니다
                fixture.frame(0, socketId = "socket-1")
                fixture.handler.stop(sessionId, "socket-1", finalChunkSeq = 0)
                Thread.sleep(100)
                fixture.puts.size shouldBe 0
                verify(exactly = 0) { fixture.connection.sendAudio(any()) }
                verify(exactly = 0) { fixture.lifecycle.complete(any(), any()) }
                second.events shouldBe listOf(TranscriptionStreamEvent.Connected(sessionId, 2, -1))
            }

            // 두 부착이 겹쳐 들어오면 맵에 늦게 닿은 쪽이 아니라 DB 가 더 큰 에포크를 준 쪽이 주인이다
            it("에포크가 낮은 부착이 늦게 닿으면 그쪽을 밀어내고 먼저 닿은 새 부착은 그대로 둔다") {
                val fixture = fixture()
                val slowEntered = CountDownLatch(1)
                val releaseSlow = CountDownLatch(1)
                val calls = java.util.concurrent.atomic.AtomicInteger()
                every { fixture.lifecycle.attach(userId, sessionId, any()) } answers {
                    if (calls.incrementAndGet() == 1) {
                        slowEntered.countDown()
                        releaseSlow.await(5, TimeUnit.SECONDS)
                        AttachedTranscriptionSession(sessionId, noteId, 2, 0, -1, 0)
                    } else {
                        AttachedTranscriptionSession(sessionId, noteId, 3, 0, -1, 0)
                    }
                }
                val stale = RecordingSink()
                val slow = Thread.ofVirtual().start {
                    fixture.handler.attach(userId, sessionId, null, null, "socket-old", stale)
                }
                slowEntered.await(2, TimeUnit.SECONDS) shouldBe true
                val fresh = fixture.attach("socket-new")

                releaseSlow.countDown()
                slow.join(Duration.ofSeconds(5)) shouldBe true

                stale.events shouldBe listOf(TranscriptionStreamEvent.Superseded(sessionId))
                stale.closed shouldBe true
                fresh.closed shouldBe false
                fixture.frame(0, socketId = "socket-old")
                fixture.frame(0, socketId = "socket-new")
                eventually { fresh.all<TranscriptionStreamEvent.Ack>().isNotEmpty() }
                fixture.puts.map { it.firstChunkSeq } shouldContainExactly listOf(0)
                verify { fixture.ingest.put(noteId, sessionId, 3, any()) }
            }

            it("리스 갱신이 다른 주인을 답하면 superseded 를 보내고 버퍼를 올리지 않는다") {
                val fixture = fixture(flushBytes = 1_000_000)
                val sink = fixture.attach()
                fixture.frame(0)
                every { fixture.lifecycle.renewLease(sessionId, 1) } returns LeaseState.SUPERSEDED

                fixture.handler.renewLeases()

                sink.all<TranscriptionStreamEvent.Superseded>().size shouldBe 1
                sink.closed shouldBe true
                Thread.sleep(100)
                fixture.puts.size shouldBe 0
            }

            // DB 가 흔들리는 동안 녹음을 끊으면 RDS 페일오버 90초가 곧 녹음 공백이다
            it("리스 갱신이 DB 장애로 던지면 주인으로 보고 소리를 계속 받는다") {
                val fixture = fixture()
                val sink = fixture.attach()
                every { fixture.lifecycle.renewLease(sessionId, 1) } throws
                    org.springframework.dao.DataAccessResourceFailureException("db down")

                fixture.handler.renewLeases()
                fixture.frame(0)

                eventually { sink.all<TranscriptionStreamEvent.Ack>().isNotEmpty() }
                sink.closed shouldBe false
                sink.all<TranscriptionStreamEvent.Superseded>().size shouldBe 0
                verify(exactly = 0) { fixture.lifecycle.interrupt(any(), any(), any()) }

                every { fixture.lifecycle.renewLease(sessionId, 1) } returns LeaseState.SUPERSEDED
                fixture.handler.renewLeases()
                sink.all<TranscriptionStreamEvent.Superseded>().size shouldBe 1
            }
        }

        describe("정본 경로는") {
            it("이미 저장됐거나 이미 받은 번호를 조용히 버린다") {
                val fixture = fixture(attached = AttachedTranscriptionSession(sessionId, noteId, 2, 0, 4, 0))
                val sink = fixture.attach()

                listOf(3, 4, 5, 5, 6).forEach { fixture.frame(it) }

                eventually { fixture.puts.size == 2 }
                fixture.puts.map { it.firstChunkSeq } shouldContainExactly listOf(5, 6)
                sink.all<TranscriptionStreamEvent.Error>().size shouldBe 0
                verify(timeout = 1_000, exactly = 2) { fixture.connection.sendAudio(any()) }
            }

            it("프레임을 받는 동안 DB 를 묻지 않는다") {
                val fixture = fixture()
                fixture.attach()

                repeat(5) { fixture.frame(it) }

                eventually { fixture.puts.size == 5 }
                verify(exactly = 0) { fixture.lifecycle.renewLease(any(), any()) }
                verify(exactly = 0) { fixture.lifecycle.interrupt(any(), any(), any()) }
            }

            it("S3 에 올라간 조각만 순서대로 ACK 하고 실패한 조각을 건너뛰지 않는다") {
                val fixture = fixture()
                var failures = 1
                every { fixture.ingest.put(noteId, sessionId, 1, any()) } answers {
                    val pending = arg<SessionAudioBuffer.PendingObject>(3)
                    if (pending.firstChunkSeq == 0 && failures-- > 0) return@answers false
                    fixture.puts += pending
                    true
                }
                val sink = fixture.attach()

                fixture.frame(0)
                fixture.frame(1)

                eventually(Duration.ofSeconds(5)) { sink.all<TranscriptionStreamEvent.Ack>().size == 2 }
                sink.all<TranscriptionStreamEvent.Ack>().map { it.throughChunkSeq } shouldContainExactly listOf(0, 1)
            }

            it("업체가 매달려도 ACK 는 늦지 않는다") {
                val fixture = fixture()
                val hung = CountDownLatch(1)
                every { fixture.connection.sendAudio(any()) } answers { hung.await(30, TimeUnit.SECONDS) }
                val sink = fixture.attach()

                val startedAt = System.nanoTime()
                repeat(3) { fixture.frame(it) }

                eventually(Duration.ofSeconds(1)) {
                    sink.all<TranscriptionStreamEvent.Ack>().lastOrNull()?.throughChunkSeq ==
                        2
                }
                Duration.ofNanos(System.nanoTime() - startedAt) shouldBeLessThan Duration.ofSeconds(1)
                hung.countDown()
            }
        }

        // 다시 붙은 브라우저는 실시간 조각을 먼저, 밀린 조각을 남는 대역으로 보낸다(web e721c8b). 번호가 거꾸로 온다
        describe("번호가 거꾸로 오면") {
            it("순서와 무관하게 받고 중복만 버리며, 밀린 조각은 업체로 보내지 않는다") {
                val fixture = fixture(attached = AttachedTranscriptionSession(sessionId, noteId, 2, 0, 4, 0))
                fixture.attach()

                listOf(10, 5, 6, 10, 7, 4, 8, 6, 9, 11).forEach { fixture.frame(it) }

                eventually { fixture.puts.size == 7 }
                Thread.sleep(100)
                fixture.puts.map { it.firstChunkSeq }.sorted() shouldContainExactly (5..11).toList()
                verify(timeout = 1_000, exactly = 2) { fixture.connection.sendAudio(any()) }
            }

            it("ACK 는 앞에서부터 빈칸 없이 이어진 구간까지만 하고, 빈칸이 메워지면 한꺼번에 올린다") {
                val fixture = fixture(attached = AttachedTranscriptionSession(sessionId, noteId, 2, 0, 4, 0))
                val sink = fixture.attach()

                listOf(10, 5, 6, 7, 8).forEach { fixture.frame(it) }
                eventually { fixture.puts.size == 5 }
                Thread.sleep(100)
                sink.all<TranscriptionStreamEvent.Ack>().map { it.throughChunkSeq } shouldContainExactly
                    listOf(5, 6, 7, 8)

                fixture.frame(9)

                eventually { sink.all<TranscriptionStreamEvent.Ack>().last().throughChunkSeq == 10 }
                sink.all<TranscriptionStreamEvent.Ack>().map { it.throughChunkSeq } shouldContainExactly
                    listOf(5, 6, 7, 8, 10)
            }

            it("실시간 조각과 밀린 조각을 같은 오브젝트에 섞지 않는다") {
                val fixture = fixture(
                    flushBytes = 1_000_000,
                    attached = AttachedTranscriptionSession(sessionId, noteId, 2, 0, 4, 0),
                )
                fixture.attach()

                listOf(10, 5, 11, 6, 12, 7).forEach { fixture.frame(it) }
                fixture.handler.stop(sessionId, "socket-1", 12)

                fixture.puts.map { it.firstChunkSeq..it.lastChunkSeq }.toSet() shouldBe setOf(10..12, 5..7)
                fixture.puts.forEach { it.captureStartSamples shouldBe it.firstChunkSeq * 1_600L }
            }

            // 죽은 인스턴스는 S3 ACK 보다 앞서 업체로 보내고 발화까지 저장한다. S3 커서만 보고 다시 보내면 같은 말이
            // 두 번 저장된다(docker 실측 re/0925-192549-kill: durable 305, 전사 329 까지, 중복 24조각)
            it("이미 발화로 저장된 구간은 S3 에만 올리고 업체로 다시 보내지 않는다") {
                val fixture = fixture(
                    attached = AttachedTranscriptionSession(
                        sessionId,
                        noteId,
                        epoch = 2,
                        noteOffsetMs = 60_000,
                        durableThroughSeq = 4,
                        captureOriginSamples = 0,
                        transcribedThroughMs = 60_800,
                    ),
                )
                val sink = fixture.attach()

                (5..10).forEach { fixture.frame(it) }

                eventually { fixture.puts.size == 6 }
                fixture.puts.map { it.firstChunkSeq } shouldContainExactly (5..10).toList()
                verify(timeout = 1_000, exactly = 3) { fixture.connection.sendAudio(any()) }
                Thread.sleep(100)
                verify(exactly = 3) { fixture.connection.sendAudio(any()) }
                fixture.onProvider.captured(
                    SonioxRealtimeTranscriptionEvent.Tokens(
                        listOf(
                            SonioxRealtimeTranscriptionEvent.Token("이어서", 0, 300, true, null, null),
                            SonioxRealtimeTranscriptionEvent.Token("<end>", 300, 300, true, null, null),
                        ),
                    ),
                )
                sink.all<TranscriptionStreamEvent.Final>().single().startedAtMs shouldBe 60_800
            }

            it("브라우저가 이미 지운 번호는 기다리지 않는다") {
                val fixture = fixture(attached = AttachedTranscriptionSession(sessionId, noteId, 2, 0, 4, 0))

                val sink = fixture.attach(resendFromSeq = 8)
                fixture.frame(8)
                fixture.frame(9)

                sink.events.first() shouldBe TranscriptionStreamEvent.Connected(sessionId, 2, durableThroughSeq = 7)
                eventually { sink.all<TranscriptionStreamEvent.Ack>().lastOrNull()?.throughChunkSeq == 9 }
            }

            // 못 올린 것을 버리고 ACK 로 건너면 브라우저가 그 구간을 지운다. 브라우저는 아직 들고 있으니 다시 붙어
            // 다시 받는다. 밀린 조각이 몰려오면 상한에 몇 초 만에 닿는다
            it("못 올린 것이 상한을 넘으면 버린 구간을 ACK 로 건너지 않고 다시 붙으라고 한다") {
                val fixture = fixture(bufferLimit = DataSize.ofBytes(3L * frameBytes))
                every { fixture.ingest.put(noteId, sessionId, 1, any()) } answers {
                    val pending = arg<SessionAudioBuffer.PendingObject>(3)
                    if (pending.firstChunkSeq == 0) return@answers false
                    fixture.puts += pending
                    true
                }
                val sink = fixture.attach()

                repeat(6) { fixture.frame(it) }

                eventually { sink.all<TranscriptionStreamEvent.Reattach>().isNotEmpty() }
                sink.all<TranscriptionStreamEvent.Reattach>().single().reason shouldBe "BUFFER_FULL"
                eventually { sink.closed }
                // 다시 올리기(100ms)를 여러 번 돌 만큼 둔다
                Thread.sleep(500)
                sink.all<TranscriptionStreamEvent.Ack>().size shouldBe 0
            }

            // codex astra #12. 버린 오브젝트마다 ERROR 라 한 번의 초과가 Slack 에 여러 번 갔다. 브라우저가 들고 있다 다시
            // 보내므로 아직 유실이 아니다 — 유실은 세션이 닫힐 때 fold 의 ERROR 가 말한다
            it("상한을 넘으면 사건마다 WARN 한 줄만 남기고 같은 사건의 버림은 줄을 더 안 남긴다") {
                val fixture = fixture(bufferLimit = DataSize.ofBytes(3L * frameBytes))
                every { fixture.ingest.put(noteId, sessionId, 1, any()) } returns false

                val (warns, errors) = LogCapture(DurableAudioWriter::class).use { logs ->
                    val sink = fixture.attach()
                    repeat(10) { fixture.frame(it) }
                    eventually { sink.closed }
                    Thread.sleep(300)
                    val event = "S3 에 못 올린 오디오가 상한을 넘어 이 오브젝트를 버리고 다시 붙게 합니다"
                    logs.lines(event, Level.WARN) to logs.lines(event, Level.ERROR)
                }

                errors shouldBe emptyList()
                warns.size shouldBe 1
            }

            // 소켓을 서버가 닫으면 연결 해제 이벤트가 부착을 못 찾는다. 스스로 떼지 않으면 남아서 리스를 계속 민다
            it("상한을 넘어 다시 붙으라고 할 때 부착을 떼어 리스를 더 밀지 않는다") {
                val fixture = fixture(bufferLimit = DataSize.ofBytes(3L * frameBytes))
                every { fixture.ingest.put(noteId, sessionId, 1, any()) } returns false
                val sink = fixture.attach()

                repeat(6) { fixture.frame(it) }
                eventually { sink.all<TranscriptionStreamEvent.Reattach>().isNotEmpty() }

                verify(timeout = 15_000) { fixture.connection.close() }
                fixture.handler.renewLeases()
                verify(exactly = 0) { fixture.lifecycle.renewLease(any(), any()) }
            }
        }

        describe("연결이 끊기면") {
            it("세션을 끝내지 않고 버퍼를 올린 뒤 업체 연결만 닫는다") {
                val fixture = fixture(flushBytes = 1_000_000)
                val sink = fixture.attach()
                fixture.frame(0)
                verify(timeout = 1_000) { fixture.connection.sendAudio(any()) }

                fixture.handler.detach(sessionId, "socket-1")

                eventually { fixture.puts.size == 1 }
                verify(timeout = 1_000) { fixture.connection.close() }
                verify(exactly = 0) { fixture.lifecycle.interrupt(any(), any(), any()) }
                verify(exactly = 0) { fixture.lifecycle.complete(any(), any()) }
                sink.all<TranscriptionStreamEvent.Completed>().size shouldBe 0
            }

            // 브라우저는 completed 를 받으면 들고 있던 것을 놓는다. 받은 것 중 못 올린 것이 있으면 그 소리는 어디에도 없다
            it("회의가 다른 곳에서 끝났는데 받은 조각을 다 저장하지 못했으면 completed 를 보내지 않는다") {
                val fixture = fixture()
                val sink = fixture.attach()
                fixture.frame(0)
                fixture.frame(2)
                eventually { fixture.puts.size == 2 }
                every { fixture.lifecycle.renewLease(sessionId, 1) } returns LeaseState.CLOSED

                fixture.handler.renewLeases()

                eventually { sink.closed }
                sink.all<TranscriptionStreamEvent.Completed>().size shouldBe 0
                sink.all<TranscriptionStreamEvent.Error>().single().code shouldBe
                    TranscriptionStreamEvent.Code.SESSION_NOT_CONNECTABLE
            }

            // 받은 것을 다 올렸으면 잃은 소리가 없다. 못 올린 것이 있을 때만 받은 끝을 넘겨 봉인이 S3 에 없는 소리를 센다
            it("받은 조각을 다 저장하지 못한 채 접히면 받은 끝을 잃은 소리 계산에 넘긴다") {
                val fixture = fixture()
                val sink = fixture.attach()
                fixture.frame(0)
                fixture.frame(2)
                eventually { fixture.puts.size == 2 }
                every { fixture.lifecycle.renewLease(sessionId, 1) } returns LeaseState.CLOSED

                fixture.handler.renewLeases()

                eventually { sink.closed }
                verify { fixture.lifecycle.sealAudio(sessionId, null, 0, 4_800, 1, 4_800) }
            }

            // D-10. 남이 회의를 끝냈다. web 이 「회의가 끝나 이 기기에 남은 소리를 올리지 못했어요」를 말한다
            it("회의가 끝나 접히는데 못 올린 것이 있으면 오류에 MEETING_ENDED 까닭을 싣는다") {
                val fixture = fixture()
                every { fixture.lifecycle.closedReason(sessionId) } returns TranscriptionSessionEndReason.MEETING_ENDED
                val sink = fixture.attach()
                fixture.frame(0)
                fixture.frame(2)
                eventually { fixture.puts.size == 2 }
                every { fixture.lifecycle.renewLease(sessionId, 1) } returns LeaseState.CLOSED

                fixture.handler.renewLeases()

                eventually { sink.closed }
                sink.all<TranscriptionStreamEvent.Error>().single().reason shouldBe
                    TranscriptionStreamEvent.Reason.MEETING_ENDED
            }

            it("회의가 다른 곳에서 끝났으면 리스 갱신에서 알아채고 봉인한 뒤 completed 를 보낸다") {
                val fixture = fixture(flushBytes = 1_000_000)
                val sink = fixture.attach()
                fixture.frame(0)
                every { fixture.lifecycle.renewLease(sessionId, 1) } returns LeaseState.CLOSED

                fixture.handler.renewLeases()

                eventually { sink.all<TranscriptionStreamEvent.Completed>().size == 1 }
                fixture.puts.size shouldBe 1
                verify { fixture.lifecycle.sealAudio(sessionId, null, 0, any(), 1, 0) }
                verify(exactly = 0) { fixture.lifecycle.interrupt(any(), any(), any()) }
                sink.closed shouldBe true
            }
        }

        describe("stop 은") {
            it("남은 소리를 올리고 업체 응답을 기다린 뒤 봉인하고 완료한다") {
                val fixture = fixture(flushBytes = 1_000_000)
                val sink = fixture.attach()
                fixture.frame(0)
                fixture.frame(1)

                fixture.handler.stop(sessionId, "socket-1", finalChunkSeq = 1)

                fixture.puts.single().lastChunkSeq shouldBe 1
                verify { fixture.connection.finish() }
                io.mockk.verifyOrder {
                    fixture.ingest.reconcileSession(sessionId)
                    fixture.lifecycle.sealAudio(sessionId, 1, 1, 3_200, 1, 0)
                }
                verify { fixture.lifecycle.complete(sessionId, 1) }
                sink.events.last() shouldBe TranscriptionStreamEvent.Completed(sessionId)
            }

            // codex astra #9. 봉인 전 대조는 LIST·HEAD 가 각각 15초라 상한이 없어 web 의 stop 대기(25초)를 넘겼다
            it("봉인 전 S3 대조가 느리면 상한만 기다리고 행으로 봉인한 뒤 완료한다") {
                val fixture = fixture(flushBytes = 1_000_000, reconcileBeforeAttach = Duration.ofMillis(200))
                val listed = CountDownLatch(1)
                val calls = java.util.concurrent.atomic.AtomicInteger()
                every { fixture.ingest.reconcileSession(sessionId) } answers {
                    if (calls.incrementAndGet() > 1) listed.await(10, TimeUnit.SECONDS)
                }
                val sink = fixture.attach()
                fixture.frame(0)

                val startedAt = System.nanoTime()
                val warns = LogCapture(TranscriptionStreamHandler::class).use { logs ->
                    fixture.handler.stop(sessionId, "socket-1", finalChunkSeq = 0)
                    logs.lines("봉인 전 오디오 대조가 늦어 뒤로 미룹니다", Level.WARN)
                }
                val stopMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
                listed.countDown()

                stopMs shouldBeLessThan 3_000L
                warns.single().let { line ->
                    listOf("caller=stop", "noteId=$noteId", "sessionId=$sessionId", "elapsedMs=")
                        .forEach { key -> withClue(line) { line.contains(key) shouldBe true } }
                }
                verify { fixture.lifecycle.sealAudio(sessionId, 0, 0, 1_600, 1, 0) }
                sink.events.last() shouldBe TranscriptionStreamEvent.Completed(sessionId)
            }

            // 브라우저는 completed 를 받으면 들고 있던 것을 놓는다. 저장이 끝나기 전에 보내면 그 소리는 어디에도 없다
            it("받은 조각에 빈칸이 있으면 완료하지 않고 다시 붙으라고 하며, 다시 붙어 메운 뒤의 stop 은 완료한다") {
                val fixture = fixture()
                val first = fixture.attach()
                fixture.frame(0)
                fixture.frame(2)

                fixture.handler.stop(sessionId, "socket-1", finalChunkSeq = 2)

                first.all<TranscriptionStreamEvent.Completed>().size shouldBe 0
                first.all<TranscriptionStreamEvent.Reattach>().single().reason shouldBe "STORE_INCOMPLETE"
                first.closed shouldBe true
                verify(exactly = 0) { fixture.lifecycle.complete(any(), any()) }

                every { fixture.lifecycle.attach(userId, sessionId, any()) } returns
                    AttachedTranscriptionSession(sessionId, noteId, 2, 0, 0, 0)
                val second = fixture.attach("socket-2")
                fixture.frame(1, socketId = "socket-2")
                fixture.frame(2, socketId = "socket-2")
                fixture.handler.stop(sessionId, "socket-2", finalChunkSeq = 2)

                verify { fixture.lifecycle.complete(sessionId, 2) }
                second.events.last() shouldBe TranscriptionStreamEvent.Completed(sessionId)
            }

            it("S3 에 끝내 못 올리면 완료하지 않고 다시 붙으라고 한다") {
                val fixture = fixture(waits = periodsShortened.copy(flush = Duration.ofMillis(300)))
                every { fixture.ingest.put(noteId, sessionId, any(), any()) } returns false
                val sink = fixture.attach()
                fixture.frame(0)

                // p51final3s3 stop-s3-slow. 다시 붙어 이어 가는 길이라 아직 유실이 아니다. 재부착마다 ERROR 였다
                val (warns, errors) = LogCapture(DurableAudioWriter::class).use { logs ->
                    fixture.handler.stop(sessionId, "socket-1", finalChunkSeq = 0)
                    logs.lines("종료 전에 오디오를 다 올리지 못했습니다", Level.WARN) to
                        logs.lines("종료 전에 오디오를 다 올리지 못했습니다", Level.ERROR)
                }

                errors shouldBe emptyList()
                // 앞선 시험의 부착 스레드가 같은 로거에 늦게 찍기도 한다. 개수 대신 모두 에포크를 싣는지 본다
                withClue(warns) { (warns.isNotEmpty() && warns.all { it.contains("epoch=") }) shouldBe true }
                sink.all<TranscriptionStreamEvent.Completed>().size shouldBe 0
                sink.all<TranscriptionStreamEvent.Reattach>().single().reason shouldBe "STORE_INCOMPLETE"
                verify(exactly = 0) { fixture.lifecycle.complete(any(), any()) }
                verify(exactly = 0) { fixture.lifecycle.sealAudio(any(), any(), any(), any(), any(), any()) }
            }

            it("다른 부착이 주인이 된 뒤 옛 소켓에서 온 stop 은 세션을 끝내지 않고 밀려났다고 답한다") {
                val fixture = fixture()
                every { fixture.lifecycle.complete(sessionId, 1) } returns false
                val sink = fixture.attach()
                fixture.frame(0)

                fixture.handler.stop(sessionId, "socket-1", finalChunkSeq = 0)

                sink.all<TranscriptionStreamEvent.Completed>().size shouldBe 0
                sink.all<TranscriptionStreamEvent.Superseded>().size shouldBe 1
                sink.closed shouldBe true
            }

            it("앞 오브젝트를 올리는 사이에 stop 이 와도 버퍼에 남은 꼬리를 올린다") {
                val fixture = fixture(flushBytes = 1_000_000)
                every { fixture.connection.finish() } answers {
                    fixture.onProvider.captured(SonioxRealtimeTranscriptionEvent.Finished)
                }
                val uploading = CountDownLatch(1)
                val release = CountDownLatch(1)
                every { fixture.ingest.put(noteId, sessionId, any(), any()) } answers {
                    val pending = arg<SessionAudioBuffer.PendingObject>(3)
                    if (pending.firstChunkSeq == 0) {
                        uploading.countDown()
                        release.await(3, TimeUnit.SECONDS)
                    }
                    fixture.puts += pending
                    true
                }
                fixture.attach()
                fixture.frame(0)
                // 캡처가 뛰어 0번은 오브젝트로 나가고 1번은 버퍼에 남는다
                fixture.handler.receiveAudio(sessionId, "socket-1", 1, 16_000L, ByteArray(frameBytes))
                uploading.await(3, TimeUnit.SECONDS) shouldBe true

                val stopping = Thread.ofVirtual().start { fixture.handler.stop(sessionId, "socket-1", 1) }
                Thread.sleep(200)
                release.countDown()
                stopping.join(Duration.ofSeconds(15))

                fixture.puts.map { it.firstChunkSeq } shouldContainExactly listOf(0, 1)
            }

            it("업체가 끝내 답하지 않아도 세션은 완료한다") {
                val fixture = fixture(finalDrainTimeout = Duration.ofMillis(200))
                every { fixture.connection.finish() } just Runs
                val sink = fixture.attach()
                fixture.frame(0)

                fixture.handler.stop(sessionId, "socket-1", finalChunkSeq = 0)

                verify { fixture.lifecycle.complete(sessionId, 1) }
                sink.events.last() shouldBe TranscriptionStreamEvent.Completed(sessionId)
            }
        }

        describe("전사 갈래는") {
            it("업체 오류로 세션을 끝내지 않고 DEGRADED 를 알린 뒤 다시 붙으면 LIVE 로 돌아온다") {
                val fixture = fixture()
                val sink = fixture.attach()
                fixture.frame(0)
                verify(timeout = 1_000) { fixture.connection.sendAudio(any()) }
                // LIVE 는 다시 연 스트림이 처음 답했을 때다 (D-13)
                val second = mockk<SonioxRealtimeTranscriptionConnection>(relaxed = true) {
                    every { answeredAudioBytes() } returns frameBytes.toLong()
                }
                every { fixture.client.connect(any(), any(), capture(fixture.onProvider)) } returns second

                fixture.onProvider.captured(SonioxRealtimeTranscriptionEvent.Error("401", "bad key", "unauthenticated"))
                fixture.frame(1)

                eventually(Duration.ofSeconds(4)) { sink.all<TranscriptionStreamEvent.CaptureState>().size == 2 }
                sink.all<TranscriptionStreamEvent.CaptureState>().map { it.state } shouldContainExactly listOf(
                    TranscriptionStreamEvent.CaptureState.State.DEGRADED,
                    TranscriptionStreamEvent.CaptureState.State.LIVE,
                )
                verify(timeout = 1_000) { second.sendAudio(any()) }
                verify(exactly = 0) { fixture.lifecycle.interrupt(any(), any(), any()) }
            }

            // APP-743. 노트 토픽 발행은 업체 이벤트를 받는 스레드가 갈래 잠금을 쥔 채 부른다. Valkey 가 멎으면 명령 시한까지 붙들려 같은
            // 잠금을 쓰는 업체 전송이 밀린다
            it("노트 토픽 발행이 Valkey 에서 멎어도 업체 전송은 기다리지 않는다") {
                val valkeyBack = CountDownLatch(1)
                val publishing = CountDownLatch(1)
                val relay = mockk<NoteTopicRelay> {
                    every { publish(any(), any()) } answers {
                        publishing.countDown()
                        // 멎은 Valkey 처럼 명령 시한까지 붙들고 있다가 던진다
                        if (!valkeyBack.await(5, TimeUnit.SECONDS)) throw QueryTimeoutException("valkey stalled")
                    }
                }
                val listener = NoteTopicEventListener(relay, NoteTopicMessageMapper())
                val fixture = fixture(eventPublisher = { (it as? NoteTopicEvent)?.let(listener::publish) })
                fixture.attach()
                fixture.frame(0)
                verify(timeout = 1_000, exactly = 1) { fixture.connection.sendAudio(any()) }

                val callback = Thread.ofVirtual().start {
                    fixture.onProvider.captured(
                        SonioxRealtimeTranscriptionEvent.Tokens(
                            listOf(SonioxRealtimeTranscriptionEvent.Token("안녕", 0, 400, false, null, null)),
                        ),
                    )
                }
                try {
                    publishing.await(1, TimeUnit.SECONDS) shouldBe true
                    fixture.frame(1)

                    verify(timeout = 1_000, exactly = 2) { fixture.connection.sendAudio(any()) }
                } finally {
                    valkeyBack.countDown()
                    callback.join()
                }
            }

            it("업체에 붙지 못해도 소리는 저장되고 ACK 가 나간다") {
                val fixture = fixture()
                every { fixture.client.connect(any(), any(), any()) } throws
                    SonioxRealtimeTranscriptionException.Connection("down")
                val sink = fixture.attach()

                repeat(3) { fixture.frame(it) }

                eventually { sink.all<TranscriptionStreamEvent.Ack>().lastOrNull()?.throughChunkSeq == 2 }
                eventually { sink.all<TranscriptionStreamEvent.CaptureState>().isNotEmpty() }
                sink.all<TranscriptionStreamEvent.CaptureState>().first().state shouldBe
                    TranscriptionStreamEvent.CaptureState.State.DEGRADED
                verify(exactly = 0) { fixture.lifecycle.interrupt(any(), any(), any()) }
            }

            it("보낸 소리에 업체가 아무 답도 안 하면 다시 연다") {
                val fixture = fixture(responseTimeout = Duration.ofMillis(100))
                every { fixture.connection.unansweredAudioBytes() } returns 32_000
                fixture.attach()

                repeat(3) { fixture.frame(it) }

                verify(timeout = 3_000, atLeast = 2) { fixture.client.connect(any(), any(), any()) }
            }

            it("스트림 원점은 벽시계가 아니라 그 스트림에 처음 보낸 조각의 캡처 위치다") {
                val fixture = fixture(
                    attached = AttachedTranscriptionSession(sessionId, noteId, 2, 60_000, 9, 0),
                )
                val sink = fixture.attach()

                fixture.frame(10)
                verify(timeout = 1_000) { fixture.connection.sendAudio(any()) }
                fixture.onProvider.captured(
                    SonioxRealtimeTranscriptionEvent.Tokens(
                        listOf(
                            SonioxRealtimeTranscriptionEvent.Token("안녕", 0, 400, true, null, null),
                            SonioxRealtimeTranscriptionEvent.Token("<end>", 400, 400, true, null, null),
                        ),
                    ),
                )

                val final = sink.all<TranscriptionStreamEvent.Final>().single()
                final.startedAtMs shouldBe 61_000
                final.endedAtMs shouldBe 61_400
            }

            it("먼저 저장된 발화가 전부 덮은 발화는 final 로 내지 않고 다시 저장하지도 않는다") {
                val fixture = fixture()
                every { fixture.persistence(any()) } returns null
                val sink = fixture.attach()
                fixture.frame(0)
                verify(timeout = 1_000) { fixture.connection.sendAudio(any()) }

                fixture.onProvider.captured(
                    SonioxRealtimeTranscriptionEvent.Tokens(
                        listOf(
                            SonioxRealtimeTranscriptionEvent.Token("안녕", 0, 400, true, null, null),
                            SonioxRealtimeTranscriptionEvent.Token("<end>", 400, 400, true, null, null),
                        ),
                    ),
                )
                fixture.handler.renewLeases()

                sink.all<TranscriptionStreamEvent.Final>().size shouldBe 0
                verify(exactly = 1) { fixture.persistence(any()) }
            }

            it("발화 저장이 DB 장애로 실패하면 줄에 두었다가 다음 갱신 때 저장하고 내보낸다") {
                val fixture = fixture()
                var down = true
                every { fixture.persistence(any()) } answers {
                    if (down) throw CannotCreateTransactionException("db down")
                    val command = firstArg<PersistTranscriptSegmentCommand>()
                    TranscriptSegmentResult("0HZX2K7M9Q4A1", command.sessionId, 1, command.utterance.text, 0, 400)
                }
                val sink = fixture.attach()
                fixture.frame(0)
                verify(timeout = 1_000) { fixture.connection.sendAudio(any()) }
                fixture.onProvider.captured(
                    SonioxRealtimeTranscriptionEvent.Tokens(
                        listOf(
                            SonioxRealtimeTranscriptionEvent.Token("안녕", 0, 400, true, null, null),
                            SonioxRealtimeTranscriptionEvent.Token("<end>", 400, 400, true, null, null),
                        ),
                    ),
                )
                sink.all<TranscriptionStreamEvent.Final>().size shouldBe 0

                down = false
                fixture.handler.renewLeases()

                eventually { sink.all<TranscriptionStreamEvent.Final>().isNotEmpty() }
                sink.all<TranscriptionStreamEvent.Final>().single().text shouldBe "안녕"
                verify(exactly = 0) { fixture.lifecycle.interrupt(any(), any(), any()) }
            }
        }

        describe("밀린 저장은") {
            // codex astra #6. 리스 스레드 하나가 발화 저장을 먼저 기다려, 노트 잠금에 걸린 회의 하나가 모든 부착의 리스를
            // 식혔다
            it("저장이 막혀도 리스는 제때 밀고, 앞 저장이 도는 동안은 다시 저장하지 않는다") {
                val fixture = fixture()
                var down = true
                val entered = CountDownLatch(1)
                val gate = CountDownLatch(1)
                every { fixture.persistence(any()) } answers {
                    if (down) throw CannotCreateTransactionException("db down")
                    entered.countDown()
                    gate.await(5, TimeUnit.SECONDS)
                    val command = firstArg<PersistTranscriptSegmentCommand>()
                    TranscriptSegmentResult("0HZX2K7M9Q4A1", command.sessionId, 1, command.utterance.text, 0, 400)
                }
                fixture.attach()
                fixture.frame(0)
                verify(timeout = 1_000) { fixture.connection.sendAudio(any()) }
                fixture.onProvider.captured(
                    SonioxRealtimeTranscriptionEvent.Tokens(
                        listOf(
                            SonioxRealtimeTranscriptionEvent.Token("안녕", 0, 400, true, null, null),
                            SonioxRealtimeTranscriptionEvent.Token("<end>", 400, 400, true, null, null),
                        ),
                    ),
                )
                down = false

                try {
                    Thread.ofVirtual().start { fixture.handler.renewLeases() }.join(Duration.ofSeconds(1)) shouldBe true
                    entered.await(5, TimeUnit.SECONDS) shouldBe true
                    Thread.ofVirtual().start { fixture.handler.renewLeases() }.join(Duration.ofSeconds(1)) shouldBe true

                    verify(exactly = 2) { fixture.lifecycle.renewLease(sessionId, 1) }
                    verify(exactly = 2) { fixture.persistence(any()) }
                } finally {
                    gate.countDown()
                }
            }

            // codex astra #4. 떼어진 부착의 줄은 아무도 다시 안 봐서 DB 가 돌아와도 발화가 영영 안 남았다
            it("DB 장애 중 끊긴 부착의 발화를 DB 가 돌아오면 리스 주기가 저장한다") {
                val fixture = fixture()
                var down = true
                val saved = java.util.concurrent.atomic.AtomicInteger()
                every { fixture.persistence(any()) } answers {
                    if (down) throw CannotCreateTransactionException("db down")
                    saved.incrementAndGet()
                    val command = firstArg<PersistTranscriptSegmentCommand>()
                    TranscriptSegmentResult("0HZX2K7M9Q4A1", command.sessionId, 1, command.utterance.text, 0, 400)
                }
                fixture.attach()
                fixture.frame(0)
                verify(timeout = 1_000) { fixture.connection.sendAudio(any()) }
                fixture.onProvider.captured(
                    SonioxRealtimeTranscriptionEvent.Tokens(
                        listOf(
                            SonioxRealtimeTranscriptionEvent.Token("안녕", 0, 400, true, null, null),
                            SonioxRealtimeTranscriptionEvent.Token("<end>", 400, 400, true, null, null),
                        ),
                    ),
                )
                LogCapture(TranscriptionStreamHandler::class).use { logs ->
                    fixture.handler.detach(sessionId, "socket-1")
                    // 고아 줄에 넣은 **뒤에** 찍는 줄이다. 「전사 부착 끝」은 넣기 전이라 리스 주기가 빈 줄을 볼 수 있다
                    eventually(Duration.ofSeconds(5)) { logs.lines("못 쓴 발화를 남기고 전사 부착이 끝납니다").isNotEmpty() }
                }

                down = false
                fixture.handler.renewLeases()

                eventually { saved.get() == 1 }
                fixture.handler.renewLeases()
                Thread.sleep(200)
                saved.get() shouldBe 1
            }
        }

        describe("끝난 부착이 뒤늦게 낸 발화는") {
            // codex astra 2차 #2. 부착 끝(ended)이 밀린 발화를 센 뒤에 업체 갈래의 finally 가 마지막 발화를 냈고, 그 저장이 실패하면
            // 발화는 맵에서도 고아 줄에서도 빠진 부착에만 남아 DB 가 돌아와도 아무도 다시 안 썼다
            it("저장에 실패하면 고아 줄에 들어가 DB 가 돌아오면 리스 주기가 저장한다") {
                val fixture = fixture()
                val sending = CountDownLatch(1)
                val release = CountDownLatch(1)
                var sends = 0
                every { fixture.connection.sendAudio(any()) } answers {
                    if (++sends == 2) {
                        sending.countDown()
                        // 인터럽트에도 안 깨는 전송이다. 업체 소켓 쓰기는 인터럽트로 풀리지 않는다
                        while (true) {
                            try {
                                if (release.await(5, TimeUnit.SECONDS)) break
                            } catch (_: InterruptedException) {
                            }
                        }
                    }
                }
                var down = true
                val calls = java.util.concurrent.atomic.AtomicInteger()
                every { fixture.persistence(any()) } answers {
                    calls.incrementAndGet()
                    if (down) throw CannotCreateTransactionException("db down")
                    val command = firstArg<PersistTranscriptSegmentCommand>()
                    TranscriptSegmentResult("0HZX2K7M9Q4A1", command.sessionId, 1, command.utterance.text, 0, 400)
                }
                fixture.attach()
                fixture.frame(0)
                verify(timeout = 1_000) { fixture.connection.sendAudio(any()) }
                // <end> 가 없다 — 갈래가 스트림을 버릴 때(finally) 이 발화를 낸다
                fixture.onProvider.captured(
                    SonioxRealtimeTranscriptionEvent.Tokens(
                        listOf(SonioxRealtimeTranscriptionEvent.Token("안녕", 0, 400, true, null, null)),
                    ),
                )
                fixture.frame(1)
                sending.await(2, TimeUnit.SECONDS) shouldBe true

                fixture.handler.clientProtocolError(sessionId, "socket-1")
                release.countDown()
                // 저장 실패(calls 1)는 고아 줄에 넣기 전이다. 업체 소켓 닫기는 같은 갈래가 그 뒤에 한다
                verify(timeout = 5_000) { fixture.connection.close() }
                calls.get() shouldBe 1

                down = false
                fixture.handler.renewLeases()

                eventually { calls.get() == 2 }
            }
        }

        describe("부착의 수명은") {
            // D-10. stop 은 최대 20초다. 그동안 리스가 식으면 남이 회의를 끝내고 마지막 발화가 거절된다
            it("stop 이 업체 응답을 기다리는 동안에도 리스를 민다") {
                val fixture = fixture(flushBytes = 1_000_000)
                val finishing = CountDownLatch(1)
                val release = CountDownLatch(1)
                every { fixture.connection.finish() } answers {
                    finishing.countDown()
                    release.await(5, TimeUnit.SECONDS)
                    fixture.onProvider.captured(SonioxRealtimeTranscriptionEvent.Finished)
                }
                val sink = fixture.attach()
                fixture.frame(0)

                val stopping = Thread.ofVirtual().start { fixture.handler.stop(sessionId, "socket-1", 0) }
                finishing.await(5, TimeUnit.SECONDS) shouldBe true
                fixture.handler.renewLeases()
                release.countDown()
                stopping.join(Duration.ofSeconds(10))

                verify { fixture.lifecycle.renewLease(sessionId, 1) }
                sink.events.last() shouldBe TranscriptionStreamEvent.Completed(sessionId)
                fixture.handler.renewLeases()
                verify(exactly = 1) { fixture.lifecycle.renewLease(sessionId, 1) }
            }

            it("부착 줄에 브라우저가 알린 재부착 사정과 이 서버의 태스크를 싣는다") {
                val fixture = fixture()

                val lines = LogCapture(TranscriptionStreamHandler::class).use { logs ->
                    fixture.attach(
                        clientInstanceId = "tab-1",
                        resendFromSeq = 3,
                        report = ReconnectReport(ReconnectReason.SOCKET_CLOSED, 1_200, 7),
                    )
                    logs.lines("전사 부착")
                }

                lines.single().let { line ->
                    listOf(
                        "noteId=$noteId",
                        "sessionId=$sessionId",
                        "epoch=1",
                        "clientInstanceId=tab-1",
                        "durableThroughSeq=2",
                        "resendFromSeq=3",
                        "reason=socket_closed",
                        "disconnectedMs=1200",
                        "pendingChunks=7",
                        "taskId=task-1",
                    ).forEach { key -> withClue(line) { line.contains(key) shouldBe true } }
                }
            }

            it("부착이 끝나면 까닭과 붙어 있던 시간, 마지막 ACK 를 남긴다") {
                val fixture = fixture()
                fixture.attach()
                fixture.frame(0)
                eventually { fixture.puts.size == 1 }

                val lines = LogCapture(TranscriptionStreamHandler::class).use { logs ->
                    fixture.handler.detach(sessionId, "socket-1")
                    eventually { logs.lines("전사 부착 끝").isNotEmpty() }
                    logs.lines("전사 부착 끝")
                }

                lines.single().let { line ->
                    listOf("sessionId=$sessionId", "epoch=1", "cause=detach", "heldMs=", "lastAckSeq=0")
                        .forEach { key -> withClue(line) { line.contains(key) shouldBe true } }
                }
            }

            it("밀려나거나 stop 으로 끝나도 까닭을 가른다") {
                val fixture = fixture()
                val lines = LogCapture(TranscriptionStreamHandler::class).use { logs ->
                    fixture.attach()
                    every { fixture.lifecycle.attach(userId, sessionId, any()) } returns
                        AttachedTranscriptionSession(sessionId, noteId, 2, 0, -1, null)
                    fixture.attach("socket-2")
                    fixture.handler.stop(sessionId, "socket-2", -1)
                    // 밀려난 부착은 업체를 마무리한 뒤에 끝난다 (D-11)
                    eventually(Duration.ofSeconds(5)) { logs.lines("전사 부착 끝").size == 2 }
                    logs.lines("전사 부착 끝")
                }

                lines.map { Regex("cause=([a-z_]+)").find(it)?.groupValues?.get(1) } shouldContainExactlyInAnyOrder
                    listOf("superseded", "stop")
            }

            // D-17. 줄에 남은 발화는 지금까지 로그 없이 사라졌다. 이제 리스 주기가 계속 다시 써서 아직 유실이 아니다
            it("DB 에 못 쓴 발화를 남기고 부착이 끝나면 WARN 으로 개수를 남긴다") {
                val fixture = fixture()
                every { fixture.persistence(any()) } throws CannotCreateTransactionException("db down")
                fixture.attach()
                fixture.frame(0)
                verify(timeout = 1_000) { fixture.connection.sendAudio(any()) }
                fixture.onProvider.captured(
                    SonioxRealtimeTranscriptionEvent.Tokens(
                        listOf(
                            SonioxRealtimeTranscriptionEvent.Token("안녕", 0, 400, true, null, null),
                            SonioxRealtimeTranscriptionEvent.Token("<end>", 400, 400, true, null, null),
                        ),
                    ),
                )

                val lines = LogCapture(TranscriptionStreamHandler::class).use { logs ->
                    fixture.handler.detach(sessionId, "socket-1")
                    eventually { logs.lines("못 쓴 발화를 남기고 전사 부착이 끝납니다", Level.WARN).isNotEmpty() }
                    logs.lines("못 쓴 발화를 남기고 전사 부착이 끝납니다", Level.WARN)
                }

                lines.single().let { line ->
                    listOf("sessionId=$sessionId", "epoch=1", "pendingUtterances=1", "cause=detach")
                        .forEach { key -> withClue(line) { line.contains(key) shouldBe true } }
                }
            }
        }

        // Q8 lab 20260926T094944Z. 와이파이 먹통이면 소켓이 하트비트로 끊길 때까지 부착이 남아 리스를 42초 더 밀었다
        describe("리스는 들어온 조각으로 민다") {
            class LeaseProbe(val fixture: Fixture, val clock: MutableClock) {
                @Volatile
                var leaseUntil: Instant = Instant.MIN

                fun tick(seconds: Long) {
                    clock.now = clock.now.plusSeconds(seconds)
                    fixture.handler.renewLeases()
                }

                /** D-10 의 「녹음 중」에서 리스 절반. 식었으면 남이 회의를 끝낼 수 있다. */
                fun meetingEndAllowed() = clock.instant().isAfter(leaseUntil)
            }

            fun leaseProbe(): LeaseProbe {
                val clock = MutableClock()
                val fixture = fixture(flushBytes = 1_000_000, clock = clock)
                return LeaseProbe(fixture, clock).also { probe ->
                    every { fixture.lifecycle.renewLease(sessionId, 1) } answers {
                        probe.leaseUntil = clock.instant().plusSeconds(15)
                        LeaseState.HELD
                    }
                }
            }

            it("조각이 5초 넘게 안 오면 더 안 밀어 15초 뒤 회의를 끝낼 수 있다") {
                val probe = leaseProbe()
                val sink = probe.fixture.attach()
                probe.fixture.frame(0)

                probe.tick(0)
                probe.tick(4)
                probe.tick(6)
                probe.tick(5)
                probe.meetingEndAllowed() shouldBe false
                probe.tick(5)

                verify(exactly = 2) { probe.fixture.lifecycle.renewLease(sessionId, 1) }
                probe.meetingEndAllowed() shouldBe true
                // 떼지는 않는다. 떼는 건 하트비트·detach 의 몫이다
                sink.closed shouldBe false
            }

            it("조각이 다시 오면 다시 민다") {
                val probe = leaseProbe()
                probe.fixture.attach()
                probe.fixture.frame(0)
                probe.tick(10)
                verify(exactly = 0) { probe.fixture.lifecycle.renewLease(sessionId, 1) }

                probe.fixture.frame(1)
                probe.tick(1)

                // 다시 온 첫 조각이 한 번(주인 확인), 리스 주기가 한 번
                verify(timeout = 1_000, exactly = 2) { probe.fixture.lifecycle.renewLease(sessionId, 1) }
                probe.meetingEndAllowed() shouldBe false
            }

            // D-10. stop 은 조각 없이 최대 20초 돈다. 그동안 식으면 마지막 발화가 거절된다
            it("stop 이 도는 동안은 조각이 없어도 민다") {
                val probe = leaseProbe()
                val finishing = CountDownLatch(1)
                val release = CountDownLatch(1)
                every { probe.fixture.connection.finish() } answers {
                    finishing.countDown()
                    release.await(5, TimeUnit.SECONDS)
                    probe.fixture.onProvider.captured(SonioxRealtimeTranscriptionEvent.Finished)
                }
                probe.fixture.attach()
                probe.fixture.frame(0)

                val stopping = Thread.ofVirtual().start { probe.fixture.handler.stop(sessionId, "socket-1", 0) }
                finishing.await(5, TimeUnit.SECONDS) shouldBe true
                probe.tick(30)
                release.countDown()
                stopping.join(Duration.ofSeconds(10))

                verify(exactly = 1) { probe.fixture.lifecycle.renewLease(sessionId, 1) }
                probe.meetingEndAllowed() shouldBe false
            }

            it("멈출 때와 다시 밀 때 한 줄씩만 남긴다") {
                val probe = leaseProbe()
                probe.fixture.attach()
                probe.fixture.frame(0)

                val lines = LogCapture(TranscriptionStreamHandler::class).use { logs ->
                    probe.tick(10)
                    probe.tick(5)
                    probe.fixture.frame(1)
                    probe.fixture.frame(2)
                    probe.tick(1)
                    probe.tick(1)
                    logs.lines("전사 리스 연장 멈춤") to logs.lines("전사 리스 연장 재개")
                }

                listOf("sessionId=$sessionId", "epoch=1", "lastChunkAgeMs=10000")
                    .forEach { key -> withClue(lines) { lines.first.single().contains(key) shouldBe true } }
                listOf("sessionId=$sessionId", "epoch=1", "lastChunkAgeMs=1000")
                    .forEach { key -> withClue(lines) { lines.second.single().contains(key) shouldBe true } }
            }
        }

        // docker p51final2 drop-final2. 조용한 망 끊김 동안 회의가 끝났고, 망이 풀리자 밀린 조각이 업체로 가 발화 9건이
        // 「종료된 세션에 온 발화를 버립니다」 ERROR 로 버려졌다
        describe("쉬던 부착에 조각이 다시 오면") {
            class Idle(val fixture: Fixture, val sink: RecordingSink)

            fun idleAttachment(): Idle {
                val clock = MutableClock()
                val fixture = fixture(clock = clock)
                val sink = fixture.attach()
                fixture.frame(0)
                verify(timeout = 1_000, exactly = 1) { fixture.connection.sendAudio(any()) }
                clock.now = clock.now.plusSeconds(10)
                return Idle(fixture, sink)
            }

            fun Fixture.marked(seq: Int) =
                handler.receiveAudio(sessionId, "socket-1", seq, seq * 1_600L, ByteArray(frameBytes) { seq.toByte() })

            it("세션이 회의 종료로 닫혔으면 업체로 안 보내고 MEETING_ENDED 로 알린 뒤 끊는다") {
                val idle = idleAttachment()
                val fixture = idle.fixture
                every { fixture.lifecycle.renewLease(sessionId, 1) } returns LeaseState.CLOSED
                every { fixture.lifecycle.closedReason(sessionId) } returns TranscriptionSessionEndReason.MEETING_ENDED

                val lines = LogCapture(TranscriptionStreamHandler::class).use { logs ->
                    fixture.frame(1)
                    fixture.frame(2)
                    eventually { idle.sink.closed }
                    logs.lines("쉬던 전사 부착이 닫힌 세션을 알고 끊습니다", Level.INFO)
                }

                Thread.sleep(200)
                verify(exactly = 1) { fixture.connection.sendAudio(any()) }
                idle.sink.all<TranscriptionStreamEvent.Completed>() shouldBe emptyList()
                idle.sink.all<TranscriptionStreamEvent.Error>().single().reason shouldBe
                    TranscriptionStreamEvent.Reason.MEETING_ENDED
                listOf("sessionId=$sessionId", "epoch=1", "sessionStatus=CLOSED", "idleMs=10000")
                    .forEach { key -> withClue(lines) { lines.single().contains(key) shouldBe true } }
            }

            // p51final3 meeting-end-while-cut-drop. 다 저장했는데 「다 저장하지 못했습니다」 ERROR 가 #alert 로 갔다
            it("닫힌 세션을 알고 끊을 때 받은 것을 다 저장했으면 ERROR 없이 INFO 한 줄만 남긴다") {
                val idle = idleAttachment()
                val fixture = idle.fixture
                every { fixture.lifecycle.renewLease(sessionId, 1) } returns LeaseState.CLOSED
                every { fixture.lifecycle.closedReason(sessionId) } returns TranscriptionSessionEndReason.MEETING_ENDED

                val (infos, errors) = LogCapture(TranscriptionStreamHandler::class).use { logs ->
                    fixture.frame(1)
                    fixture.frame(2)
                    eventually { idle.sink.closed }
                    logs.lines("쉬던 전사 부착이 닫힌 세션을 알고 끊습니다", Level.INFO) to
                        logs.lines("세션이 닫혔는데 받은 소리를 다 저장하지 못했습니다", Level.ERROR)
                }

                infos.size shouldBe 1
                errors shouldBe emptyList()
                idle.sink.all<TranscriptionStreamEvent.Error>().single().reason shouldBe
                    TranscriptionStreamEvent.Reason.MEETING_ENDED
            }

            // CI #263: 확인 스레드가 쉬다 온 조각이 S3 줄에 서기 전에 접어 ackedThroughSeq=0 으로 거짓 ERROR 를 냈다.
            // 쉬다 온 뒤 조각은 닫힌 세션 몫이다. 빈칸이 있어 못 올린 것도 유실로 세지 않는다
            it("쉬다 온 뒤 받은 조각은 저장 여부를 따지지 않는다") {
                val idle = idleAttachment()
                val fixture = idle.fixture
                every { fixture.lifecycle.renewLease(sessionId, 1) } returns LeaseState.CLOSED

                val errors = LogCapture(TranscriptionStreamHandler::class).use { logs ->
                    fixture.frame(2)
                    eventually { idle.sink.closed }
                    logs.lines("세션이 닫혔는데 받은 소리를 다 저장하지 못했습니다", Level.ERROR)
                }

                errors shouldBe emptyList()
            }

            it("쉬기 전에 받은 것을 덜 저장했으면 ERROR 한 줄을 남긴다") {
                val clock = MutableClock()
                val fixture = fixture(clock = clock)
                val sink = fixture.attach()
                fixture.frame(0)
                fixture.frame(2)
                verify(timeout = 1_000, exactly = 2) { fixture.connection.sendAudio(any()) }
                clock.now = clock.now.plusSeconds(10)
                every { fixture.lifecycle.renewLease(sessionId, 1) } returns LeaseState.CLOSED

                val errors = LogCapture(TranscriptionStreamHandler::class).use { logs ->
                    fixture.frame(3)
                    eventually { sink.closed }
                    logs.lines("세션이 닫혔는데 받은 소리를 다 저장하지 못했습니다", Level.ERROR)
                }

                errors.size shouldBe 1
                withClue(errors) { errors.single().contains("ackedThroughSeq=0") shouldBe true }
            }

            it("세션이 여전히 내 것이면 그대로 업체로 보낸다") {
                val idle = idleAttachment()

                idle.fixture.frame(1)
                idle.fixture.frame(2)

                verify(timeout = 1_000, exactly = 3) { idle.fixture.connection.sendAudio(any()) }
                verify(exactly = 1) { idle.fixture.lifecycle.renewLease(sessionId, 1) }
                idle.sink.closed shouldBe false
            }

            it("확인하는 동안 온 조각은 들고 있다가 받은 순서대로 보낸다") {
                val fixture = idleAttachment().fixture
                val checking = CountDownLatch(1)
                val release = CountDownLatch(1)
                every { fixture.lifecycle.renewLease(sessionId, 1) } answers {
                    checking.countDown()
                    release.await(5, TimeUnit.SECONDS)
                    LeaseState.HELD
                }
                val sent = CopyOnWriteArrayList<Int>()
                every { fixture.connection.sendAudio(any()) } answers { sent += firstArg<ByteArray>()[0].toInt() }

                (1..4).forEach { fixture.marked(it) }
                checking.await(3, TimeUnit.SECONDS) shouldBe true
                Thread.sleep(200)
                sent shouldBe emptyList()
                release.countDown()

                eventually { sent.size == 4 }
                sent shouldContainExactly listOf(1, 2, 3, 4)
            }
        }

        // Q10 lab 20260926T100707Z. 망 전환 뒤 옛 갈래가 finish 로 마무리한 소리를 새 갈래가 다시 받아 적어 같은 말이
        // 두 번 저장됐다
        describe("같은 서버에 다시 붙으면") {
            class Streams(val fixture: Fixture) {
                val old = fixture.connection
                val new = mockk<SonioxRealtimeTranscriptionConnection>(relaxed = true)
                val callbacks = CopyOnWriteArrayList<(SonioxRealtimeTranscriptionEvent) -> Unit>()

                init {
                    every { fixture.client.connect(any(), any(), any()) } answers {
                        callbacks += thirdArg<(SonioxRealtimeTranscriptionEvent) -> Unit>()
                        if (callbacks.size == 1) old else new
                    }
                    every { new.finish() } answers { callbacks[1](SonioxRealtimeTranscriptionEvent.Finished) }
                }

                fun reattach(): RecordingSink {
                    every { fixture.lifecycle.attach(userId, sessionId, any()) } returns
                        AttachedTranscriptionSession(sessionId, noteId, 2, 0, -1, 0)
                    return fixture.attach("socket-2")
                }
            }

            it("옛 갈래가 이미 업체에 보낸 번호는 새 갈래로 안 보내고 S3 에만 쓰며 NOT_SENT 로 남기지 않는다") {
                val fixture = fixture()
                val streams = Streams(fixture)
                every { streams.old.finish() } answers
                    { streams.callbacks[0](SonioxRealtimeTranscriptionEvent.Finished) }
                fixture.attach()
                (0..4).forEach { fixture.frame(it) }
                verify(timeout = 1_000, exactly = 5) { streams.old.sendAudio(any()) }
                // 보낸 번호는 sendAudio 가 돌아온 뒤에 적힌다
                Thread.sleep(50)

                streams.reattach()
                // 브라우저는 ACK 못 받은 것을 다시 보낸다. 가장 새 것이 먼저, 밀린 것이 뒤에
                listOf(3, 4, 5, 6, 0, 1, 2).forEach { fixture.frame(it, "socket-2") }
                fixture.handler.renewLeases()

                verify(timeout = 1_000, exactly = 2) { streams.new.sendAudio(any()) }
                Thread.sleep(200)
                verify(exactly = 2) { streams.new.sendAudio(any()) }
                fixture.puts.map { it.firstChunkSeq }.filter { it <= 4 } shouldContainAll listOf(0, 1, 2, 3, 4)
                fixture.gaps.filter { it.kind == TranscriptGap.Kind.NOT_SENT } shouldBe emptyList()
            }

            // 새 부착을 만든 뒤에도 옛 갈래는 finish 로 줄에 남은 것을 마저 보낸다
            it("새 부착이 붙은 뒤 옛 갈래가 마저 보낸 번호도 새 갈래로 안 보낸다") {
                val fixture = fixture()
                val streams = Streams(fixture)
                val sending = CountDownLatch(1)
                val release = CountDownLatch(1)
                var sent = 0
                every { streams.old.sendAudio(any()) } answers {
                    if (++sent == 5) {
                        sending.countDown()
                        release.await(5, TimeUnit.SECONDS)
                    }
                }
                every { streams.old.finish() } answers
                    { streams.callbacks[0](SonioxRealtimeTranscriptionEvent.Finished) }
                fixture.attach()
                (0..4).forEach { fixture.frame(it) }
                sending.await(3, TimeUnit.SECONDS) shouldBe true

                streams.reattach()
                release.countDown()
                // finish 는 줄을 비운 뒤라 4 가 적힌 뒤다
                verify(timeout = 3_000) { streams.old.finish() }
                listOf(3, 4, 5, 6).forEach { fixture.frame(it, "socket-2") }
                fixture.handler.renewLeases()

                verify(timeout = 1_000, exactly = 2) { streams.new.sendAudio(any()) }
                Thread.sleep(200)
                verify(exactly = 2) { streams.new.sendAudio(any()) }
                fixture.gaps.filter { it.kind == TranscriptGap.Kind.NOT_SENT } shouldBe emptyList()
            }

            it("옛 갈래의 finish 가 시간 초과면 그 구간은 UNANSWERED 로 남는다") {
                val fixture = fixture(finalDrainTimeout = Duration.ofMillis(200))
                val streams = Streams(fixture)
                every { streams.old.finish() } just Runs
                every { streams.old.sentAudioBytes() } returns 5L * frameBytes
                every { streams.old.answeredAudioBytes() } returns 0
                fixture.attach()
                (0..4).forEach { fixture.frame(it) }
                verify(timeout = 1_000, exactly = 5) { streams.old.sendAudio(any()) }
                // 보낸 번호는 sendAudio 가 돌아온 뒤에 적힌다
                Thread.sleep(50)

                streams.reattach()
                listOf(3, 4, 5).forEach { fixture.frame(it, "socket-2") }

                verify(timeout = 1_000, exactly = 1) { streams.new.sendAudio(any()) }
                Thread.sleep(200)
                verify(exactly = 1) { streams.new.sendAudio(any()) }
                eventually(Duration.ofSeconds(5)) { fixture.gaps.any { it.kind == TranscriptGap.Kind.UNANSWERED } }
                fixture.gaps.map { Triple(it.kind, it.startedAtMs, it.endedAtMs) } shouldContainExactly
                    listOf(Triple(TranscriptGap.Kind.UNANSWERED, 0L, 500L))
            }
        }

        // D-11. close() 는 걸친 문장을 버린다. 끊긴 부착도 업체의 마지막 답을 3초까지 기다린다
        describe("끊기거나 밀려난 부착의 업체 갈래는") {
            fun Fixture.finishAnswersAfter(delayMs: Long, text: String) {
                every { connection.finish() } answers {
                    Thread.ofVirtual().start {
                        Thread.sleep(delayMs)
                        onProvider.captured(
                            SonioxRealtimeTranscriptionEvent.Tokens(
                                listOf(
                                    SonioxRealtimeTranscriptionEvent.Token(text, 0, 400, true, null, null),
                                    SonioxRealtimeTranscriptionEvent.Token("<end>", 400, 400, true, null, null),
                                ),
                            ),
                        )
                        onProvider.captured(SonioxRealtimeTranscriptionEvent.Finished)
                    }
                }
            }

            it("detach 뒤 3초 안에 온 final 을 저장하고 부착 끝 줄에 마무리 시간을 싣는다") {
                val fixture = fixture()
                fixture.finishAnswersAfter(500, "마무리")
                fixture.attach()
                fixture.frame(0)
                verify(timeout = 1_000) { fixture.connection.sendAudio(any()) }

                val lines = LogCapture(TranscriptionStreamHandler::class).use { logs ->
                    fixture.handler.detach(sessionId, "socket-1")
                    eventually(Duration.ofSeconds(5)) { logs.lines("전사 부착 끝").isNotEmpty() }
                    logs.lines("전사 부착 끝")
                }

                verify { fixture.persistence(match { it.utterance.text == "마무리" }) }
                val finishMs = Regex("providerFinishMs=(\\d+)").find(lines.single())?.groupValues?.get(1)?.toLong()
                withClue(lines.single()) { (finishMs ?: -1) shouldBeInRange 400L..3_000L }
            }

            // 운영은 3초다. 업체 마무리 대기(finalDrainTimeout)를 그보다 길게 둬야 이 상한이 닫는 것을 본다
            it("업체가 finish 에 끝내 답하지 않으면 마무리 상한에 닫는다") {
                val fixture = fixture(
                    waits = periodsShortened.copy(providerFinish = Duration.ofMillis(300)),
                    finalDrainTimeout = Duration.ofSeconds(30),
                )
                every { fixture.connection.finish() } just Runs
                fixture.attach()
                fixture.frame(0)
                verify(timeout = 1_000) { fixture.connection.sendAudio(any()) }

                val startedAt = System.nanoTime()
                fixture.handler.detach(sessionId, "socket-1")

                verify(timeout = 1_000) { fixture.connection.finish() }
                verify(timeout = 3_000) { fixture.connection.close() }
                Duration.ofNanos(System.nanoTime() - startedAt).toMillis() shouldBeInRange 300L..1_300L
            }

            it("새 부착은 옛 부착의 finish 를 기다리지 않고 곧바로 시작한다") {
                val fixture = fixture()
                val first = fixture.attach("socket-1")
                fixture.frame(0)
                verify(timeout = 1_000) { fixture.connection.sendAudio(any()) }
                every { fixture.lifecycle.attach(userId, sessionId, any()) } returns
                    AttachedTranscriptionSession(sessionId, noteId, 2, 0, -1, null)

                val startedAt = System.nanoTime()
                val second = fixture.attach("socket-2")

                Duration.ofNanos(System.nanoTime() - startedAt).toMillis() shouldBeLessThan 500L
                second.events.first() shouldBe TranscriptionStreamEvent.Connected(sessionId, 2, -1)
                first.all<TranscriptionStreamEvent.Superseded>().size shouldBe 1
                first.closed shouldBe true
                verify(timeout = 1_000) { fixture.connection.finish() }
            }
        }

        // D-12. 드레인 중 조각을 버리면 flush + 지터 + 재부착이 3초를 넘는 만큼 글자가 빈다
        describe("드레인 중 받은 조각은") {
            it("S3 에는 안 올리고 옛 업체 갈래에만 넣는다") {
                // 발화 끝 기다림(APP-725)은 드레인 표시 전이라 여느 때처럼 올린다. 여기서 보는 것은 그 뒤 올리는 동안이다
                val fixture =
                    fixture(flushBytes = 1_000_000, waits = periodsShortened.copy(drainEndpoint = Duration.ZERO))
                val uploading = CountDownLatch(1)
                val release = CountDownLatch(1)
                every { fixture.ingest.put(noteId, sessionId, any(), any()) } answers {
                    uploading.countDown()
                    release.await(5, TimeUnit.SECONDS)
                    fixture.puts += arg<SessionAudioBuffer.PendingObject>(3)
                    true
                }
                val sink = fixture.attach()
                fixture.frame(0)
                verify(timeout = 1_000) { fixture.connection.sendAudio(any()) }

                val draining = Thread.ofVirtual().start { fixture.handler.drainAll(drainWithin) }
                uploading.await(3, TimeUnit.SECONDS) shouldBe true
                fixture.frame(1)
                fixture.frame(2)

                verify(timeout = 1_000, exactly = 3) { fixture.connection.sendAudio(any()) }
                release.countDown()
                draining.join(Duration.ofSeconds(10))
                fixture.puts.map { it.firstChunkSeq..it.lastChunkSeq } shouldContainExactly listOf(0..0)
                sink.all<TranscriptionStreamEvent.Ack>().map { it.throughChunkSeq } shouldContainExactly listOf(0)
            }
        }

        // D-15. 밀린 조각은 S3 에만 간다. 업체가 영영 못 들은 그 구간을 남긴다
        describe("전사 공백은") {
            it("다시 붙어 밀려 온 조각을 이미 전사된 곳 뒤부터 NOT_SENT 한 행으로 남긴다") {
                val fixture = fixture(
                    attached = AttachedTranscriptionSession(
                        sessionId,
                        noteId,
                        epoch = 2,
                        noteOffsetMs = 0,
                        durableThroughSeq = 4,
                        captureOriginSamples = 0,
                        transcribedThroughMs = 700,
                    ),
                )
                fixture.attach()

                val lines = LogCapture(TranscriptGapRecorder::class).use { logs ->
                    listOf(10, 5, 6, 11, 7, 8, 12, 9).forEach { fixture.frame(it) }
                    fixture.handler.renewLeases()
                    eventually { logs.lines("전사 공백 기록").isNotEmpty() }
                    logs.lines("전사 공백 기록")
                }

                fixture.gaps.map { Triple(it.kind, it.startedAtMs, it.endedAtMs) } shouldContainExactly
                    listOf(Triple(TranscriptGap.Kind.NOT_SENT, 700L, 1_000L))
                fixture.gaps.single().epoch shouldBe 2
                lines.single().let { line ->
                    listOf("sessionId=$sessionId", "epoch=2", "kind=not_sent", "fromMs=700", "toMs=1000")
                        .forEach { key -> withClue(line) { line.contains(key) shouldBe true } }
                }
            }

            // 49c7750d 회귀. 이 부착의 실시간 조각이 먼저 업체로 가면 그보다 앞 번호의 밀린 조각이 공백 없이 사라졌다
            it("이 부착의 실시간 조각이 업체로 간 뒤 온 밀린 조각도 NOT_SENT 로 남긴다") {
                val fixture = fixture(
                    attached = AttachedTranscriptionSession(sessionId, noteId, 2, 0, 4, 0, transcribedThroughMs = 700),
                )
                fixture.attach()
                fixture.frame(10)
                fixture.frame(11)
                // 갈래는 한 줄로 보낸다. 11 을 보냈으면 10 은 이미 보낸 것으로 적혔다
                verify(timeout = 1_000, exactly = 2) { fixture.connection.sendAudio(any()) }

                (5..9).forEach { fixture.frame(it) }
                fixture.handler.renewLeases()

                eventually { fixture.gaps.isNotEmpty() }
                fixture.gaps.map { Triple(it.kind, it.startedAtMs, it.endedAtMs) } shouldContainExactly
                    listOf(Triple(TranscriptGap.Kind.NOT_SENT, 700L, 1_000L))
                verify(exactly = 2) { fixture.connection.sendAudio(any()) }
            }

            it("부착이 끝날 때 아직 안 쓴 공백을 쓴다") {
                val fixture = fixture(attached = AttachedTranscriptionSession(sessionId, noteId, 2, 0, 4, 0))
                fixture.attach()
                listOf(10, 5, 6).forEach { fixture.frame(it) }

                fixture.handler.detach(sessionId, "socket-1")

                eventually(Duration.ofSeconds(5)) { fixture.gaps.isNotEmpty() }
                fixture.gaps.map { Triple(it.kind, it.startedAtMs, it.endedAtMs) } shouldContainExactly
                    listOf(Triple(TranscriptGap.Kind.NOT_SENT, 500L, 700L))
            }
        }

        describe("서버가 내려가면") {
            // codex astra 드레인 검토 P1. 브라우저가 소켓을 버린 채 0~3초를 기다리면 끊김이 3초를 넘어 글자가 빈다.
            // 흩는 것은 소켓이 살아 있는 서버 쪽에서 하고, 말은 곧바로 붙으라고 한다
            it("버퍼를 올리고 행을 남긴 뒤 곧바로 붙으라는 reattach 를 보내고 닫는다") {
                val fixture = fixture(flushBytes = 1_000_000)
                val sink = fixture.attach()
                fixture.frame(0)
                var rowsSavedBeforeReattach = false
                every { fixture.ingest.retryPendingRows() } answers {
                    if (fixture.puts.isNotEmpty() && sink.all<TranscriptionStreamEvent.Reattach>().isEmpty()) {
                        rowsSavedBeforeReattach = true
                    }
                }

                fixture.handler.drainAll(drainWithin)

                rowsSavedBeforeReattach shouldBe true
                val reattach = sink.all<TranscriptionStreamEvent.Reattach>().single()
                reattach.reason shouldBe "SERVER_DRAINING"
                reattach.delayMs shouldBe 0
                fixture.puts.single().firstChunkSeq shouldBe 0
                sink.closed shouldBe true
                verify(exactly = 0) { fixture.lifecycle.interrupt(any(), any(), any()) }
                verify(exactly = 0) { fixture.lifecycle.complete(any(), any()) }
            }

            // 끝난 부착의 줄은 이 인스턴스 메모리라 내려가면 다시 쓸 주기가 없다. 그때가 유실이다
            it("DB 에 못 쓴 발화가 남은 채 내려가면 ERROR 로 개수를 남긴다") {
                val fixture = fixture()
                every { fixture.persistence(any()) } throws CannotCreateTransactionException("db down")
                fixture.attach()
                fixture.frame(0)
                verify(timeout = 1_000) { fixture.connection.sendAudio(any()) }
                fixture.onProvider.captured(
                    SonioxRealtimeTranscriptionEvent.Tokens(
                        listOf(
                            SonioxRealtimeTranscriptionEvent.Token("안녕", 0, 400, true, null, null),
                            SonioxRealtimeTranscriptionEvent.Token("<end>", 400, 400, true, null, null),
                        ),
                    ),
                )

                val lines = LogCapture(TranscriptionStreamHandler::class).use { logs ->
                    fixture.handler.drainAll(drainWithin)
                    logs.lines("서버가 내려가 못 쓴 발화를 잃습니다", Level.ERROR)
                }

                lines.single().let { line ->
                    listOf("orphans=1", "pendingUtterances=1")
                        .forEach { key -> withClue(line) { line.contains(key) shouldBe true } }
                }
            }

            it("내려가는 중에 붙으면 곧바로 다시 붙으라고 한다") {
                val fixture = fixture()
                fixture.handler.drainAll(drainWithin)

                val sink = fixture.attach()

                // 아직 ALB 가 이 태스크로 보내는 동안이라 곧바로 두드리면 같은 곳으로 올 수 있다. 조금만 흩는다
                sink.all<TranscriptionStreamEvent.Reattach>().single().delayMs shouldBeInRange 0..500
                sink.closed shouldBe true
                verify(exactly = 0) { fixture.lifecycle.attach(any(), any(), any()) }
            }
        }

        // APP-725. 말 도중에 넘기면 옛 스트림이 반쪽 단어를 강제로 확정하고 새 스트림이 나머지 반쪽부터 듣는다.
        // 목 업체는 스스로 `<end>` 를 안 낸다 — 진짜 업체도 쉼 없는 말에는 안 낸다. 시험이 늦게 주거나 안 준다
        describe("드레인은 발화 끝에서 넘긴다") {
            val endpointTokens = SonioxRealtimeTranscriptionEvent.Tokens(
                listOf(
                    SonioxRealtimeTranscriptionEvent.Token("안녕", 0, 400, true, null, null),
                    SonioxRealtimeTranscriptionEvent.Token("<end>", 400, 400, true, null, null),
                ),
            )

            fun endpointWaits(cap: Duration) = periodsShortened.copy(drainSpread = Duration.ZERO, drainEndpoint = cap)

            fun elapsedMs(startedAt: Long) = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)

            it("`<end>` 가 오면 그때 reattach 를 보낸다") {
                val fixture = fixture(waits = endpointWaits(Duration.ofSeconds(5)))
                val sink = fixture.attach()
                fixture.frame(0)
                verify(timeout = 1_000) { fixture.connection.sendAudio(any()) }

                val startedAt = System.nanoTime()
                val draining = Thread.ofVirtual().start { fixture.handler.drainAll(drainWithin) }
                Thread.sleep(500)
                sink.all<TranscriptionStreamEvent.Reattach>() shouldBe emptyList()
                fixture.onProvider.captured(endpointTokens)

                eventually { sink.all<TranscriptionStreamEvent.Reattach>().isNotEmpty() }
                elapsedMs(startedAt) shouldBeInRange 500L..2_000L
                draining.join(Duration.ofSeconds(10)) shouldBe true
                sink.closed shouldBe true
            }

            it("`<end>` 가 안 오면 상한에서 넘기고 드레인은 그 넘김까지 기다린다") {
                // 상한이 S3·업체 마무리 합보다 길다. 드레인 시한이 상한을 안 세면 넘기기 전에 돌아온다
                val waits = endpointWaits(Duration.ofMillis(1_500))
                    .copy(flush = Duration.ofMillis(300), providerFinish = Duration.ofMillis(300))
                val fixture = fixture(waits = waits)
                val sink = fixture.attach()
                fixture.frame(0)
                verify(timeout = 1_000) { fixture.connection.sendAudio(any()) }

                val startedAt = System.nanoTime()
                fixture.handler.drainAll(drainWithin)

                elapsedMs(startedAt) shouldBeInRange 1_500L..3_500L
                sink.all<TranscriptionStreamEvent.Reattach>().single().reason shouldBe "SERVER_DRAINING"
                sink.closed shouldBe true
            }

            it("기다리는 동안 받은 소리는 S3 와 업체 둘 다에 간다") {
                val fixture = fixture(waits = endpointWaits(Duration.ofSeconds(5)))
                val toProvider = CopyOnWriteArrayList<Byte>()
                every { fixture.connection.sendAudio(any()) } answers { toProvider += firstArg<ByteArray>()[0] }
                fun send(seq: Int) = fixture.handler.receiveAudio(
                    sessionId,
                    "socket-1",
                    seq,
                    seq * 1_600L,
                    ByteArray(frameBytes) { seq.toByte() },
                )
                val sink = fixture.attach()
                send(0)
                eventually { toProvider.size == 1 }

                val draining = Thread.ofVirtual().start { fixture.handler.drainAll(drainWithin) }
                Thread.sleep(300)
                send(1)
                send(2)
                eventually { toProvider.size == 3 }
                fixture.onProvider.captured(endpointTokens)
                draining.join(Duration.ofSeconds(10)) shouldBe true

                toProvider shouldContainExactly listOf<Byte>(0, 1, 2)
                fixture.puts.flatMap { (it.firstChunkSeq..it.lastChunkSeq).toList() } shouldContainExactly
                    listOf(0, 1, 2)
                sink.all<TranscriptionStreamEvent.Ack>().last().throughChunkSeq shouldBe 2
                // 넘기기 전에 받은 것까지 저장됐다고 말해야 브라우저가 새 서버에 다시 안 보낸다
                val reattachAt = sink.events.indexOfFirst { it is TranscriptionStreamEvent.Reattach }
                sink.events.indexOfLast { it is TranscriptionStreamEvent.Ack } shouldBeInRange (0 until reattachAt)
            }

            it("기다리는 동안 업체가 낸 글자를 화면에 계속 보낸다") {
                val fixture = fixture(waits = endpointWaits(Duration.ofSeconds(5)))
                val sink = fixture.attach()
                fixture.frame(0)
                verify(timeout = 1_000) { fixture.connection.sendAudio(any()) }

                val draining = Thread.ofVirtual().start { fixture.handler.drainAll(drainWithin) }
                Thread.sleep(300)
                fixture.onProvider.captured(
                    SonioxRealtimeTranscriptionEvent.Tokens(
                        listOf(SonioxRealtimeTranscriptionEvent.Token("안녕", 0, 400, false, null, null)),
                    ),
                )

                sink.all<TranscriptionStreamEvent.Partial>().map { it.pendingText } shouldContain "안녕"
                fixture.onProvider.captured(endpointTokens)
                draining.join(Duration.ofSeconds(10)) shouldBe true
            }

            // codex APP-725 #1. 제어면 신호로 시작한 드레인이 `<end>` 를 기다리는 사이 SIGTERM 이 오면 컨텍스트 종료의 드레인이
            // 곧바로 돌아와, 넘기기 전에 S3·DB 가 닫혔다
            it("이미 도는 드레인이 있으면 두 번째 드레인은 그 넘김까지 기다린다") {
                val fixture = fixture(waits = endpointWaits(Duration.ofMillis(1_500)))
                val sink = fixture.attach()
                fixture.frame(0)
                verify(timeout = 1_000) { fixture.connection.sendAudio(any()) }
                Thread.ofVirtual().start { fixture.handler.drainAll(drainWithin) }
                Thread.sleep(200)

                fixture.handler.drainAll(drainWithin)

                sink.all<TranscriptionStreamEvent.Reattach>().size shouldBe 1
                sink.closed shouldBe true
            }

            it("부착마다 따로 기다려 한 부착의 `<end>` 가 다른 부착을 기다리지 않는다") {
                val otherSession = "0HZX2K7M9Q4AC"
                val fixture = fixture(waits = endpointWaits(Duration.ofSeconds(3)))
                val providers = CopyOnWriteArrayList<(SonioxRealtimeTranscriptionEvent) -> Unit>()
                every { fixture.client.connect(any(), any(), any()) } answers {
                    val onEvent = thirdArg<(SonioxRealtimeTranscriptionEvent) -> Unit>()
                    providers += onEvent
                    mockk<SonioxRealtimeTranscriptionConnection>(relaxed = true) {
                        every { finish() } answers { onEvent(SonioxRealtimeTranscriptionEvent.Finished) }
                    }
                }
                every { fixture.lifecycle.attach(userId, otherSession, any()) } returns
                    AttachedTranscriptionSession(otherSession, noteId, 1, 0, -1, null)
                every { fixture.lifecycle.fixCaptureOrigin(otherSession, any()) } answers { secondArg() }
                every { fixture.ingest.put(noteId, otherSession, any(), any()) } returns true
                val first = fixture.attach()
                fixture.frame(0)
                eventually { providers.size == 1 }
                val second = RecordingSink()
                fixture.handler.attach(userId, otherSession, null, null, "socket-2", second)
                fixture.handler.receiveAudio(otherSession, "socket-2", 0, 0, ByteArray(frameBytes))
                eventually { providers.size == 2 }

                val startedAt = System.nanoTime()
                val draining = Thread.ofVirtual().start { fixture.handler.drainAll(drainWithin) }
                Thread.sleep(300)
                providers[1](endpointTokens)

                eventually { second.all<TranscriptionStreamEvent.Reattach>().isNotEmpty() }
                elapsedMs(startedAt) shouldBeLessThan 1_500L
                first.all<TranscriptionStreamEvent.Reattach>() shouldBe emptyList()
                draining.join(Duration.ofSeconds(10)) shouldBe true
                first.all<TranscriptionStreamEvent.Reattach>().size shouldBe 1
                elapsedMs(startedAt) shouldBeLessThan 5_000L
            }
        }

        describe("드레인과 겹친 부착은") {
            // codex astra 2차 #10. 부착이 드레인 여부를 본 뒤 대조·DB 를 기다리는 사이 드레인이 목록을 뜨면, 그 부착은 목록에 없고
            // 뒤의 드레인은 한 번만 돌아 영영 옮겨지지 않았다
            it("드레인이 목록을 뜬 뒤 맵에 들어와도 다시 붙으라고 받는다") {
                val fixture = fixture()
                val entered = CountDownLatch(1)
                val release = CountDownLatch(1)
                val attached = AttachedTranscriptionSession(sessionId, noteId, 1, 0, -1, null)
                every { fixture.lifecycle.attach(userId, sessionId, any()) } answers {
                    entered.countDown()
                    release.await(5, TimeUnit.SECONDS)
                    attached
                }
                val sink = RecordingSink()
                val attaching = Thread.ofVirtual().start {
                    fixture.handler.attach(userId, sessionId, null, null, "socket-1", sink)
                }
                entered.await(2, TimeUnit.SECONDS) shouldBe true

                fixture.handler.drainAll(drainWithin)
                release.countDown()
                attaching.join()

                eventually { sink.closed }
                sink.all<TranscriptionStreamEvent.Reattach>().size shouldBe 1
            }
        }

        // APP-728. 드레인하는 옛 스트림과 새 부착의 스트림이 같은 소리를 함께 듣다가 옛 스트림이 발화 끝에서 자르고, 새 부착은 그
        // 자리 뒤부터 낸다. 두 서버는 세션 행으로만 이음매를 주고받는다
        describe("두 스트림 겹치기는") {
            val handoverWaits = periodsShortened.copy(
                drainSpread = Duration.ZERO,
                flush = Duration.ofMillis(300),
                providerFinish = Duration.ofMillis(500),
                handoverAttach = Duration.ofSeconds(2),
                handoverContext = Duration.ofMillis(300),
                handoverCap = Duration.ofSeconds(3),
            )

            fun tok(text: String, startMs: Long, endMs: Long, final: Boolean = true) =
                SonioxRealtimeTranscriptionEvent.Token(text, startMs, endMs, final, null, null)

            val end = tok("<end>", 0, 0)

            fun Fixture.tokens(vararg tokens: SonioxRealtimeTranscriptionEvent.Token) =
                onProvider.captured(SonioxRealtimeTranscriptionEvent.Tokens(tokens.toList()))

            fun Fixture.saved(): MutableList<String> {
                val texts = CopyOnWriteArrayList<String>()
                every { persistence(any()) } answers {
                    val command = firstArg<PersistTranscriptSegmentCommand>()
                    texts += command.utterance.text
                    TranscriptSegmentResult(
                        "0HZX2K7M9Q4A1",
                        command.sessionId,
                        texts.size.toLong(),
                        command.utterance.text,
                        command.utterance.startedAtMs,
                        command.utterance.endedAtMs,
                    )
                }
                return texts
            }

            fun Fixture.sendAll(seqs: IntRange) {
                seqs.forEach { frame(it) }
                verify(timeout = 1_000, exactly = seqs.last + 1) { connection.sendAudio(any()) }
            }

            it("옛 서버는 겹친다는 reattach 뒤 받은 소리를 업체로만 보내고, 새 부착이 붙은 뒤 문맥을 지난 `<end>` 에서 자른다") {
                val fixture = fixture(waits = handoverWaits)
                val saved = fixture.saved()
                val superseded = java.util.concurrent.atomic.AtomicBoolean()
                every { fixture.lifecycle.openHandover(sessionId, 1) } returns true
                every { fixture.lifecycle.renewLease(sessionId, 1) } answers {
                    if (superseded.get()) LeaseState.SUPERSEDED else LeaseState.HELD
                }
                every { fixture.lifecycle.handoverHeard(sessionId, 1) } returns Long.MAX_VALUE
                val sink = fixture.attach()
                fixture.sendAll(0..2)

                val draining = Thread.ofVirtual().start { fixture.handler.drainAll(drainWithin) }
                eventually { sink.all<TranscriptionStreamEvent.Reattach>().isNotEmpty() }
                fixture.sendAll(0..5)
                fixture.tokens(tok("안녕", 0, 200), end)
                superseded.set(true)
                Thread.sleep(200)
                // 새 부착이 붙을 때 옛 부착이 받은 끝이 600ms, 문맥 300ms 를 더해 900ms 부터 자른다
                fixture.sendAll(0..10)
                fixture.tokens(tok(" 하세요", 300, 500), end, tok(" 다음", 700, 950), end, tok(" 말", 1_000, 1_100))

                draining.join(Duration.ofSeconds(10)) shouldBe true
                sink.all<TranscriptionStreamEvent.Reattach>().single().overlap shouldBe true
                saved shouldContainExactly listOf("안녕", "하세요", "다음")
                verify { fixture.lifecycle.closeHandover(sessionId, 1, 950, match { it.endsWith("다음") }, true) }
                fixture.puts.flatMap { (it.firstChunkSeq..it.lastChunkSeq).toList() } shouldContainExactly
                    listOf(0, 1, 2)
                sink.closed shouldBe true
            }

            it("옛 서버는 문맥을 지난 `<end>` 가 상한까지 안 오면 마지막 어절 앞에서 잘라 그 앞만 낸다") {
                val fixture = fixture(waits = handoverWaits.copy(handoverCap = Duration.ofSeconds(1)))
                val saved = fixture.saved()
                every { fixture.lifecycle.openHandover(sessionId, 1) } returns true
                every { fixture.lifecycle.renewLease(sessionId, 1) } returns LeaseState.SUPERSEDED
                every { fixture.lifecycle.handoverHeard(sessionId, 1) } returns Long.MAX_VALUE
                val sink = fixture.attach()
                fixture.sendAll(0..9)
                val draining = Thread.ofVirtual().start { fixture.handler.drainAll(drainWithin) }
                eventually { sink.all<TranscriptionStreamEvent.Reattach>().isNotEmpty() }
                Thread.sleep(100)
                // 새 부착이 붙을 때 받은 끝이 1,000ms 다. 새 스트림은 거기부터 듣는다
                fixture.sendAll(0..19)
                fixture.tokens(tok(" 오늘", 1_000, 1_200), tok(" 회의는", 1_300, 1_500), tok(" 출", 1_600, 1_700, false))

                draining.join(Duration.ofSeconds(5)) shouldBe true
                saved shouldContainExactly listOf("오늘")
                verify { fixture.lifecycle.closeHandover(sessionId, 1, 1_300, match { it.endsWith("오늘") }, false) }
            }

            // codex 적대 리뷰(APP-728 3회차) P1. 새 스트림은 겹치기 시작부터 듣는다. 그 앞 어절 앞에서 자르면 아무도 안 적는다
            it("옛 서버는 상한에서 마지막 어절이 새 스트림이 듣기 전 소리면 그 어절까지 내고 그 끝에서 자른다") {
                val fixture = fixture(waits = handoverWaits.copy(handoverCap = Duration.ofMillis(300)))
                val saved = fixture.saved()
                every { fixture.lifecycle.openHandover(sessionId, 1) } returns true
                every { fixture.lifecycle.renewLease(sessionId, 1) } returns LeaseState.SUPERSEDED
                every { fixture.lifecycle.handoverHeard(sessionId, 1) } returns Long.MAX_VALUE
                fixture.attach()
                fixture.sendAll(0..9)
                fixture.tokens(tok(" 오늘", 0, 200), tok(" 회의는", 300, 500), tok(" 출", 600, 700, final = false))

                fixture.handler.drainAll(drainWithin)

                saved shouldContainExactly listOf("오늘 회의는")
                verify { fixture.lifecycle.closeHandover(sessionId, 1, 500, match { it.endsWith("회의는") }, false) }
            }

            // 옛 web 은 reattach 를 받자마자 옛 소켓을 닫는다
            it("옛 서버는 옛 소켓이 먼저 닫히면 옛 스트림을 마무리하고 낸 말의 끝에서 자른다") {
                val fixture = fixture(waits = handoverWaits)
                val saved = fixture.saved()
                every { fixture.lifecycle.openHandover(sessionId, 1) } returns true
                val sink = fixture.attach()
                fixture.sendAll(0..4)
                fixture.tokens(tok("안녕", 0, 400))

                val draining = Thread.ofVirtual().start { fixture.handler.drainAll(drainWithin) }
                eventually { sink.all<TranscriptionStreamEvent.Reattach>().isNotEmpty() }
                fixture.handler.detach(sessionId, "socket-1")

                draining.join(Duration.ofSeconds(5)) shouldBe true
                saved shouldContainExactly listOf("안녕")
                verify { fixture.lifecycle.closeHandover(sessionId, 1, 400, match { it.endsWith("안녕") }, false) }
            }

            it("옛 서버는 새 부착이 상한까지 안 붙으면 옛 스트림을 마무리하고 낸 말의 끝에서 자른다") {
                val fixture = fixture(waits = handoverWaits.copy(handoverAttach = Duration.ofMillis(200)))
                val saved = fixture.saved()
                every { fixture.lifecycle.openHandover(sessionId, 1) } returns true
                fixture.attach()
                fixture.sendAll(0..4)
                fixture.tokens(tok("안녕", 0, 400))

                fixture.handler.drainAll(drainWithin)

                saved shouldContainExactly listOf("안녕")
                verify { fixture.lifecycle.closeHandover(sessionId, 1, 400, match { it.endsWith("안녕") }, false) }
            }

            // 흉내 run1 meet H=388.5. 새 스트림이 업체 오류(408)로 멈췄는데 옛 스트림은 문맥을 지난 `<end>` 에서 잘라 다음 넘김까지
            // 20초가 빠졌다. 새 스트림이 발화 끝 가까이까지 들었다고 알려 오기 전에는 자르지 않는다
            it("옛 서버는 새 스트림이 발화 끝까지 따라오지 못했으면 자르지 않고 받아 적다가, 따라온 뒤의 `<end>` 에서 자른다") {
                val fixture = fixture(waits = handoverWaits)
                val saved = fixture.saved()
                val superseded = java.util.concurrent.atomic.AtomicBoolean()
                val heard = java.util.concurrent.atomic.AtomicReference<Long?>()
                every { fixture.lifecycle.openHandover(sessionId, 1) } returns true
                every { fixture.lifecycle.renewLease(sessionId, 1) } answers {
                    if (superseded.get()) LeaseState.SUPERSEDED else LeaseState.HELD
                }
                every { fixture.lifecycle.handoverHeard(sessionId, 1) } answers { heard.get() }
                val sink = fixture.attach()
                fixture.sendAll(0..2)
                val draining = Thread.ofVirtual().start { fixture.handler.drainAll(drainWithin) }
                eventually { sink.all<TranscriptionStreamEvent.Reattach>().isNotEmpty() }
                fixture.sendAll(0..5)
                fixture.tokens(tok("안녕", 0, 200), end)
                superseded.set(true)
                Thread.sleep(200)
                // 문맥을 지나 900ms 부터 자를 수 있다
                fixture.sendAll(0..29)

                fixture.tokens(tok(" 오늘", 1_000, 1_200), end)
                heard.set(2_000)
                Thread.sleep(200)
                fixture.tokens(tok(" 회의는", 2_100, 2_300), end, tok(" 끝", 2_400, 2_500), end)

                draining.join(Duration.ofSeconds(10)) shouldBe true
                saved shouldContainExactly listOf("안녕", "오늘", "회의는")
                verify { fixture.lifecycle.closeHandover(sessionId, 1, 2_300, match { it.endsWith("회의는") }, true) }
            }

            it("옛 서버는 새 스트림이 상한까지 따라오지 못하면 옛 스트림을 마무리해 받은 소리를 다 적고 그 끝에서 자른다") {
                val fixture = fixture(waits = handoverWaits.copy(handoverCap = Duration.ofMillis(500)))
                val saved = fixture.saved()
                every { fixture.lifecycle.openHandover(sessionId, 1) } returns true
                every { fixture.lifecycle.renewLease(sessionId, 1) } returns LeaseState.SUPERSEDED
                every { fixture.connection.finish() } answers {
                    fixture.onProvider.captured(
                        SonioxRealtimeTranscriptionEvent.Tokens(listOf(tok(" 회의", 1_300, 1_400))),
                    )
                    fixture.onProvider.captured(SonioxRealtimeTranscriptionEvent.Finished)
                }
                fixture.attach()
                fixture.sendAll(0..19)
                fixture.tokens(tok("안녕", 0, 200), end, tok(" 오늘", 1_000, 1_200), end)
                fixture.tokens(tok(" 회의", 1_300, 1_400, final = false))

                fixture.handler.drainAll(drainWithin)

                saved shouldContainExactly listOf("안녕", "오늘", "회의")
                verify { fixture.lifecycle.closeHandover(sessionId, 1, 1_400, match { it.endsWith("회의") }, false) }
            }

            it("옛 서버는 드레인 시한이 겹침 상한보다 먼저 오면 시한 안에 자르고 끝낸다") {
                val fixture = fixture(
                    waits = handoverWaits.copy(
                        handoverCap = Duration.ofSeconds(5),
                        handoverReserve = Duration.ofMillis(500),
                    ),
                )
                val saved = fixture.saved()
                every { fixture.lifecycle.openHandover(sessionId, 1) } returns true
                every { fixture.lifecycle.renewLease(sessionId, 1) } returns LeaseState.SUPERSEDED
                every { fixture.lifecycle.handoverHeard(sessionId, 1) } returns Long.MAX_VALUE
                val sink = fixture.attach()
                fixture.sendAll(0..9)

                val startedAt = System.nanoTime()
                val draining = Thread.ofVirtual().start { fixture.handler.drainAll(Duration.ofSeconds(2)) }
                eventually { sink.all<TranscriptionStreamEvent.Reattach>().isNotEmpty() }
                Thread.sleep(100)
                fixture.sendAll(0..19)
                fixture.tokens(tok(" 오늘", 1_000, 1_200), tok(" 회의는", 1_300, 1_500), tok(" 출", 1_600, 1_700, false))

                draining.join(Duration.ofSeconds(5)) shouldBe true
                Duration.ofNanos(System.nanoTime() - startedAt).toMillis() shouldBeLessThan 2_000
                saved shouldContainExactly listOf("오늘")
                verify { fixture.lifecycle.closeHandover(sessionId, 1, 1_300, match { it.endsWith("오늘") }, false) }
            }

            // astra 적대 리뷰(APP-728 4회차) P1. 자른 자리까지의 발화를 못 저장했는데 자른 자리를 남기면, 새 부착은 그 말을 옛 스트림
            // 몫으로 버리고 옛 서버는 줄에 둔 채 내려가 아무도 안 적는다
            it("옛 서버는 자른 자리 앞 발화를 저장하지 못했으면 자른 자리를 남기지 않는다") {
                val fixture = fixture(waits = handoverWaits)
                every { fixture.persistence(any()) } throws IllegalStateException("DB 에 못 닿음")
                every { fixture.lifecycle.openHandover(sessionId, 1) } returns true
                every { fixture.lifecycle.renewLease(sessionId, 1) } returns LeaseState.SUPERSEDED
                every { fixture.lifecycle.handoverHeard(sessionId, 1) } returns Long.MAX_VALUE
                val sink = fixture.attach()
                fixture.sendAll(0..2)

                val draining = Thread.ofVirtual().start { fixture.handler.drainAll(drainWithin) }
                eventually { sink.all<TranscriptionStreamEvent.Reattach>().isNotEmpty() }
                Thread.sleep(100)
                fixture.sendAll(0..10)
                fixture.tokens(tok(" 다음", 700, 950), end)

                draining.join(Duration.ofSeconds(10)) shouldBe true
                verify(exactly = 0) { fixture.lifecycle.closeHandover(any(), any(), any(), any(), any()) }
            }

            // astra 적대 리뷰(APP-728 4회차) P2. 겹치기를 모르는 서버(롤백·섞인 배포)도 에포크를 올리지만 확정을 들지 않아, 겹치는 동안
            // 두 서버가 같은 말을 적는다. 에포크가 올랐다고 넘겨받은 것으로 보지 않는다
            it("옛 서버는 새 부착이 넘겨받았다고 적지 않았으면 겹치지 않고 곧바로 마무리해 그 끝에서 자른다") {
                val fixture = fixture(waits = handoverWaits)
                val saved = fixture.saved()
                every { fixture.lifecycle.openHandover(sessionId, 1) } returns true
                every { fixture.lifecycle.renewLease(sessionId, 1) } returns LeaseState.SUPERSEDED
                every { fixture.lifecycle.handoverAccepted(sessionId, 1) } returns false
                every { fixture.lifecycle.handoverHeard(sessionId, 1) } returns Long.MAX_VALUE
                fixture.attach()
                fixture.sendAll(0..9)
                fixture.tokens(tok("안녕", 0, 400))

                val startedAt = System.nanoTime()
                fixture.handler.drainAll(drainWithin)

                Duration.ofNanos(System.nanoTime() - startedAt).toMillis() shouldBeLessThan 2_000
                saved shouldContainExactly listOf("안녕")
                verify { fixture.lifecycle.closeHandover(sessionId, 1, 400, match { it.endsWith("안녕") }, false) }
            }

            // astra 적대 리뷰(APP-728 5회차) P1. 옛 스트림이 마무리 시한까지 확정을 못 내 낸 말이 없는데, 받은 소리의 끝을 자른 자리로
            // 남겨 새 부착이 그 앞을 옛 스트림 몫으로 버렸다
            it("옛 서버는 들은 말을 하나도 못 내고 끝내면 자른 자리를 남기지 않는다") {
                val fixture = fixture(waits = handoverWaits.copy(handoverAttach = Duration.ofMillis(200)))
                every { fixture.lifecycle.openHandover(sessionId, 1) } returns true
                fixture.attach()
                fixture.sendAll(0..4)
                fixture.tokens(tok("안녕", 0, 400, final = false))

                fixture.handler.drainAll(drainWithin)

                verify(exactly = 0) { fixture.lifecycle.closeHandover(any(), any(), any(), any(), any()) }
            }

            // 옛 스트림을 마무리하는 동안에도 새 부착이 옛 서버를 죽은 것으로 보지 않게, 넘기는 내내 적는다
            it("옛 서버는 넘기는 동안 업체 마무리를 기다리는 사이에도 살아 있다고 적고, 다 넘기면 그친다") {
                val fixture = fixture(waits = handoverWaits.copy(handoverAttach = Duration.ofMillis(200)))
                fixture.saved()
                every { fixture.lifecycle.openHandover(sessionId, 1) } returns true
                val alive = java.util.concurrent.atomic.AtomicInteger()
                every { fixture.lifecycle.markHandoverAlive(sessionId, 1) } answers { alive.incrementAndGet() }
                val duringFinish = java.util.concurrent.atomic.AtomicInteger()
                every { fixture.connection.finish() } answers {
                    val before = alive.get()
                    Thread.sleep(400)
                    duringFinish.set(alive.get() - before)
                    fixture.onProvider.captured(SonioxRealtimeTranscriptionEvent.Finished)
                }
                fixture.attach()
                fixture.sendAll(0..4)
                fixture.tokens(tok("안녕", 0, 400))

                fixture.handler.drainAll(drainWithin)

                duringFinish.get() shouldBeGreaterThan 1
                Thread.sleep(50)
                val after = alive.get()
                Thread.sleep(100)
                alive.get() shouldBe after
            }

            // APP-743. 적기를 그치기 전에 지우면 마지막 적기가 행을 되살린다
            it("옛 서버는 살아 있다고 적기를 그친 뒤에 그 행을 치운다") {
                val fixture = fixture(waits = handoverWaits.copy(handoverAttach = Duration.ofMillis(200)))
                fixture.saved()
                every { fixture.lifecycle.openHandover(sessionId, 1) } returns true
                val calls = CopyOnWriteArrayList<String>()
                every { fixture.lifecycle.markHandoverAlive(sessionId, 1) } answers { calls += "mark" }
                every { fixture.lifecycle.closeHandover(sessionId, 1, any(), any(), any()) } answers {
                    calls += "close"
                    true
                }
                every { fixture.lifecycle.clearHandoverAlive(sessionId) } answers { calls += "clear" }
                fixture.attach()
                fixture.sendAll(0..4)
                fixture.tokens(tok("안녕", 0, 400))

                fixture.handler.drainAll(drainWithin)

                eventually { "clear" in calls }
                Thread.sleep(100)
                calls.last() shouldBe "clear"
                calls.count { it == "clear" } shouldBe 1
                (calls.indexOf("close") < calls.indexOf("clear")) shouldBe true
            }

            it("옛 서버는 자를 때마다 까닭과 자른 자리를 남겼는지를 센다") {
                MeterCapture().use { meters ->
                    val fixture = fixture(waits = handoverWaits.copy(handoverAttach = Duration.ofMillis(200)))
                    fixture.saved()
                    every { fixture.lifecycle.openHandover(sessionId, 1) } returns true
                    fixture.attach()
                    fixture.sendAll(0..4)
                    fixture.tokens(tok("안녕", 0, 400))

                    fixture.handler.drainAll(drainWithin)

                    meters.counter("transcription.handover.cut", "cause", "no_successor", "published", "true") shouldBe
                        1.0
                }
            }

            // astra 적대 리뷰(APP-728 6회차) P1. 상한에서 옛 스트림에 새 스트림이 듣기 전부터 확정 전인 말(「안녕」)만 있었는데, 새 스트림이
            // 듣기 시작한 자리를 자른 자리로 남겨 새 부착이 그 앞을 버렸다
            it("옛 서버는 상한에서 새 스트림이 듣기 전부터 확정 전인 말이 있으면 옛 스트림을 마무리해 그 끝에서 자른다") {
                val fixture = fixture(waits = handoverWaits.copy(handoverCap = Duration.ofMillis(300)))
                val saved = fixture.saved()
                every { fixture.lifecycle.openHandover(sessionId, 1) } returns true
                every { fixture.lifecycle.renewLease(sessionId, 1) } returns LeaseState.SUPERSEDED
                every { fixture.lifecycle.handoverHeard(sessionId, 1) } returns Long.MAX_VALUE
                every { fixture.connection.finish() } answers {
                    fixture.onProvider.captured(SonioxRealtimeTranscriptionEvent.Tokens(listOf(tok("안녕", 760, 960))))
                    fixture.onProvider.captured(SonioxRealtimeTranscriptionEvent.Finished)
                }
                fixture.attach()
                fixture.sendAll(0..9)
                fixture.tokens(tok("안녕", 760, 960, final = false))

                fixture.handler.drainAll(drainWithin)

                saved shouldContainExactly listOf("안녕")
                verify { fixture.lifecycle.closeHandover(sessionId, 1, 960, match { it.endsWith("안녕") }, false) }
            }

            // astra 적대 리뷰(APP-728 6회차) P2. 자른 자리를 못 남겨도 남긴 것으로 셌다
            it("옛 서버는 자른 자리를 세션 행에 못 남기면 남기지 못한 것으로 센다") {
                MeterCapture().use { meters ->
                    val fixture = fixture(waits = handoverWaits.copy(handoverAttach = Duration.ofMillis(200)))
                    fixture.saved()
                    every { fixture.lifecycle.openHandover(sessionId, 1) } returns true
                    every { fixture.lifecycle.closeHandover(any(), any(), any(), any(), any()) } returns false
                    fixture.attach()
                    fixture.sendAll(0..4)
                    fixture.tokens(tok("안녕", 0, 400))

                    fixture.handler.drainAll(drainWithin)

                    meters.counter("transcription.handover.cut", "cause", "no_successor", "published", "false") shouldBe
                        1.0
                }
            }

            val taking = AttachedTranscriptionSession(
                sessionId,
                noteId,
                epoch = 2,
                noteOffsetMs = 0,
                durableThroughSeq = -1,
                captureOriginSamples = 0,
                handoverFromEpoch = 1,
            )

            // 흉내 run1 script H=42.9 를 줄였다. 새 스트림은 옛 스트림이 맺은 「보입니다.」를 자른 자리 뒤 시각으로 다시 적는다
            it("새 부착은 옛 스트림이 자를 때까지 확정도 화면 글자도 안 내고, 자른 자리에 글자를 맞춰 그 뒤부터 낸다") {
                val fixture = fixture(attached = taking)
                val saved = fixture.saved()
                val cut = java.util.concurrent.atomic.AtomicReference<HandoverCut?>()
                every { fixture.lifecycle.handoverCut(sessionId, 1) } answers { cut.get() }
                val sink = fixture.attach()
                fixture.sendAll(0..19)

                fixture.tokens(tok(" 보", 300, 360), tok("입", 360, 400), tok("니", 400, 440), tok("다.", 460, 470))
                fixture.tokens(tok(" 1", 1_600, 1_660), tok("0", 1_660, 1_700), tok("번", 1_700, 1_760), end)
                Thread.sleep(200)
                saved shouldBe emptyList()
                sink.all<TranscriptionStreamEvent.Partial>() shouldBe emptyList()
                cut.set(HandoverCut(250, "기다린 탓으로 보입니다."))

                eventually { saved.isNotEmpty() }
                saved shouldContainExactly listOf("10번")
            }

            // astra 적대 리뷰(APP-728 4회차) P1. 옛 스트림이 상한에서 「오늘」만 내고 「취소」를 넘겼는데, 발화 끝 규칙이 자른 자리를
            // 가로지른 발화를 통째로 버렸다
            it("새 부착은 옛 스트림이 발화 가운데서 잘랐으면 넘긴 어절부터 낸다") {
                val fixture = fixture(attached = taking)
                val saved = fixture.saved()
                every { fixture.lifecycle.handoverCut(sessionId, 1) } returns
                    HandoverCut(1_000, "회의는 오늘", atEnd = false)
                fixture.attach()
                fixture.sendAll(0..19)

                fixture.tokens(tok(" 오늘", 600, 900), tok(" 취소", 1_000, 1_300), end)

                eventually { saved.isNotEmpty() }
                saved shouldContainExactly listOf("취소")
            }

            // astra 적대 리뷰(APP-728 4회차) P2. 자른 자리를 안 지 12초가 지나 이음매 근거 없이 풀었더니, 뒤늦게 온 겹친 확정이 이음매
            // 검사를 건너뛰어 두 번 남았다
            it("새 부착은 새 스트림이 이음매 너머를 확정하기 전에는 오래 걸려도 풀지 않아, 뒤늦게 온 겹친 확정도 이음매에서 뗀다") {
                val fixture = fixture(attached = taking)
                val saved = fixture.saved()
                every { fixture.lifecycle.handoverCut(sessionId, 1) } returns
                    HandoverCut(1_000, "문제로 보입니다.", atEnd = true)
                fixture.attach()
                fixture.sendAll(0..29)

                fixture.tokens(tok(" 보입", 1_100, 1_300, final = false))
                Thread.sleep(700)
                fixture.tokens(tok(" 보입니다.", 1_100, 1_400), end, tok(" 다음", 2_800, 3_000), end)

                eventually { saved.isNotEmpty() }
                Thread.sleep(200)
                saved shouldContainExactly listOf("다음")
            }

            // 재현기 nopause H=70. 자른 자리를 안 뒤 3초에 이었더니 새 스트림이 옛 끝 글자를 다시 적은 확정이 그 뒤에 와 두 번 남았다
            it("새 부착은 새 스트림이 이음매 너머를 확정할 때까지 확정을 들되, 그동안 이음매 뒤를 화면에 먼저 보인다") {
                val fixture = fixture(attached = taking)
                val saved = fixture.saved()
                every { fixture.lifecycle.handoverCut(sessionId, 1) } returns HandoverCut(1_320, "지난달보다 조금 좋아졌습니다.")
                val sink = fixture.attach()
                fixture.sendAll(0..29)

                fixture.tokens(tok(" 조금", 500, 700), tok(" 좋아", 800, 1_200))
                Thread.sleep(300)
                fixture.tokens(
                    tok("졌", 1_340, 1_400),
                    tok("습니다.", 1_400, 1_900),
                    tok(" 2", 2_000, 2_060, final = false),
                )
                Thread.sleep(300)

                saved shouldBe emptyList()
                sink.all<TranscriptionStreamEvent.Partial>().last().let { it.confirmedText to it.pendingText } shouldBe
                    ("" to "2")
                fixture.tokens(tok(" 20번.", 2_000, 2_300), end)
                eventually(Duration.ofSeconds(1)) { saved.isNotEmpty() }
                saved shouldContainExactly listOf("20번.")
            }

            // codex 적대 리뷰(gpt-6-sol) P2. 자른 자리를 안 뒤로는 시한이 없어, 새 스트림이 이음매 너머를 확정하지 않으면 지키는 스레드가
            // 안 끝났고 그동안 이 부착은 겹쳐서 넘기지도 못했다
            it("새 부착은 자른 자리를 안 뒤 상한까지 새 스트림이 이음매 너머를 확정하지 않으면 그때 잇는다") {
                MeterCapture().use { meters ->
                    val fixture =
                        fixture(attached = taking, waits = periodsShortened.copy(handoverHold = Duration.ofMillis(300)))
                    every { fixture.lifecycle.handoverCut(sessionId, 1) } returns
                        HandoverCut(1_000, "회의는 오늘", atEnd = false)
                    fixture.attach()
                    fixture.sendAll(0..19)

                    fixture.tokens(tok(" 오늘", 600, 900), tok(" 취소", 1_000, 1_300))

                    eventually {
                        meters.counter("transcription.handover.splice", "rule", "align", "forced", "true") == 1.0
                    }
                }
            }

            // 재현기 nopause-r1 이음매 77.3초. 새 스트림이 이음매 앞을 확정하기 전에는 그 앞 말이 확정 전 글자로 와서, 옛 스트림이 이미 낸
            // 두 문장이 4.1초 동안 화면에 한 번 더 보였다. 시각으로만 떼면 자른 자리 뒤로 밀려 찍힌 끝 음절(「졌습니다.」)이 남았다(r3)
            it("새 부착은 확정을 드는 동안 새 스트림의 확정 전 글자도 이음매 뒤만 화면에 보인다") {
                val fixture = fixture(attached = taking)
                every { fixture.lifecycle.handoverCut(sessionId, 1) } returns HandoverCut(1_320, "지난달보다 조금 좋아졌습니다.")
                val sink = fixture.attach()
                fixture.sendAll(0..29)
                Thread.sleep(200)

                fixture.tokens(
                    tok(" 조금", 500, 700, final = false),
                    tok(" 좋아", 800, 1_200, final = false),
                    tok("졌", 1_340, 1_400, final = false),
                    tok("습니다.", 1_400, 1_500, final = false),
                    tok(" 20번", 2_000, 2_300, final = false),
                )

                eventually { sink.all<TranscriptionStreamEvent.Partial>().isNotEmpty() }
                sink.all<TranscriptionStreamEvent.Partial>().last().let { it.confirmedText to it.pendingText } shouldBe
                    ("" to "20번")
            }

            // 재현기 nopause r1~r3 이음매 77.3초. 이은 순간 확정만 담은 partial 을 내 화면의 확정 전 글자가 한 번 사라졌다가 다음 응답에
            // 돌아왔다(4.6초 앞 글자까지 줄었다)
            it("새 부착은 이은 순간에도 새 스트림의 확정 전 글자를 화면에서 지우지 않는다") {
                val fixture = fixture(attached = taking)
                every { fixture.lifecycle.handoverCut(sessionId, 1) } returns
                    HandoverCut(1_000, "문제로 보입니다.", atEnd = true)
                val sink = fixture.attach()
                fixture.sendAll(0..29)
                Thread.sleep(200)

                fixture.tokens(
                    tok(" 보입니다.", 1_100, 1_400),
                    end,
                    tok(" 다음", 2_800, 3_000),
                    tok(" 안건", 3_000, 3_300, final = false),
                )

                eventually { sink.all<TranscriptionStreamEvent.Partial>().any { it.confirmedText == "다음" } }
                sink.all<TranscriptionStreamEvent.Partial>().last().let { it.confirmedText to it.pendingText } shouldBe
                    ("다음" to " 안건")
            }

            it("새 부착은 옛 스트림이 끝내 자른 자리를 안 남기면 상한 뒤 든 것을 다 낸다") {
                val fixture =
                    fixture(attached = taking, waits = periodsShortened.copy(handoverHold = Duration.ofMillis(300)))
                val saved = fixture.saved()
                fixture.attach()
                fixture.sendAll(0..9)

                fixture.tokens(tok("안녕", 0, 400), end)

                eventually { saved.isNotEmpty() }
                saved shouldContainExactly listOf("안녕")
            }

            // 새 web 은 겹치는 동안 옛 소켓에도 보내 밀린 조각은 옛 스트림이 들었다. 옛 web 은 옛 소켓을 곧바로 닫아, 자른 자리 뒤의
            // 밀린 조각은 아무도 안 들었다
            it("새 부착은 밀린 조각 중 옛 스트림이 자른 자리 뒤만 NOT_SENT 로 남긴다") {
                val fixture = fixture(attached = taking.copy(durableThroughSeq = 4))
                every { fixture.lifecycle.handoverCut(sessionId, 1) } returns HandoverCut(800, "")
                fixture.attach()

                listOf(10, 5, 6, 7, 8, 9).forEach { fixture.frame(it) }
                Thread.sleep(200)
                fixture.handler.renewLeases()

                eventually { fixture.gaps.isNotEmpty() }
                fixture.gaps.map { Triple(it.kind, it.startedAtMs, it.endedAtMs) } shouldContainExactly
                    listOf(Triple(TranscriptGap.Kind.NOT_SENT, 800L, 1_000L))
            }

            it("새 부착은 새 스트림이 문맥만큼 들은 뒤부터 들은 끝을 세션 행에 알리고, 스트림을 다시 열면 문맥을 다시 센다") {
                val fixture =
                    fixture(attached = taking, waits = periodsShortened.copy(handoverContext = Duration.ofMillis(300)))
                val heard = CopyOnWriteArrayList<Long>()
                every { fixture.lifecycle.recordHandoverHeard(sessionId, 1, 2, any()) } answers
                    { heard += arg<Long>(3) }
                fixture.attach()
                fixture.sendAll(0..9)

                fixture.tokens(tok("가", 0, 250, final = false))
                Thread.sleep(100)
                heard shouldBe emptyList()
                fixture.tokens(tok("가나", 0, 400, final = false))
                eventually { heard.isNotEmpty() }
                heard.last() shouldBe 400L

                // 흉내 run1 의 408. 업체가 스트림을 끊으면 갈래가 백오프 뒤 다시 연다
                fixture.onProvider.captured(SonioxRealtimeTranscriptionEvent.Error("408", "timeout", "request_timeout"))
                (10..14).forEach { fixture.frame(it) }
                verify(timeout = 3_000, exactly = 2) { fixture.client.connect(any(), any(), any()) }
                verify(timeout = 3_000, exactly = 15) { fixture.connection.sendAudio(any()) }
                fixture.tokens(tok("라", 0, 200, final = false))
                Thread.sleep(100)
                heard.last() shouldBe 400L
                fixture.tokens(tok("라마", 0, 350, final = false))

                eventually { heard.last() == 1_350L }
                heard.toSet() shouldBe setOf(400L, 1_350L)
            }

            it("새 부착은 새 스트림이 못 들은 구간 중 옛 스트림이 자른 자리 앞은 공백으로 남기지 않는다") {
                val fixture = fixture(attached = taking)
                every { fixture.lifecycle.handoverCut(sessionId, 1) } returns HandoverCut(500, "")
                every { fixture.connection.sentAudioBytes() } returns 32_000L
                fixture.attach()
                fixture.sendAll(0..9)

                fixture.onProvider.captured(SonioxRealtimeTranscriptionEvent.Error("408", "timeout", "request_timeout"))
                Thread.sleep(200)
                fixture.handler.renewLeases()

                eventually { fixture.gaps.isNotEmpty() }
                fixture.gaps.map { Triple(it.kind, it.startedAtMs, it.endedAtMs) } shouldContainExactly
                    listOf(Triple(TranscriptGap.Kind.UNANSWERED, 500L, 1_000L))
            }

            it("새 부착은 옛 스트림이 끝내 자른 자리를 안 남기면 미뤄 둔 공백을 다 남기고 넘기기를 거둔다") {
                val fixture = fixture(
                    attached = taking.copy(durableThroughSeq = 4),
                    waits = periodsShortened.copy(handoverHold = Duration.ofMillis(300)),
                )
                fixture.attach()

                listOf(10, 5, 6, 7, 8, 9).forEach { fixture.frame(it) }
                Thread.sleep(600)
                fixture.handler.renewLeases()

                eventually { fixture.gaps.isNotEmpty() }
                fixture.gaps.map { Triple(it.kind, it.startedAtMs, it.endedAtMs) } shouldContainExactly
                    listOf(Triple(TranscriptGap.Kind.NOT_SENT, 500L, 1_000L))
                verify { fixture.lifecycle.abandonHandover(sessionId, 1) }
            }

            // codex 적대 리뷰(APP-728 3회차) P2. 자른 자리 없이 다 내면 새 스트림이 옛 끝 글자를 늦게 다시 찍은 것이 시간으로 안 빠진다
            it("새 부착은 옛 스트림이 끝내 자른 자리를 안 남기면 가장 늦게 저장된 발화를 자른 자리로 보고 잇는다") {
                val fixture =
                    fixture(attached = taking, waits = periodsShortened.copy(handoverHold = Duration.ofMillis(300)))
                val saved = fixture.saved()
                every { fixture.lifecycle.lastTranscribed(sessionId, any()) } returns HandoverCut(250, "기다린 탓으로 보입니다.")
                fixture.attach()
                fixture.sendAll(0..19)

                fixture.tokens(tok(" 보", 300, 360), tok("입", 360, 400), tok("니", 400, 440), tok("다.", 460, 470))
                fixture.tokens(tok(" 1", 1_600, 1_660), tok("0", 1_660, 1_700), tok("번", 1_700, 1_760), end)

                eventually { saved.isNotEmpty() }
                saved shouldContainExactly listOf("10번")
            }

            // 재현 f-killold. 겹치는 도중 옛 서버가 죽자 새 부착의 화면 글자가 시한(30초)까지 28초 멈췄다
            it("새 부착은 자른 자리 없이 옛 서버가 살아 있다고 적기를 멈추면 시한을 기다리지 않고 가장 늦게 저장된 발화로 잇는다") {
                MeterCapture().use { meters ->
                    val fixture =
                        fixture(
                            attached = taking,
                            waits = periodsShortened.copy(handoverStall = Duration.ofMillis(300)),
                        )
                    val saved = fixture.saved()
                    val diedAt = System.nanoTime()
                    every { fixture.lifecycle.handoverFromStalledMs(sessionId, 1) } answers {
                        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - diedAt)
                    }
                    every { fixture.lifecycle.lastTranscribed(sessionId, any()) } returns
                        HandoverCut(250, "기다린 탓으로 보입니다.")
                    fixture.attach()
                    fixture.sendAll(0..19)

                    fixture.tokens(tok(" 보", 300, 360), tok("입", 360, 400), tok("니", 400, 440), tok("다.", 460, 470))
                    fixture.tokens(tok(" 1", 1_600, 1_660), tok("0", 1_660, 1_700), tok("번", 1_700, 1_760), end)

                    eventually { saved.isNotEmpty() }
                    saved shouldContainExactly listOf("10번")
                    verify { fixture.lifecycle.abandonHandover(sessionId, 1) }
                    meters.counter("transcription.handover.cut", "cause", "from_dead", "published", "false") shouldBe
                        1.0
                }
            }

            it("새 부착은 옛 서버가 살아 있다고 계속 적으면 느려도 자른 자리를 기다린다") {
                val fixture =
                    fixture(attached = taking, waits = periodsShortened.copy(handoverStall = Duration.ofMillis(300)))
                val saved = fixture.saved()
                val cut = java.util.concurrent.atomic.AtomicReference<HandoverCut?>()
                every { fixture.lifecycle.handoverCut(sessionId, 1) } answers { cut.get() }
                every { fixture.lifecycle.handoverFromStalledMs(sessionId, 1) } answers
                    { if (cut.get() == null) 20 else null }
                every { fixture.lifecycle.lastTranscribed(sessionId, any()) } returns HandoverCut(0, "")
                fixture.attach()
                fixture.sendAll(0..19)

                fixture.tokens(tok(" 보", 300, 360), tok("입", 360, 400), tok("니", 400, 440), tok("다.", 460, 470))
                fixture.tokens(tok(" 1", 1_600, 1_660), tok("0", 1_660, 1_700), tok("번", 1_700, 1_760), end)
                Thread.sleep(1_000)
                saved shouldBe emptyList()
                cut.set(HandoverCut(250, "기다린 탓으로 보입니다."))

                eventually { saved.isNotEmpty() }
                saved shouldContainExactly listOf("10번")
                verify(exactly = 0) { fixture.lifecycle.abandonHandover(any(), any()) }
            }

            // codex 적대 리뷰(APP-728 3회차) P1. 늦게 이으면 닫힌 세션이 유예(10초) 밖 발화로 버린다
            it("새 부착은 stop 에서 자른 자리를 끝내 못 받으면 가장 늦게 저장된 발화로 이어 완료 전에 낸다") {
                val fixture =
                    fixture(attached = taking, waits = periodsShortened.copy(handoverReserve = Duration.ofMillis(300)))
                val saved = fixture.saved()
                every { fixture.lifecycle.lastTranscribed(sessionId, any()) } returns HandoverCut(250, "기다린 탓으로 보입니다.")
                val sink = fixture.attach()
                fixture.sendAll(0..19)
                fixture.tokens(tok(" 보", 300, 360), tok("입", 360, 400), tok("니", 400, 440), tok("다.", 460, 470))
                fixture.tokens(tok(" 1", 1_600, 1_660), tok("0", 1_660, 1_700), tok("번", 1_700, 1_760))

                fixture.handler.stop(sessionId, "socket-1", 19)

                saved shouldContainExactly listOf("10번")
                sink.events.last() shouldBe TranscriptionStreamEvent.Completed(sessionId)
            }

            // codex 적대 리뷰(APP-728 3회차) P1. 업체 오류로 스트림이 끝난 뒤 새 소리 없이 stop 하면 스트림 끝 알림이 다시 안 온다
            it("새 부착은 업체 오류로 스트림이 끊긴 뒤 stop 해도 `<end>` 없는 확정을 낸다") {
                val fixture = fixture(attached = taking)
                val saved = fixture.saved()
                every { fixture.lifecycle.handoverCut(sessionId, 1) } returns HandoverCut(250, "기다린 탓으로 보입니다.")
                fixture.attach()
                fixture.sendAll(0..19)
                fixture.tokens(tok(" 보", 300, 360), tok("입", 360, 400), tok("니", 400, 440), tok("다.", 460, 470))
                fixture.tokens(tok(" 1", 1_600, 1_660), tok("0", 1_660, 1_700), tok("번", 1_700, 1_720))
                fixture.onProvider.captured(SonioxRealtimeTranscriptionEvent.Error("408", "timeout", "request_timeout"))
                Thread.sleep(200)

                fixture.handler.stop(sessionId, "socket-1", 19)

                eventually { saved.isNotEmpty() }
                saved shouldContainExactly listOf("10번")
            }

            // astra 적대 리뷰(APP-728 5회차) P1. 든 채로 업체 오류(408)로 스트림이 끝났다. 자른 자리를 안 뒤 이을 때 `<end>` 없는 확정이
            // 누산기에 남았고, 새 소리 없이 stop 하면 스트림 끝 알림이 다시 안 와 저장되지 않았다
            it("새 부착은 든 채로 업체 오류로 스트림이 끝나면 그 자리를 발화 끝으로 잇는다") {
                val fixture = fixture(attached = taking)
                val saved = fixture.saved()
                val cut = java.util.concurrent.atomic.AtomicReference<HandoverCut?>()
                every { fixture.lifecycle.handoverCut(sessionId, 1) } answers { cut.get() }
                fixture.attach()
                fixture.sendAll(0..19)
                fixture.tokens(tok(" 보", 300, 360), tok("입", 360, 400), tok("니", 400, 440), tok("다.", 460, 470))
                fixture.tokens(tok(" 1", 1_800, 1_860), tok("0", 1_860, 1_900), tok("번", 1_900, 1_920))
                fixture.onProvider.captured(SonioxRealtimeTranscriptionEvent.Error("408", "timeout", "request_timeout"))
                Thread.sleep(100)

                cut.set(HandoverCut(250, "기다린 탓으로 보입니다.", atEnd = true))

                eventually { saved.isNotEmpty() }
                saved shouldContainExactly listOf("10번")
            }

            // astra 적대 리뷰(APP-728 5회차) P1. 넘겨받던 서버가 자른 자리를 모른 채 또 드레인되면 든 것을 지키는 스레드에 맡기고 돌아와,
            // SIGTERM 경로에서는 프로세스와 함께 사라졌다
            it("새 부착은 넘겨받는 중 드레인되면 자른 자리를 시한까지 기다려 든 것을 낸 뒤 끝낸다") {
                val fixture = fixture(
                    attached = taking,
                    waits = periodsShortened.copy(
                        drainEndpoint = Duration.ofMillis(100),
                        handoverReserve = Duration.ofMillis(300),
                    ),
                )
                val saved = fixture.saved()
                every { fixture.lifecycle.lastTranscribed(sessionId, any()) } returns HandoverCut(250, "기다린 탓으로 보입니다.")
                fixture.attach()
                fixture.sendAll(0..19)
                fixture.tokens(tok(" 보", 300, 360), tok("입", 360, 400), tok("니", 400, 440), tok("다.", 460, 470))
                fixture.tokens(tok(" 1", 1_600, 1_660), tok("0", 1_660, 1_700), tok("번", 1_700, 1_720), end)

                fixture.handler.drainAll(Duration.ofSeconds(1))

                saved shouldContainExactly listOf("10번")
            }

            // astra 적대 리뷰(APP-728 5회차) P2. 세션이 끝나는 길은 업체 스트림을 닫자마자 든 것을 이었다. 닫기는 기다리지 않아, 닫히는
            // 동안 온 겹친 확정이 이음매를 안 거치고 두 번 남았다
            it("새 부착은 끝나는 길에서 업체 스트림이 다 닫힌 뒤에 이어, 닫히는 동안 온 겹친 확정도 이음매에서 뗀다") {
                val fixture = fixture(attached = taking)
                val saved = fixture.saved()
                every { fixture.lifecycle.handoverCut(sessionId, 1) } returns
                    HandoverCut(1_000, "문제로 보입니다.", atEnd = true)
                val sending = CountDownLatch(1)
                val unblock = CountDownLatch(1)
                val sent = java.util.concurrent.atomic.AtomicInteger()
                every { fixture.connection.sendAudio(any()) } answers {
                    if (sent.incrementAndGet() == 21) {
                        sending.countDown()
                        // 망에 걸린 보내기는 깨워도 곧바로 안 풀린다
                        while (true) {
                            try {
                                if (unblock.await(5, TimeUnit.SECONDS)) break
                            } catch (_: InterruptedException) {
                                continue
                            }
                        }
                        Thread.currentThread().interrupt()
                    }
                }
                fixture.attach()
                (0..20).forEach { fixture.frame(it) }
                sending.await(2, TimeUnit.SECONDS) shouldBe true
                fixture.tokens(tok(" 보입", 1_100, 1_300, final = false))

                val ending = Thread.ofVirtual().start { fixture.handler.clientProtocolError(sessionId, "socket-1") }
                Thread.sleep(200)
                fixture.tokens(tok(" 보입니다.", 1_100, 1_400), end, tok(" 다음", 2_800, 3_000), end)
                unblock.countDown()
                ending.join(Duration.ofSeconds(10)) shouldBe true

                eventually { saved.isNotEmpty() }
                Thread.sleep(200)
                saved shouldContainExactly listOf("다음")
            }

            it("새 부착은 이을 때마다 이음 규칙과 억지로 이었는지를 센다") {
                MeterCapture().use { meters ->
                    val fixture = fixture(attached = taking)
                    val saved = fixture.saved()
                    every { fixture.lifecycle.handoverCut(sessionId, 1) } returns
                        HandoverCut(250, "기다린 탓으로 보입니다.", atEnd = true)
                    fixture.attach()
                    fixture.sendAll(0..19)

                    fixture.tokens(tok(" 보", 300, 360), tok("입", 360, 400), tok("니", 400, 440), tok("다.", 460, 470))
                    fixture.tokens(tok(" 1", 1_600, 1_660), tok("0", 1_660, 1_700), tok("번", 1_700, 1_760), end)

                    eventually { saved.isNotEmpty() }
                    meters.counter("transcription.handover.splice", "rule", "align", "forced", "false") shouldBe 1.0
                }
            }

            // astra 적대 리뷰(APP-728 6회차) P1. 옛 web 은 옛 소켓을 곧바로 닫아 새 스트림은 자른 자리 뒤 소리부터 듣는다. 그때 곧바로 다시
            // 한 「네」가 옛 끝 글자와 같다고 발화 끝 규칙이 버렸다. 새 스트림이 옛 소리를 안 들었으면 겹친 말이 있을 수 없다
            it("새 부착은 새 스트림이 자른 자리 뒤 소리부터 들었으면 아무것도 떼지 않는다") {
                val fixture = fixture(attached = taking.copy(durableThroughSeq = 9))
                val saved = fixture.saved()
                every { fixture.lifecycle.handoverCut(sessionId, 1) } returns HandoverCut(1_000, "네", atEnd = false)
                fixture.attach()
                (10..29).forEach { fixture.frame(it) }
                verify(timeout = 1_000, exactly = 20) { fixture.connection.sendAudio(any()) }

                // 새 스트림의 0ms 는 조각 10(회의 축 1,000ms)이다
                fixture.tokens(tok(" 네", 60, 360), end, tok(" 다음", 1_800, 2_000), end)

                eventually { saved.size == 2 }
                saved shouldContainExactly listOf("네", "다음")
            }

            // astra 적대 리뷰(APP-728 6회차) P1. 자른 자리를 끝내 모를 때 가장 늦게 저장된 발화를 이음매로 썼는데, 그새 다음 부착이 저장한
            // 발화가 잡혀 이 부착만 들은 말을 통째로 버렸다. 이 부착이 든 말보다 뒤에 끝난 발화는 이음매가 아니다
            it("새 부착은 대신 쓸 이음매를 든 말의 끝보다 앞에 끝난 발화에서 고른다") {
                val fixture =
                    fixture(attached = taking, waits = periodsShortened.copy(handoverHold = Duration.ofMillis(300)))
                val saved = fixture.saved()
                val latest = listOf(HandoverCut(250, "기다린 탓으로 보입니다."), HandoverCut(9_000, "다음 부착이 적은 말"))
                every { fixture.lifecycle.lastTranscribed(sessionId, any()) } answers {
                    val until = secondArg<Long?>()
                    latest.filter { until == null || it.cutMs <= until }.maxByOrNull { it.cutMs }
                }
                fixture.attach()
                fixture.sendAll(0..19)
                fixture.tokens(tok(" 보", 300, 360), tok("입", 360, 400), tok("니", 400, 440), tok("다.", 460, 470))
                fixture.tokens(tok(" 1", 1_600, 1_660), tok("0", 1_660, 1_700), tok("번", 1_700, 1_760), end)
                fixture.tokens(tok(" 다음", 3_200, 3_400), end)

                eventually { saved.isNotEmpty() }
                saved shouldContainExactly listOf("10번", "다음")
            }

            // 새 web 은 stop 을 보내기 전에 옛 소켓을 닫는다. 옛 서버는 옛 스트림을 마무리해 자르고, 새 부착은 그 자리를 기다려 잇는다
            it("새 부착은 겹치는 중 stop 을 받으면 옛 스트림이 자를 때까지 기다려 그 뒤만 내고 끝낸다") {
                val fixture = fixture(attached = taking)
                val saved = fixture.saved()
                val cut = java.util.concurrent.atomic.AtomicReference<HandoverCut?>()
                every { fixture.lifecycle.handoverCut(sessionId, 1) } answers { cut.get() }
                val sink = fixture.attach()
                fixture.sendAll(0..19)
                fixture.tokens(tok(" 보", 300, 360), tok("입", 360, 400), tok("니", 400, 440), tok("다.", 460, 470))
                fixture.tokens(tok(" 1", 1_600, 1_660), tok("0", 1_660, 1_700), tok("번", 1_700, 1_760))
                Thread.ofVirtual().start {
                    Thread.sleep(300)
                    cut.set(HandoverCut(250, "기다린 탓으로 보입니다."))
                }

                fixture.handler.stop(sessionId, "socket-1", 19)

                saved shouldContainExactly listOf("10번")
                sink.events.last() shouldBe TranscriptionStreamEvent.Completed(sessionId)
            }

            // 넘겨받는 중 브라우저가 또 다시 붙어 에포크가 둘 올랐다. 밀려난 부착이 든 것을 그대로 내면 옛 스트림이 낸 말과 겹친다
            it("새 부착은 넘겨받는 중 밀려나도 든 것을 곧바로 내지 않고, 옛 스트림이 자른 자리를 기다려 그 뒤만 낸다") {
                val fixture = fixture(attached = taking)
                val saved = fixture.saved()
                val cut = java.util.concurrent.atomic.AtomicReference<HandoverCut?>()
                every { fixture.lifecycle.handoverCut(sessionId, 1) } answers { cut.get() }
                every { fixture.lifecycle.renewLease(sessionId, 2) } returns LeaseState.SUPERSEDED
                val sink = fixture.attach()
                fixture.sendAll(0..19)
                fixture.tokens(tok(" 보", 300, 360), tok("입", 360, 400), tok("니", 400, 440), tok("다.", 460, 470))
                fixture.tokens(tok(" 1", 1_600, 1_660), tok("0", 1_660, 1_700), tok("번", 1_700, 1_760), end)

                fixture.handler.renewLeases()
                eventually { sink.all<TranscriptionStreamEvent.Superseded>().isNotEmpty() }
                Thread.sleep(300)
                saved shouldBe emptyList()
                cut.set(HandoverCut(250, "기다린 탓으로 보입니다."))

                eventually { saved.isNotEmpty() }
                saved shouldContainExactly listOf("10번")
            }
        }

        describe("프로토콜 오류는") {
            it("세션을 CLIENT_PROTOCOL_ERROR 로 끝낸다") {
                val fixture = fixture()
                val sink = fixture.attach()

                fixture.handler.receiveAudio(sessionId, "socket-1", 0, 0, byteArrayOf(0))

                (sink.events.last() as TranscriptionStreamEvent.Error).code shouldBe
                    TranscriptionStreamEvent.Code.INVALID_AUDIO_FRAME
                verify {
                    fixture.lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.CLIENT_PROTOCOL_ERROR, 1)
                }
                // codex astra 2차 #6. 주인 확인 뒤 봉인까지 사이에 새 부착이 붙으면 옛 부착이 TRUNCATED 를 찍었다. 봉인도 에포크로 가른다
                verify { fixture.lifecycle.sealAudio(sessionId, null, any(), any(), 1, any()) }
            }
        }
        describe("밀려난 부착의 프로토콜 오류는") {
            // codex astra #8. 다른 서버의 새 부착에 밀린 걸 다음 리스 갱신 전까지 모르는 사이 잘못된 조각이 오면
            // 에포크 없이 세션을 끊어 새 부착의 녹음이 끝났다
            it("세션을 끝내지도 봉인하지도 않고 자기 부착만 끝낸다") {
                val fixture = fixture()
                val sink = fixture.attach()
                every { fixture.lifecycle.renewLease(sessionId, 1) } returns LeaseState.SUPERSEDED

                fixture.handler.receiveAudio(sessionId, "socket-1", 0, 0, byteArrayOf(0))

                sink.closed shouldBe true
                verify(exactly = 0) { fixture.lifecycle.interrupt(any(), any(), any()) }
                verify(exactly = 0) { fixture.lifecycle.sealAudio(any(), any(), any(), any(), any(), any()) }
            }
        }

        // 전사와 화자 분리가 **같은 회의 축**을 내는지 본다 (실시간-전사-장애복구 분석/05 A).
        //
        // 전사는 업체가 **받은 바이트로 센** `start_ms` 에서, 화자 분리는 `audio_objects` 의
        // `capture_start_samples` 에서 회의 축을 만든다(MergePlanFactory). 조각마다 발화 하나를 만들고,
        // 가짜 업체는 그 조각의 첫 바이트가 자기 스트림에서 몇 ms 째였는지를 토큰에 싣는다 — 실제 업체가
        // 세는 방식이다. 그 발화의 시각이 합본에서 같은 샘플의 시각과 같아야 화자 라벨이 제 발화에 붙는다.
        describe("회의 축은") {
            val captureBase = 480_000L

            fun frameOf(seq: Int) = ByteArray(frameBytes).also {
                it[0] = (seq shr 8).toByte()
                it[1] = seq.toByte()
            }

            fun seqOf(audio: ByteArray) = ((audio[0].toInt() and 0xFF) shl 8) or (audio[1].toInt() and 0xFF)

            class AxisProbe(val fixture: Fixture) {
                val captureOf = java.util.concurrent.ConcurrentHashMap<Int, Long>()

                /** S3 에 올라간 전부. 채점기가 접두사 아래 `.pcm` 을 전부 읽는 것과 같다. */
                val stored = CopyOnWriteArrayList<AudioObject>()

                /** DB 에 남은 행. 인스턴스마다 올린 것을 줄에 두었다가 `retryPendingRows` 에서 옮긴다. */
                val rows = CopyOnWriteArrayList<AudioObject>()
                val uploaded = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
                val segments = CopyOnWriteArrayList<com.heymoa.transcription.domain.UtteranceAccumulator.Utterance>()
                val streams = CopyOnWriteArrayList<CopyOnWriteArrayList<Int>>()

                @Volatile
                var failOnceAt: Int? = null

                /** 업체가 [failOnceAt] 에서 죽기 전에 기다린다. 줄에 설 조각이 다 오기 전에 죽으면 따라잡기가 자르는 자리가 흔들린다. */
                val failGate = CountDownLatch(1)

                /** `transcription_sessions.capture_origin_samples`. 인스턴스들이 같은 행을 본다. */
                val storedOrigin = java.util.concurrent.atomic.AtomicReference<Long?>()

                fun send(seq: Int, capture: Long, socketId: String = "socket-1", on: Fixture = fixture) {
                    captureOf[seq] = capture
                    on.handler.receiveAudio(sessionId, socketId, seq, capture, frameOf(seq))
                }

                /**
                 * `audio_objects` 행으로 합본 계획을 세우고 발화마다 두 축을 대조한다. 합본 좌표는 브라우저가
                 * 찍은 캡처 좌표와도 같아야 한다 — 둘이 같이 틀리면 대조만으로는 안 보인다.
                 */
                fun assertAligned(lost: Set<Int> = emptySet(), onCapture: Boolean = true) {
                    val session = mockk<com.heymoa.transcription.domain.TranscriptionSession>()
                    every { session.id } returns sessionId
                    every { session.noteOffsetMs } returns 0L
                    every { session.captureOriginSamples } returns storedOrigin.get()
                    val sessions = mockk<TranscriptionSessionRepository>()
                    every { sessions.findAllByNoteIdOrderByStartedAt(noteId) } returns listOf(session)
                    val objects = mockk<AudioObjectRepository>()
                    // 조회는 겹친 부착의 것까지 다 준다. 고르는 것은 MergePlanFactory 다
                    every { objects.findAllByNoteIdOrderByCapture(noteId) } returns
                        stored.sortedBy { it.captureStartSamples }
                    val plan = checkNotNull(MergePlanFactory(sessions, objects).of(noteId))

                    // 합본을 실제로 이어 붙여 조각마다 합본 위치를 찾는다. 오브젝트를 열어 보는 것이다
                    val mergedAt = mutableMapOf<Int, Long>()
                    val mergedSeqs = mutableListOf<Int>()
                    var merged = 0L
                    plan.parts.single().pieces.forEach { piece ->
                        val audio = uploaded.getValue(piece.s3Key).copyOfRange(
                            (piece.offsetSamples * 2).toInt(),
                            ((piece.offsetSamples + piece.samples) * 2).toInt(),
                        )
                        for (offset in audio.indices step frameBytes) {
                            val seq = seqOf(audio.copyOfRange(offset, offset + 2))
                            mergedSeqs += seq
                            mergedAt[seq] = merged + offset / 2
                        }
                        merged += piece.samples
                    }

                    // 보낸 조각은 [lost] 말고 전부, 한 번씩, 브라우저가 찍은 자리에 있어야 한다
                    mergedSeqs.sorted() shouldContainExactly (captureOf.keys - lost).sorted()
                    if (!onCapture) {
                        // 원점이 캡처 0번이 아니어도 두 축은 같아야 한다
                        segments.forEach { segment ->
                            val seq = segment.text.removePrefix("f").toInt()
                            withClue("f$seq") {
                                segment.startedAtMs shouldBe plan.toMeetingMs(mergedAt.getValue(seq))
                            }
                        }
                        return
                    }
                    captureOf.filterKeys { it !in lost }.forEach { (seq, capture) ->
                        withClue("c$seq") {
                            plan.toMeetingMs(mergedAt.getValue(seq)) shouldBe
                                (capture - captureBase) / 16
                        }
                    }

                    // 합본에 없는 조각의 발화도 같은 축이어야 한다 — 옆 발화의 화자 구간이 그 축에 선다
                    segments.forEach { segment ->
                        val seq = segment.text.removePrefix("f").toInt()
                        val captureMs = (captureOf.getValue(seq) - captureBase) / 16
                        withClue("f$seq") {
                            mergedAt[seq]?.let { plan.toMeetingMs(it) shouldBe captureMs }
                            kotlin.math.abs(segment.startedAtMs - captureMs) shouldBeLessThan 100L
                        }
                    }
                }
            }

            /** 같은 S3·DB·업체를 보는 서버 인스턴스 하나를 붙인다. 올린 행은 그 인스턴스의 줄에 선다. */
            fun AxisProbe.wire(fixture: Fixture) {
                val probe = this
                val staged = CopyOnWriteArrayList<AudioObject>()
                every { fixture.ingest.retryPendingRows() } answers {
                    probe.rows += staged
                    staged.clear()
                }
                every { fixture.lifecycle.fixCaptureOrigin(sessionId, any()) } answers {
                    probe.storedOrigin.updateAndGet { it ?: secondArg() }!!
                }
                every { fixture.ingest.newBuffer() } answers {
                    SessionAudioBuffer(1_000_000, Duration.ofSeconds(5))
                }
                every { fixture.ingest.put(noteId, sessionId, any(), any()) } answers {
                    val epoch = arg<Int>(2)
                    val pending = arg<SessionAudioBuffer.PendingObject>(3)
                    val row = AudioObject.create(
                        transcriptionSessionId = sessionId,
                        objectSeq = probe.stored.size,
                        s3Key = "$epoch-${pending.firstChunkSeq}.pcm",
                        bytes = pending.audio.size.toLong(),
                        checksum = "c",
                        firstChunkSeq = pending.firstChunkSeq,
                        lastChunkSeq = pending.lastChunkSeq,
                        captureStartSamples = pending.captureStartSamples,
                        epoch = epoch,
                    )
                    probe.uploaded[row.s3Key] = pending.audio
                    probe.stored += row
                    staged += row
                    true
                }
                every { fixture.persistence(any()) } answers {
                    val command = firstArg<PersistTranscriptSegmentCommand>()
                    probe.segments += command.utterance
                    TranscriptSegmentResult(
                        segmentId = "0HZX2K7M9Q4A1",
                        transcriptionSessionId = command.sessionId,
                        sequence = 1,
                        text = command.utterance.text,
                        startedAtMs = command.utterance.startedAtMs,
                        endedAtMs = command.utterance.endedAtMs,
                    )
                }
                every { fixture.client.connect(any(), any(), any()) } answers {
                    val respond = thirdArg<(SonioxRealtimeTranscriptionEvent) -> Unit>()
                    val log = CopyOnWriteArrayList<Int>()
                    probe.streams += log
                    var received = 0L
                    mockk<SonioxRealtimeTranscriptionConnection>(relaxed = true).also { connection ->
                        // 받은 조각마다 곧바로 답한다. 업체는 이 스트림이 받은 바이트로 시각을 센다
                        every { connection.sendAudio(any()) } answers {
                            val audio = firstArg<ByteArray>()
                            val seq = seqOf(audio)
                            if (seq == probe.failOnceAt) {
                                probe.failOnceAt = null
                                probe.failGate.await(5, TimeUnit.SECONDS)
                                throw SonioxRealtimeTranscriptionException.Connection("업체 소켓이 죽었다")
                            }
                            val ms = received / 32
                            received += audio.size
                            log += seq
                            respond(
                                SonioxRealtimeTranscriptionEvent.Tokens(
                                    listOf(
                                        SonioxRealtimeTranscriptionEvent.Token("f$seq", ms, ms + 100, true, null, null),
                                        SonioxRealtimeTranscriptionEvent.Token(
                                            SonioxRealtimeTranscriptionEvent.Token.END_MARKER,
                                            ms + 100,
                                            ms + 100,
                                            true,
                                            null,
                                            null,
                                        ),
                                    ),
                                ),
                            )
                        }
                        every { connection.finish() } answers { respond(SonioxRealtimeTranscriptionEvent.Finished) }
                    }
                }
            }

            fun probe(waits: TranscriptionWaits = periodsShortened): AxisProbe {
                val fixture = fixture(flushBytes = 1_000_000, waits = waits)
                return AxisProbe(fixture).also {
                    it.wire(fixture)
                    fixture.attach()
                }
            }

            it("부착 셋이 조각 번호를 연쇄로 겹쳐 올려도 합본은 모든 조각을 정확히 한 번 브라우저 자리에 놓는다") {
                val probe = AxisProbe(fixture())
                fun upload(epoch: Int, seqs: IntRange) {
                    val audio = seqs.map(::frameOf).reduce(ByteArray::plus)
                    val row = AudioObject.create(
                        transcriptionSessionId = sessionId,
                        objectSeq = seqs.first,
                        s3Key = "$epoch-${seqs.first}.pcm",
                        bytes = audio.size.toLong(),
                        checksum = "c",
                        firstChunkSeq = seqs.first,
                        lastChunkSeq = seqs.last,
                        captureStartSamples = captureBase + seqs.first * 1_600L,
                        epoch = epoch,
                    )
                    probe.uploaded[row.s3Key] = audio
                    probe.stored += row
                }
                (0..59).forEach { probe.captureOf[it] = captureBase + it * 1_600L }

                upload(1, 0..29)
                upload(2, 0..49)
                upload(3, 30..59)

                probe.assertAligned()
            }

            it("캡처 구멍 뒤의 발화도 합본과 같은 시각을 받는다") {
                listOf(1L, 160L, 1_600L, 3_199L, 16_000L, 48_000L).forEach { hole ->
                    withClue("구멍 ${hole}샘플") {
                        val probe = probe()
                        var capture = captureBase
                        repeat(20) { seq ->
                            if (seq == 10) capture += hole
                            probe.send(seq, capture)
                            capture += 1_600
                        }

                        probe.fixture.handler.stop(sessionId, "socket-1", 19)
                        probe.assertAligned()

                        probe.segments.map { it.text } shouldContain "f15"
                    }
                }
            }

            it("업체 재연결로 앞을 버리고 캡처 구멍과 재전송까지 겹쳐도 발화가 합본과 100ms 안에 맞는다") {
                val probe = probe()
                var capture = captureBase
                fun next(seq: Int): Long {
                    // 한 조각 빠짐(100ms), 3초 멈춤, 끊긴 동안의 0.5초와 한 조각, 다시 붙기 직전의 1초
                    capture += when (seq) {
                        20, 110 -> 1_600L
                        40 -> 48_000L
                        96 -> 8_000L
                        130 -> 16_000L
                        else -> 0L
                    }
                    return capture.also { capture += 1_600 }
                }
                // 업체가 50번에서 끊긴다. 백오프(1초) 동안 7초치가 줄에 서고, 새 스트림에는 마지막 3초만 간다.
                // 붙어 있어도 줄이 3초를 넘으면 잘리므로(따라잡기) 실제처럼 줄이 빠진 뒤에 다음 묶음을 흘린다
                probe.failOnceAt = 50
                probe.send(0, next(0))
                eventually { probe.streams.isNotEmpty() }
                (1..39).forEach { probe.send(it, next(it)) }
                eventually { probe.streams[0].contains(39) }
                (40..49).forEach { probe.send(it, next(it)) }
                eventually { probe.streams[0].contains(49) }
                (50..119).forEach { probe.send(it, next(it)) }
                probe.failGate.countDown()
                eventually { probe.streams.size == 2 && probe.streams[1].contains(119) }
                (120..139).forEach { probe.send(it, next(it)) }
                eventually { probe.streams[1].contains(139) }

                // 소켓이 끊겼다가 같은 세션에 다시 붙는다. 행이 129번까지만 남았다고 답하고(오브젝트 경계),
                // 브라우저는 그 다음부터 **원래 captureSamples 를 단 채로** 다시 보낸다. 옛 스트림이 이미
                // 전사한 구간을 새 스트림이 한 번 더 듣는다
                probe.fixture.handler.detach(sessionId, "socket-1")
                eventually { probe.stored.any { it.lastChunkSeq == 139 } }
                every { probe.fixture.lifecycle.attach(userId, sessionId, any()) } returns
                    AttachedTranscriptionSession(sessionId, noteId, 2, 0, 129, captureBase)
                probe.fixture.attach("socket-2")
                (120..139).forEach { probe.send(it, probe.captureOf.getValue(it), "socket-2") }
                capture = probe.captureOf.getValue(139) + 1_600 + 16_000
                (140..149).forEach { probe.send(it, next(it), "socket-2") }
                probe.fixture.handler.stop(sessionId, "socket-2", 149)

                probe.assertAligned()

                probe.streams.size shouldBe 3
                val texts = probe.segments.map { it.text }
                texts shouldContainAll listOf("f25", "f45", "f100", "f125", "f135", "f145")
                texts shouldNotContain "f60"
            }

            // web e721c8b: 다시 붙으면 실시간 조각이 먼저, 밀린 조각이 남는 대역으로 뒤따른다(실시간 하나에 밀린 것 둘).
            // 밀린 조각은 S3 에만 간다(분석/05 A 원칙 4). 업체 스트림은 번호가 오르는 조각만 받아야 시계가 안 흔들린다
            it("다시 붙어 실시간이 먼저 오고 밀린 조각이 뒤따라도 합본은 캡처 자리 그대로이고 업체는 실시간만 듣는다") {
                val probe = probe()
                var capture = captureBase
                fun next(seq: Int): Long {
                    // 행이 29번까지만 남은 오브젝트 경계, 끊긴 동안 브라우저 버퍼가 멈춘 2초, 실시간 줄의 한 조각 빠짐
                    capture += when (seq) {
                        30, 95 -> 1_600L
                        70 -> 32_000L
                        else -> 0L
                    }
                    return capture.also { capture += 1_600 }
                }
                // 한꺼번에 넣으면 부하 중 갈래가 밀려 3초 넘은 앞쪽(f25)을 따라잡기가 버린다(D-09)
                (0..29).forEach { probe.send(it, next(it)) }
                eventually { probe.streams.firstOrNull()?.contains(29) == true }
                (30..59).forEach { probe.send(it, next(it)) }
                eventually { probe.streams.firstOrNull()?.contains(59) == true }
                probe.fixture.handler.detach(sessionId, "socket-1")
                eventually { probe.stored.any { it.lastChunkSeq == 59 } }
                // 끊긴 동안 쌓인 조각. 브라우저는 ACK 받은 29번 다음부터 들고 있다
                (60..89).forEach { probe.captureOf[it] = next(it) }
                every { probe.fixture.lifecycle.attach(userId, sessionId, any()) } returns
                    AttachedTranscriptionSession(sessionId, noteId, 2, 0, 29, captureBase)

                probe.fixture.attach("socket-2", resendFromSeq = 30)
                val backlog = ArrayDeque((30..89).toList())
                (90..119).forEach { live ->
                    probe.send(live, next(live), "socket-2")
                    repeat(2) {
                        backlog.removeFirstOrNull()?.let { probe.send(it, probe.captureOf.getValue(it), "socket-2") }
                    }
                }
                probe.fixture.handler.stop(sessionId, "socket-2", 119)

                probe.assertAligned()
                val heard = probe.streams.last()
                heard shouldContainExactly (90..119).toList()
                probe.segments.map { it.text } shouldContainAll listOf("f25", "f45", "f94", "f95", "f119")
            }

            // 행이 하나도 안 남았을 때(첫 flush 전에 끊김) 원점은 이 부착이 받은 것에서 정한다. 먼저 온 실시간 조각을
            // 원점으로 잡으면 그 뒤 발화가 밀린 길이만큼 앞당겨진다. 밀린 조각이 오기 전의 발화는 여전히 틀린다(남은 위험)
            it("행이 없을 때 원점은 먼저 온 실시간 조각이 아니라 받은 것 중 가장 앞 캡처다") {
                val probe = probe()
                probe.fixture.handler.detach(sessionId, "socket-1")
                every { probe.fixture.lifecycle.attach(userId, sessionId, any()) } returns
                    AttachedTranscriptionSession(sessionId, noteId, 2, 0, -1, null)
                probe.fixture.attach("socket-2", resendFromSeq = 0)

                probe.send(5, captureBase + 5 * 1_600L, "socket-2")
                (0..4).forEach { probe.send(it, captureBase + it * 1_600L, "socket-2") }
                probe.send(6, captureBase + 6 * 1_600L, "socket-2")
                probe.fixture.handler.stop(sessionId, "socket-2", 6)

                probe.segments.single { it.text == "f6" }.startedAtMs shouldBe 600
            }

            // 원점은 한 번 적히면 안 바뀐다. 그래서 브라우저가 가진 가장 앞 조각이 오기 전에 온 실시간 조각으로 정하지 않는다
            it("행에 원점이 없을 때 실시간이 먼저 오면 밀린 첫 조각으로 원점을 적는다") {
                val probe = probe()
                probe.fixture.handler.detach(sessionId, "socket-1")
                every { probe.fixture.lifecycle.attach(userId, sessionId, any()) } returns
                    AttachedTranscriptionSession(sessionId, noteId, 2, 0, -1, null)
                probe.fixture.attach("socket-2", resendFromSeq = 0)

                probe.send(5, captureBase + 5 * 1_600L, "socket-2")
                (0..4).forEach { probe.send(it, captureBase + it * 1_600L, "socket-2") }
                (6..9).forEach { probe.send(it, captureBase + it * 1_600L, "socket-2") }
                probe.fixture.handler.stop(sessionId, "socket-2", 9)

                probe.assertAligned()
                probe.storedOrigin.get() shouldBe captureBase
                probe.segments.map { it.text } shouldContainAll listOf("f5", "f9")
            }

            // codex APP-693 #4. 원점을 적는 동안 든 조각이 있는데 stop 이 업체 갈래를 먼저 닫아, 풀려난 조각을 갈래가 거절했다
            it("원점을 정하는 중에 stop 이 와도 든 조각을 업체에 보낸 뒤 닫는다") {
                val probe = probe()
                probe.fixture.handler.detach(sessionId, "socket-1")
                every { probe.fixture.lifecycle.attach(userId, sessionId, any()) } returns
                    AttachedTranscriptionSession(sessionId, noteId, 2, 0, -1, null)
                val storing = CountDownLatch(1)
                every { probe.fixture.lifecycle.fixCaptureOrigin(sessionId, any()) } answers {
                    storing.await(5, TimeUnit.SECONDS)
                    probe.storedOrigin.updateAndGet { it ?: secondArg() }!!
                }
                probe.fixture.attach("socket-2", resendFromSeq = 0)

                probe.send(5, captureBase + 5 * 1_600L, "socket-2")
                (0..4).forEach { probe.send(it, captureBase + it * 1_600L, "socket-2") }
                (6..9).forEach { probe.send(it, captureBase + it * 1_600L, "socket-2") }
                verify(timeout = 2_000) { probe.fixture.lifecycle.fixCaptureOrigin(sessionId, any()) }
                val stopping = Thread.ofVirtual().start { probe.fixture.handler.stop(sessionId, "socket-2", 9) }
                // S3 마무리(폴링 10ms)가 끝나 업체 갈래를 닫을 자리까지 가게 둔다
                Thread.sleep(300)
                stopping.isAlive shouldBe true
                storing.countDown()

                stopping.join(Duration.ofSeconds(10)) shouldBe true
                probe.segments.map { it.text } shouldContainAll listOf("f5", "f9")
            }

            // codex APP-693 2차 #2. 첫 조각의 원점을 받는 스레드에서 적는 동안 드레인이 업체 갈래를 먼저 닫아 그 조각이 NOT_SENT 가 됐다
            it("첫 조각의 원점을 적는 중에 드레인이 와도 그 조각을 업체에 보낸 뒤 닫는다") {
                val probe = probe()
                val storing = CountDownLatch(1)
                every { probe.fixture.lifecycle.fixCaptureOrigin(sessionId, any()) } answers {
                    storing.await(5, TimeUnit.SECONDS)
                    probe.storedOrigin.updateAndGet { it ?: secondArg() }!!
                }
                val receiving = Thread.ofVirtual().start { probe.send(0, captureBase) }
                verify(timeout = 2_000) { probe.fixture.lifecycle.fixCaptureOrigin(sessionId, any()) }
                val draining = Thread.ofVirtual().start { probe.fixture.handler.drainAll(drainWithin) }
                Thread.sleep(300)
                draining.isAlive shouldBe true
                storing.countDown()

                receiving.join(Duration.ofSeconds(10)) shouldBe true
                draining.join(Duration.ofSeconds(20)) shouldBe true
                probe.segments.map { it.text } shouldContain "f0"
                probe.fixture.gaps shouldBe emptyList()
            }

            // codex APP-693 #1. 원점을 행에 못 적은 부착이 그 값으로 계속 세는데, 다음 부착은 남은 첫 오브젝트로 다른 원점을 적었다
            it("원점을 행에 못 적었으면 리스를 밀 때 같은 값으로 다시 적는다") {
                val probe = probe()
                every { probe.fixture.lifecycle.fixCaptureOrigin(sessionId, any()) } throws
                    CannotCreateTransactionException("db down")
                probe.send(0, captureBase)
                probe.send(1, captureBase + 1_600L)
                probe.storedOrigin.get() shouldBe null
                every { probe.fixture.lifecycle.fixCaptureOrigin(sessionId, any()) } answers {
                    probe.storedOrigin.updateAndGet { it ?: secondArg() }!!
                }

                probe.fixture.handler.renewLeases()

                eventually { probe.storedOrigin.get() == captureBase }
            }

            // APP-693 ②. 행에 원점이 없고(PRO-51 전 서버가 연 세션) 밀린 첫 조각이 보류 상한보다 늦게 왔다. 전사는 30번으로 원점을
            // 정해 발화를 냈다가 0번이 오자 원점을 옮겼고, 합본은 S3 에 남은 0번에서 셌다 — 같은 소리가 두 축에서 3초 갈렸다
            it("밀린 첫 조각이 원점 보류보다 늦게 와도 발화와 화자 구간이 같은 회의 축에 선다") {
                val probe = probe(periodsShortened.copy(originChunkWait = Duration.ofMillis(200)))
                probe.fixture.handler.detach(sessionId, "socket-1")
                every { probe.fixture.lifecycle.attach(userId, sessionId, any()) } returns
                    AttachedTranscriptionSession(sessionId, noteId, 2, 0, -1, null, transcribedThroughMs = 3_000)
                probe.fixture.attach("socket-2", resendFromSeq = 0)
                fun send(seqs: IntRange) = seqs.forEach { probe.send(it, captureBase + it * 1_600L, "socket-2") }

                send(30..89)
                // 업체는 원점이 정해진 뒤에야 듣는다. 0번이 안 오니 보류 상한을 넘겨야 정해진다
                eventually { probe.streams.lastOrNull()?.contains(89) == true }
                send(0..29)
                send(90..99)
                probe.fixture.handler.stop(sessionId, "socket-2", 99)

                probe.assertAligned(onCapture = false)
                probe.segments.map { it.text } shouldContainAll listOf("f60", "f95")
            }

            // APP-693 ①. 첫 서버가 0~29번을 전사했지만 S3 에 못 올리고 죽었고, 브라우저는 앞 20조각을 이미 지웠다. 합본의 첫 조각이
            // 20번이 되어 화자 구간이 2초 앞당겨졌다 — 전사는 0번을 원점으로 이미 저장했다
            it("첫 조각들이 전사된 뒤 S3 에 끝내 안 남아도 발화와 화자 구간이 같은 회의 축에 선다") {
                val probe = probe()
                every { probe.fixture.ingest.put(noteId, sessionId, any(), any()) } returns false
                probe.send(0, captureBase)
                eventually { probe.streams.isNotEmpty() }
                (1..29).forEach { probe.send(it, captureBase + it * 1_600L) }
                eventually { probe.streams.first().contains(29) }
                probe.fixture.handler.detach(sessionId, "socket-1")
                eventually { probe.segments.size == 30 }

                val other = fixture(flushBytes = 1_000_000).also { probe.wire(it) }
                every { other.lifecycle.attach(userId, sessionId, any()) } answers {
                    AttachedTranscriptionSession(
                        sessionId,
                        noteId,
                        epoch = 2,
                        noteOffsetMs = 0,
                        durableThroughSeq = ChunkSeqCoverage.throughSeqOf(probe.rows),
                        captureOriginSamples = probe.storedOrigin.get(),
                        transcribedThroughMs = probe.segments.maxOf { it.endedAtMs },
                    )
                }
                every { other.ingest.captureOriginSamples(sessionId) } answers {
                    probe.rows.minOfOrNull { it.captureStartSamples }
                }
                other.attach("socket-2", resendFromSeq = 20)
                (20..49).forEach { probe.send(it, captureBase + it * 1_600L, "socket-2", other) }
                other.handler.stop(sessionId, "socket-2", 49)

                probe.stored.minOf { it.firstChunkSeq } shouldBe 20
                probe.assertAligned(lost = (0..19).toSet())
                probe.segments.map { it.text } shouldContainAll listOf("f0", "f25", "f45")
            }

            // 실측(망 전환 재현): 망 전환 RST 뒤 옛 인스턴스가 꼬리(408..417)를 올리고 1초 뒤
            // 브라우저가 다른 인스턴스에 붙었는데 그 행이 아직 없어 durable 이 407 이었다. 브라우저가 다시 보낸 10조각이
            // 다른 키로 S3 에 한 번 더, 업체에도 한 번 더 가서 S3·전사가 둘 다 10조각씩 두 번 남았다
            it("다른 인스턴스로 다시 붙어 이미 올린 번호를 다시 보내도 S3 와 전사에 한 번씩만 남는다") {
                val probe = probe()
                var capture = captureBase
                fun next(seq: Int): Long {
                    // 30 에서 오브젝트가 끊겨 29 까지 ACK 가 나갔다. 30..39 는 끊김을 안 뒤에 올라간다
                    if (seq == 30) capture += 1_600
                    return capture.also { capture += 1_600 }
                }
                // 줄이 3초를 넘으면 따라잡기로 앞이 잘린다. 실제처럼 열린 뒤에, 줄이 빠진 뒤에 흘린다
                probe.send(0, next(0))
                eventually { probe.streams.isNotEmpty() }
                (1..29).forEach { probe.send(it, next(it)) }
                eventually { probe.streams.first().contains(29) }
                (30..39).forEach { probe.send(it, next(it)) }
                eventually { probe.streams.first().contains(39) }
                probe.fixture.handler.detach(sessionId, "socket-1")
                eventually { probe.stored.any { it.lastChunkSeq == 39 } }
                Thread.sleep(200)

                val other = fixture(flushBytes = 1_000_000).also { probe.wire(it) }
                every { other.lifecycle.attach(userId, sessionId, any()) } answers {
                    val through = ChunkSeqCoverage.throughSeqOf(probe.rows)
                    AttachedTranscriptionSession(sessionId, noteId, 2, 0, through, captureBase)
                }
                // 브라우저는 옛 소켓에서 ACK 29 까지만 받았다
                other.attach("socket-2", resendFromSeq = 30)
                (30..39).forEach { probe.send(it, probe.captureOf.getValue(it), "socket-2", other) }
                (40..49).forEach { probe.send(it, next(it), "socket-2", other) }
                other.handler.stop(sessionId, "socket-2", 49)

                probe.stored.flatMap { it.firstChunkSeq..it.lastChunkSeq }.sorted() shouldContainExactly
                    (0..49).toList()
                probe.segments.map { it.text }.sorted() shouldContainExactly (0..49).map { "f$it" }.sorted()
                probe.assertAligned()
            }
        }

        describe("지표는") {
            // SLO 재부착 끊김 ≤3초. 대시보드가 부착 줄의 disconnectedMs 를 regexp 로 뽑던 값이다
            it("다시 붙으면 브라우저가 알린 끊김을 까닭별로 재고 첫 부착은 끊김이 아니라 안 잰다") {
                MeterCapture().use { meters ->
                    fixture().attach(report = ReconnectReport.INITIAL)
                    fixture().attach(report = ReconnectReport(ReconnectReason.SOCKET_CLOSED, 1_200, 7))

                    meters.timerCount("transcription.reattach.gap", "reason", "initial") shouldBe 0
                    meters.timerCount("transcription.reattach.gap", "reason", "socket_closed") shouldBe 1
                    meters.timerTotalMs("transcription.reattach.gap", "reason", "socket_closed") shouldBe 1_200.0
                }
            }

            it("다시 붙었는데 끊김을 안 알렸으면 0 으로 재지 않는다") {
                MeterCapture().use { meters ->
                    fixture().attach(report = ReconnectReport(ReconnectReason.SERVER_REATTACH, null, null))

                    meters.timerCount("transcription.reattach.gap", "reason", "server_reattach") shouldBe 0
                }
            }

            // td:44 드레인 재부착은 소켓을 살린 채 옮기라고 해 브라우저가 알린 끊김이 늘 0 이었다. 사용자는 1.0초를 기다렸다 —
            // 새 소켓을 열고 이 서버가 대조·부착을 마쳐 connected 를 낼 때까지다
            it("재부착 체감 시간은 브라우저가 알린 끊김에 이 서버에서 소켓이 열린 뒤 connected 까지를 더한다") {
                MeterCapture().use { meters ->
                    val clock = MutableClock()
                    val now = clock.instant()
                    fixture(clock = clock).attach(
                        report = ReconnectReport(ReconnectReason.SERVER_REATTACH, 0, 0, now.minusMillis(800)),
                    )
                    fixture(clock = clock).attach(
                        report = ReconnectReport(ReconnectReason.SOCKET_CLOSED, 1_200, 7, now.minusMillis(300)),
                    )

                    meters.timerCount("transcription.reattach.duration", "reason", "server_reattach") shouldBe 1
                    meters.timerTotalMs("transcription.reattach.duration", "reason", "server_reattach") shouldBe 800.0
                    meters.timerTotalMs("transcription.reattach.duration", "reason", "socket_closed") shouldBe 1_500.0
                    meters.timerTotalMs("transcription.reattach.gap", "reason", "server_reattach") shouldBe 0.0
                }
            }

            // 타이머는 첫 기록에서 계열이 태어나 새 태스크의 첫 재부착을 increase() 가 못 센다. SLO 비율은 0 으로 미리 낸 카운터로 본다
            it("재부착 체감 시간이 3초 안이면 SLO 를 지킨 것으로, 넘으면 놓친 것으로 센다") {
                MeterCapture().use { meters ->
                    val clock = MutableClock()
                    val now = clock.instant()
                    fixture(clock = clock).attach(
                        report = ReconnectReport(ReconnectReason.SERVER_REATTACH, 0, 0, now.minusMillis(3_000)),
                    )
                    fixture(clock = clock).attach(
                        report = ReconnectReport(ReconnectReason.SERVER_REATTACH, 2_000, 0, now.minusMillis(1_001)),
                    )

                    meters.counter(
                        "transcription.reattach.completed",
                        "reason",
                        "server_reattach",
                        "slo",
                        "met",
                    ) shouldBe
                        1.0
                    meters.counter(
                        "transcription.reattach.completed",
                        "reason",
                        "server_reattach",
                        "slo",
                        "missed",
                    ) shouldBe
                        1.0
                }
            }

            it("connected 를 못 보낸 부착은 재부착을 마친 것으로 안 센다") {
                MeterCapture().use { meters ->
                    val clock = MutableClock()
                    val sink = object : TranscriptionAttachmentSink {
                        override fun emit(event: TranscriptionStreamEvent) {
                            if (event is TranscriptionStreamEvent.Connected) error("소켓이 닫혔다")
                        }

                        override fun close() = Unit
                    }
                    fixture(clock = clock).handler.attach(
                        userId,
                        sessionId,
                        null,
                        null,
                        "socket-1",
                        sink,
                        ReconnectReport(ReconnectReason.SOCKET_CLOSED, 1_000, 0, clock.instant().minusMillis(200)),
                    )

                    meters.timerCount("transcription.reattach.duration", "reason", "socket_closed") shouldBe 0
                    meters.counter("transcription.reattach.completed", "reason", "socket_closed", "slo", "met") shouldBe
                        0.0
                }
            }

            it("첫 부착과 끊김을 안 알린 재부착과 돌려보낸 부착은 재부착 체감 시간을 재지 않는다") {
                MeterCapture().use { meters ->
                    val clock = MutableClock()
                    val opened = clock.instant().minusMillis(500)
                    fixture(clock = clock).attach(
                        report = ReconnectReport(ReconnectReason.INITIAL, null, null, opened),
                    )
                    fixture(clock = clock).attach(
                        report = ReconnectReport(ReconnectReason.NO_RECEIVE, null, null, opened),
                    )
                    val draining = fixture(clock = clock)
                    draining.handler.drainAll(drainWithin)
                    draining.attach(report = ReconnectReport(ReconnectReason.SERVER_REATTACH, 0, 0, opened))

                    ReconnectReason.entries.sumOf {
                        meters.timerCount("transcription.reattach.duration", "reason", it.wire)
                    } shouldBe 0
                }
            }

            it("밀린 조각을 업체로 안 보낸 구간을 공백 종류별 밀리초로 센다") {
                MeterCapture().use { meters ->
                    val fixture = fixture()
                    fixture.attach()

                    fixture.frame(0)
                    fixture.frame(2)
                    fixture.frame(1)

                    meters.counter("transcription.gap.duration", "kind", "not_sent") shouldBe 100.0
                }
            }

            // 옛 지표는 부착 뒤 경과를 재서 운영에서 1.1시간이 찍혔다. 말이 끝난 소리가 서버에 들어온 뒤 확정 행이 되기까지다.
            // 다음 조각이 망에서 늦게 와도 앞 발화의 지연이 줄어들면 안 된다 (codex)
            it("확정 지연은 발화 끝 소리를 실은 조각이 들어온 뒤 저장까지다") {
                MeterCapture().use { meters ->
                    val fixture = fixture(attached = AttachedTranscriptionSession(sessionId, noteId, 2, 0, -1, 0))
                    fixture.attach()
                    Thread.sleep(300)
                    fixture.frame(0)
                    verify(timeout = 1_000) { fixture.connection.sendAudio(any()) }
                    Thread.sleep(500)
                    fixture.frame(1)

                    fixture.onProvider.captured(
                        SonioxRealtimeTranscriptionEvent.Tokens(
                            listOf(
                                SonioxRealtimeTranscriptionEvent.Token("안녕", 0, 100, true, null, null),
                                SonioxRealtimeTranscriptionEvent.Token("<end>", 100, 100, true, null, null),
                            ),
                        ),
                    )

                    meters.timerCount("transcription.final.latency") shouldBe 1
                    // 소리 끝(100ms)을 실은 0번 조각은 500ms 전에 들어왔다. 부착 뒤 경과(800ms+)도, 1번 조각 뒤(0ms)도 아니다
                    meters.timerTotalMs("transcription.final.latency").toLong() shouldBeInRange 500L..700L
                }
            }
        }
    })

private class MutableClock(@Volatile var now: Instant = Instant.parse("2026-09-26T00:00:00Z")) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId?): Clock = this

    override fun instant(): Instant = now
}

private infix fun Duration.shouldBeLessThan(other: Duration) {
    check(this < other) { "$this 가 $other 보다 작아야 합니다." }
}
