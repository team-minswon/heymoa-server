package com.heymoa.transcription.application

import com.heymoa.diarization.application.MergePlanFactory
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.application.dto.AttachedTranscriptionSession
import com.heymoa.transcription.application.dto.LeaseState
import com.heymoa.transcription.application.dto.PersistTranscriptSegmentCommand
import com.heymoa.transcription.application.dto.SealCause
import com.heymoa.transcription.application.dto.TranscriptSegmentResult
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.ChunkSeqCoverage
import com.heymoa.transcription.domain.SessionAudioBuffer
import com.heymoa.transcription.domain.TranscriptToken
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionConnection
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionEvent
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionException
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.longs.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.springframework.transaction.CannotCreateTransactionException
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

internal class TranscriptionStreamHandlerMeetingAxisTest :
    TranscriptionStreamHandlerSpec({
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
                verify {
                    fixture.lifecycle.sealAudio(sessionId, null, any(), any(), 1, any(), SealCause.PROTOCOL_ERROR)
                }
            }
        }
        describe("밀려난 부착의 프로토콜 오류는") {
            it("세션을 끝내지도 봉인하지도 않고 자기 부착만 끝낸다") {
                val fixture = fixture()
                val sink = fixture.attach()
                every { fixture.lifecycle.renewLease(sessionId, 1) } returns LeaseState.SUPERSEDED

                fixture.handler.receiveAudio(sessionId, "socket-1", 0, 0, byteArrayOf(0))

                sink.closed shouldBe true
                verify(exactly = 0) { fixture.lifecycle.interrupt(any(), any(), any()) }
                verify(exactly = 0) { fixture.lifecycle.sealAudio(any(), any(), any(), any(), any(), any(), any()) }
            }
        }

        describe("회의 축은") {
            val captureBase = 480_000L

            fun frameOf(seq: Int) = ByteArray(frameBytes).also {
                it[0] = (seq shr 8).toByte()
                it[1] = seq.toByte()
            }

            fun seqOf(audio: ByteArray) = ((audio[0].toInt() and 0xFF) shl 8) or (audio[1].toInt() and 0xFF)

            class AxisProbe(val fixture: Fixture) {
                val captureOf = java.util.concurrent.ConcurrentHashMap<Int, Long>()

                val stored = CopyOnWriteArrayList<AudioObject>()

                val rows = CopyOnWriteArrayList<AudioObject>()
                val uploaded = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
                val segments = CopyOnWriteArrayList<com.heymoa.transcription.domain.UtteranceAccumulator.Utterance>()
                val streams = CopyOnWriteArrayList<CopyOnWriteArrayList<Int>>()

                @Volatile
                var failOnceAt: Int? = null

                val failGate = CountDownLatch(1)

                val storedOrigin = java.util.concurrent.atomic.AtomicReference<Long?>()

                fun send(seq: Int, capture: Long, socketId: String = "socket-1", on: Fixture = fixture) {
                    captureOf[seq] = capture
                    on.handler.receiveAudio(sessionId, socketId, seq, capture, frameOf(seq))
                }

                fun assertAligned(lost: Set<Int> = emptySet(), onCapture: Boolean = true) {
                    val session = mockk<com.heymoa.transcription.domain.TranscriptionSession>()
                    every { session.id } returns sessionId
                    every { session.noteOffsetMs } returns 0L
                    every { session.captureOriginSamples } returns storedOrigin.get()
                    val sessions = mockk<TranscriptionSessionRepository>()
                    every { sessions.findAllByNoteIdOrderByStartedAt(noteId) } returns listOf(session)
                    val objects = mockk<AudioObjectRepository>()
                    every { objects.findAllByNoteIdOrderByCapture(noteId) } returns
                        stored.sortedBy { it.captureStartSamples }
                    val plan = checkNotNull(MergePlanFactory(sessions, objects).of(noteId))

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

                    mergedSeqs.sorted() shouldContainExactly (captureOf.keys - lost).sorted()
                    if (!onCapture) {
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
                every { fixture.client.connect(any(), any(), any(), any()) } answers {
                    val respond = arg<(SonioxRealtimeTranscriptionEvent) -> Unit>(3)
                    val log = CopyOnWriteArrayList<Int>()
                    probe.streams += log
                    var received = 0L
                    mockk<SonioxRealtimeTranscriptionConnection>(relaxed = true).also { connection ->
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
                                        TranscriptToken("f$seq", ms, ms + 100, true, null, null),
                                        TranscriptToken(
                                            TranscriptToken.END_MARKER,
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
                    capture += when (seq) {
                        20, 110 -> 1_600L
                        40 -> 48_000L
                        96 -> 8_000L
                        130 -> 16_000L
                        else -> 0L
                    }
                    return capture.also { capture += 1_600 }
                }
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

            it("다시 붙어 실시간이 먼저 오고 밀린 조각이 뒤따라도 합본은 캡처 자리 그대로이고 업체는 실시간만 듣는다") {
                val probe = probe()
                var capture = captureBase
                fun next(seq: Int): Long {
                    capture += when (seq) {
                        30, 95 -> 1_600L
                        70 -> 32_000L
                        else -> 0L
                    }
                    return capture.also { capture += 1_600 }
                }
                (0..29).forEach { probe.send(it, next(it)) }
                eventually { probe.streams.firstOrNull()?.contains(29) == true }
                (30..59).forEach { probe.send(it, next(it)) }
                eventually { probe.streams.firstOrNull()?.contains(59) == true }
                probe.fixture.handler.detach(sessionId, "socket-1")
                eventually { probe.stored.any { it.lastChunkSeq == 59 } }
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
                Thread.sleep(300)
                stopping.isAlive shouldBe true
                storing.countDown()

                stopping.join(Duration.ofSeconds(10)) shouldBe true
                probe.segments.map { it.text } shouldContainAll listOf("f5", "f9")
            }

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

            it("밀린 첫 조각이 원점 보류보다 늦게 와도 발화와 화자 구간이 같은 회의 축에 선다") {
                val probe = probe(periodsShortened.copy(originChunkWait = Duration.ofMillis(200)))
                probe.fixture.handler.detach(sessionId, "socket-1")
                every { probe.fixture.lifecycle.attach(userId, sessionId, any()) } returns
                    AttachedTranscriptionSession(sessionId, noteId, 2, 0, -1, null, transcribedThroughMs = 3_000)
                probe.fixture.attach("socket-2", resendFromSeq = 0)
                fun send(seqs: IntRange) = seqs.forEach { probe.send(it, captureBase + it * 1_600L, "socket-2") }

                send(30..89)
                eventually { probe.streams.lastOrNull()?.contains(89) == true }
                send(0..29)
                send(90..99)
                probe.fixture.handler.stop(sessionId, "socket-2", 99)

                probe.assertAligned(onCapture = false)
                probe.segments.map { it.text } shouldContainAll listOf("f60", "f95")
            }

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

            it("다른 인스턴스로 다시 붙어 이미 올린 번호를 다시 보내도 S3 와 전사에 한 번씩만 남는다") {
                val probe = probe()
                var capture = captureBase
                fun next(seq: Int): Long {
                    if (seq == 30) capture += 1_600
                    return capture.also { capture += 1_600 }
                }
                probe.send(0, next(0))
                eventually { probe.streams.isNotEmpty() }
                (1..29).forEach { probe.send(it, next(it)) }
                eventually { probe.streams.first().contains(29) }
                (30..39).forEach { probe.send(it, next(it)) }
                eventually { probe.streams.first().contains(39) }
                probe.fixture.handler.detach(sessionId, "socket-1")
                eventually { probe.rows.any { it.lastChunkSeq == 39 } }

                val other = fixture(flushBytes = 1_000_000).also { probe.wire(it) }
                every { other.lifecycle.attach(userId, sessionId, any()) } answers {
                    val through = ChunkSeqCoverage.throughSeqOf(probe.rows)
                    AttachedTranscriptionSession(sessionId, noteId, 2, 0, through, captureBase)
                }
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
    })
