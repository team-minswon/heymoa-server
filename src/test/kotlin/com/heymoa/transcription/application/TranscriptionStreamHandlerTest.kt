package com.heymoa.transcription.application

import ch.qos.logback.classic.Level
import com.heymoa.common.infra.Traffic
import com.heymoa.support.log.LogCapture
import com.heymoa.support.metrics.MeterCapture
import com.heymoa.transcription.application.dto.AttachedTranscriptionSession
import com.heymoa.transcription.application.dto.CompleteResult
import com.heymoa.transcription.application.dto.LeaseState
import com.heymoa.transcription.application.dto.PersistTranscriptSegmentCommand
import com.heymoa.transcription.application.dto.ReconnectReason
import com.heymoa.transcription.application.dto.ReconnectReport
import com.heymoa.transcription.application.dto.SealCause
import com.heymoa.transcription.application.dto.TranscriptSegmentResult
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.ChunkSeqCoverage
import com.heymoa.transcription.domain.SessionAudioBuffer
import com.heymoa.transcription.domain.TranscriptToken
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionConnection
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionEvent
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionException
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.longs.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import org.springframework.transaction.CannotCreateTransactionException
import org.springframework.util.unit.DataSize
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

internal class TranscriptionStreamHandlerTest :
    TranscriptionStreamHandlerSpec({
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
                    fixture.attach() to logs.of("부착 전 오디오 대조가 늦어 뒤로 미룹니다", Level.WARN)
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
                            TranscriptToken("안녕", 0, 400, true, null, null),
                            TranscriptToken("<end>", 400, 400, true, null, null),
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
                        logs.of("부착 전 오디오 대조가 늦어 뒤로 미룹니다", Level.WARN)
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
                            TranscriptToken("안녕", 0, 400, true, null, null),
                            TranscriptToken("<end>", 400, 400, true, null, null),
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
                            TranscriptToken("안녕", 0, 400, true, null, null),
                            TranscriptToken("<end>", 400, 400, true, null, null),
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
                            TranscriptToken("이어서", 0, 300, true, null, null),
                            TranscriptToken("<end>", 300, 300, true, null, null),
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
                    logs.of(event, Level.WARN) to logs.of(event, Level.ERROR)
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
                verify { fixture.lifecycle.sealAudio(sessionId, null, 0, 4_800, 1, 4_800, SealCause.ABANDONED) }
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
                verify {
                    fixture.lifecycle.sealAudio(
                        sessionId,
                        null,
                        any(),
                        any(),
                        1,
                        any(),
                        SealCause.ENDED_WHILE_RECORDING,
                    )
                }
            }

            it("회의가 다른 곳에서 끝났으면 리스 갱신에서 알아채고 봉인한 뒤 completed 를 보낸다") {
                val fixture = fixture(flushBytes = 1_000_000)
                val sink = fixture.attach()
                fixture.frame(0)
                every { fixture.lifecycle.renewLease(sessionId, 1) } returns LeaseState.CLOSED

                fixture.handler.renewLeases()

                eventually { sink.all<TranscriptionStreamEvent.Completed>().size == 1 }
                fixture.puts.size shouldBe 1
                verify { fixture.lifecycle.sealAudio(sessionId, null, 0, any(), 1, 0, SealCause.ABANDONED) }
                verify(exactly = 0) { fixture.lifecycle.interrupt(any(), any(), any()) }
                sink.closed shouldBe true
            }
        }

        // APP-755. 닫은 쪽(워치독·새 시작·회의 종료)이 센다. 접는 부착까지 세면 한 세션이 두 번 중단된다
        it("다른 곳에서 닫힌 세션을 접을 때는 중단을 세지 않는다") {
            MeterCapture().use { meters ->
                val fixture = fixture(flushBytes = 1_000_000)
                val sink = fixture.attach()
                fixture.frame(0)
                every { fixture.lifecycle.renewLease(sessionId, 1) } returns LeaseState.CLOSED

                fixture.handler.renewLeases()

                eventually { sink.closed }
                meters.counter("transcription.session.interrupted") shouldBe 0.0
            }
        }

        // APP-755. 부착 때 정한 traffic 이 그 부착의 SLI 계측에 모두 붙는다
        it("시험 트래픽으로 붙은 부착의 재부착·공백·완료는 traffic=test 로 센다") {
            MeterCapture().use { meters ->
                val clock = MutableClock()
                val fixture = fixture(
                    clock = clock,
                    attached = AttachedTranscriptionSession(
                        sessionId = sessionId,
                        noteId = noteId,
                        epoch = 1,
                        noteOffsetMs = 0,
                        durableThroughSeq = -1,
                        captureOriginSamples = null,
                        traffic = Traffic.TEST,
                    ),
                )
                fixture.attach(
                    report = ReconnectReport(ReconnectReason.SOCKET_CLOSED, 500, 0, clock.instant().minusMillis(100)),
                )
                fixture.frame(0)
                fixture.frame(2)
                fixture.frame(1)
                fixture.handler.stop(sessionId, "socket-1", finalChunkSeq = 2)

                meters.counter("transcription.reattach.completed", "traffic", "test") shouldBe 1.0
                meters.counter("transcription.gap.duration", "kind", "not_sent", "traffic", "test") shouldBe 100.0
                meters.counter("transcription.session.completed", "traffic", "test") shouldBe 1.0
                listOf(
                    "transcription.reattach.completed",
                    "transcription.gap.duration",
                    "transcription.session.completed",
                )
                    .sumOf { meters.counter(it, "traffic", "user") } shouldBe 0.0
            }
        }

        // APP-755 codex. 닫은 쪽(워치독·회의 종료)이 이미 중단을 셌다. 스트림이 바꾼 것이 없으면 세지 않는다
        describe("이미 닫힌 세션에서") {
            it("stop 은 completed 를 보내지만 완료를 세지 않는다") {
                MeterCapture().use { meters ->
                    val fixture = fixture(flushBytes = 1_000_000)
                    every { fixture.lifecycle.complete(sessionId, 1) } returns CompleteResult.ALREADY_CLOSED
                    val sink = fixture.attach()
                    fixture.frame(0)

                    fixture.handler.stop(sessionId, "socket-1", finalChunkSeq = 0)

                    sink.events.last() shouldBe TranscriptionStreamEvent.Completed(sessionId)
                    meters.counter("transcription.session.completed") shouldBe 0.0
                }
            }

            it("프로토콜 오류는 중단을 세지 않는다") {
                MeterCapture().use { meters ->
                    val fixture = fixture()
                    every { fixture.lifecycle.interrupt(any(), any(), any()) } returns false
                    fixture.attach()

                    fixture.handler.receiveAudio(sessionId, "socket-1", 0, 0, byteArrayOf(0))

                    meters.counter("transcription.session.interrupted") shouldBe 0.0
                }
            }

            it("완료 저장이 실패해 중단하려 했는데 이미 닫혔으면 중단을 세지 않는다") {
                MeterCapture().use { meters ->
                    val fixture = fixture(flushBytes = 1_000_000)
                    every { fixture.lifecycle.complete(sessionId, 1) } throws IllegalStateException("db")
                    every { fixture.lifecycle.interrupt(any(), any(), any()) } returns false
                    fixture.attach()
                    fixture.frame(0)

                    fixture.handler.stop(sessionId, "socket-1", finalChunkSeq = 0)

                    meters.counter("transcription.session.interrupted") shouldBe 0.0
                }
            }
        }

        it("프로토콜 오류로 세션을 끊었으면 중단을 한 번 센다") {
            MeterCapture().use { meters ->
                val fixture = fixture()
                fixture.attach()

                fixture.handler.receiveAudio(sessionId, "socket-1", 0, 0, byteArrayOf(0))

                meters.counter("transcription.session.interrupted", "reason", "CLIENT_PROTOCOL_ERROR") shouldBe 1.0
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
                    fixture.lifecycle.sealAudio(sessionId, 1, 1, 3_200, 1, 0, SealCause.STOPPED)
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
                    logs.of("봉인 전 오디오 대조가 늦어 뒤로 미룹니다", Level.WARN)
                }
                val stopMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
                listed.countDown()

                stopMs shouldBeLessThan 3_000L
                warns.single().let { line ->
                    listOf("caller=stop", "noteId=$noteId", "sessionId=$sessionId", "elapsedMs=")
                        .forEach { key -> withClue(line) { line.contains(key) shouldBe true } }
                }
                verify { fixture.lifecycle.sealAudio(sessionId, 0, 0, 1_600, 1, 0, SealCause.STOPPED) }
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
                    logs.of("종료 전에 오디오를 다 올리지 못했습니다", Level.WARN) to
                        logs.of("종료 전에 오디오를 다 올리지 못했습니다", Level.ERROR)
                }

                errors shouldBe emptyList()
                // 앞선 시험의 부착 스레드가 같은 로거에 늦게 찍기도 한다. 개수 대신 모두 에포크를 싣는지 본다
                withClue(warns) { (warns.isNotEmpty() && warns.all { it.contains("epoch=") }) shouldBe true }
                sink.all<TranscriptionStreamEvent.Completed>().size shouldBe 0
                sink.all<TranscriptionStreamEvent.Reattach>().single().reason shouldBe "STORE_INCOMPLETE"
                verify(exactly = 0) { fixture.lifecycle.complete(any(), any()) }
                verify(exactly = 0) { fixture.lifecycle.sealAudio(any(), any(), any(), any(), any(), any(), any()) }
            }

            it("다른 부착이 주인이 된 뒤 옛 소켓에서 온 stop 은 세션을 끝내지 않고 밀려났다고 답한다") {
                val fixture = fixture()
                every { fixture.lifecycle.complete(sessionId, 1) } returns CompleteResult.SUPERSEDED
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
                awaitInside(stopping, DurableAudioWriter::class, "finish")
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
                            TranscriptToken("안녕", 0, 400, true, null, null),
                            TranscriptToken("<end>", 400, 400, true, null, null),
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
                            TranscriptToken("안녕", 0, 400, true, null, null),
                            TranscriptToken("<end>", 400, 400, true, null, null),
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
                            TranscriptToken("안녕", 0, 400, true, null, null),
                            TranscriptToken("<end>", 400, 400, true, null, null),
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
                            TranscriptToken("안녕", 0, 400, true, null, null),
                            TranscriptToken("<end>", 400, 400, true, null, null),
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
                            TranscriptToken("안녕", 0, 400, true, null, null),
                            TranscriptToken("<end>", 400, 400, true, null, null),
                        ),
                    ),
                )
                LogCapture(TranscriptionStreamHandler::class).use { logs ->
                    fixture.handler.detach(sessionId, "socket-1")
                    // 고아 줄에 넣은 **뒤에** 찍는 줄이다. 「전사 부착 끝」은 넣기 전이라 리스 주기가 빈 줄을 볼 수 있다
                    eventually(Duration.ofSeconds(5)) { logs.of("못 쓴 발화를 남기고 전사 부착이 끝납니다").isNotEmpty() }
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
                // 업체 스트림이 닫히기를 안 기다린다. 부착이 먼저 끝나고 갈래가 뒤늦게 발화를 낸다
                val fixture = fixture(waits = periodsShortened.copy(providerFinish = Duration.ZERO))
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
                        listOf(TranscriptToken("안녕", 0, 400, true, null, null)),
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
                    logs.of("전사 부착")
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
                    eventually { logs.of("전사 부착 끝").isNotEmpty() }
                    logs.of("전사 부착 끝")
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
                    eventually(Duration.ofSeconds(5)) { logs.of("전사 부착 끝").size == 2 }
                    logs.of("전사 부착 끝")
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
                            TranscriptToken("안녕", 0, 400, true, null, null),
                            TranscriptToken("<end>", 400, 400, true, null, null),
                        ),
                    ),
                )

                val lines = LogCapture(TranscriptionStreamHandler::class).use { logs ->
                    fixture.handler.detach(sessionId, "socket-1")
                    eventually { logs.of("못 쓴 발화를 남기고 전사 부착이 끝납니다", Level.WARN).isNotEmpty() }
                    logs.of("못 쓴 발화를 남기고 전사 부착이 끝납니다", Level.WARN)
                }

                lines.single().let { line ->
                    listOf("sessionId=$sessionId", "epoch=1", "pendingUtterances=1", "cause=detach")
                        .forEach { key -> withClue(line) { line.contains(key) shouldBe true } }
                }
            }
        }
    })
