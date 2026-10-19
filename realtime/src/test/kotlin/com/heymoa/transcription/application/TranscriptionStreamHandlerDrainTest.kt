package com.heymoa.transcription.application

import ch.qos.logback.classic.Level
import com.heymoa.support.log.LogCapture
import com.heymoa.transcription.application.dto.AttachedTranscriptionSession
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent
import com.heymoa.transcription.domain.SessionAudioBuffer
import com.heymoa.transcription.domain.TranscriptGap
import com.heymoa.transcription.domain.TranscriptToken
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionConnection
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionEvent
import io.hypersistence.tsid.TSID
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.longs.shouldBeInRange
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.springframework.transaction.CannotCreateTransactionException
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

internal class TranscriptionStreamHandlerDrainTest :
    TranscriptionStreamHandlerSpec({
        // D-12. 드레인 중 조각을 버리면 flush + 지터 + 재부착이 3초를 넘는 만큼 글자가 빈다
        describe("드레인 중 받은 조각은") {
            it("S3 에는 안 올리고 옛 업체 갈래에만 넣는다") {
                // 발화 끝 기다림(APP-725)은 드레인 표시 전이라 여느 때처럼 올린다. 여기서 보는 것은 그 뒤 올리는 동안이다
                val fixture = fixture(flushBytes = 1_000_000, waits = noEndpointWait)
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
                    eventually { logs.of("전사 공백 기록").isNotEmpty() }
                    logs.of("전사 공백 기록")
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
                val fixture = fixture(flushBytes = 1_000_000, waits = noEndpointWait)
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
                val fixture = fixture(waits = noEndpointWait)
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
                    fixture.handler.drainAll(drainWithin)
                    logs.of("서버가 내려가 못 쓴 발화를 잃습니다", Level.ERROR)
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
                    TranscriptToken("안녕", 0, 400, true, null, null),
                    TranscriptToken("<end>", 400, 400, true, null, null),
                ),
            )

            // 상한은 시험이 끝나기 전에 안 온다. 넘기는 것은 늘 시험이 준 `<end>` 다
            val endpointWaits = periodsShortened.copy(
                drainSpread = Duration.ZERO,
                drainEndpoint = Duration.ofSeconds(10),
            )

            // 드레인이 발화 끝을 기다리기 시작하기 전의 `<end>` 는 안 센다. 기다리기 시작할 때까지 거듭 준다
            fun endpointUntil(provider: (SonioxRealtimeTranscriptionEvent) -> Unit, done: () -> Boolean) =
                eventually { provider(endpointTokens).let { done() } }

            it("`<end>` 가 오면 그때 reattach 를 보낸다") {
                val fixture = fixture(waits = endpointWaits)
                val sink = fixture.attach()
                fixture.frame(0)
                verify(timeout = 1_000) { fixture.connection.sendAudio(any()) }

                val draining = Thread.ofVirtual().start { fixture.handler.drainAll(drainWithin) }
                verify(timeout = 1_000) { fixture.handover.openHandover(sessionId, 1) }
                Thread.sleep(100)
                sink.all<TranscriptionStreamEvent.Reattach>() shouldBe emptyList()

                endpointUntil(fixture.onProvider.captured) {
                    sink.all<TranscriptionStreamEvent.Reattach>().isNotEmpty()
                }
                draining.join(Duration.ofSeconds(10)) shouldBe true
                sink.closed shouldBe true
            }

            it("`<end>` 가 안 오면 상한에서 넘기고 드레인은 그 넘김까지 기다린다") {
                // 상한이 S3·업체 마무리 합보다 길다. 드레인 시한이 상한을 안 세면 넘기기 전에 돌아온다. 겹치기 몫은 빼 둔다
                val waits = endpointWaits.copy(
                    drainEndpoint = Duration.ofMillis(600),
                    flush = Duration.ofMillis(150),
                    providerFinish = Duration.ofMillis(150),
                    handoverAttach = Duration.ZERO,
                    handoverCap = Duration.ZERO,
                )
                val fixture = fixture(waits = waits)
                val sink = fixture.attach()
                fixture.frame(0)
                verify(timeout = 1_000) { fixture.connection.sendAudio(any()) }

                fixture.handler.drainAll(drainWithin)

                sink.all<TranscriptionStreamEvent.Reattach>().single().reason shouldBe "SERVER_DRAINING"
                sink.closed shouldBe true
            }

            it("기다리는 동안 받은 소리는 S3 와 업체 둘 다에 간다") {
                val fixture = fixture(waits = endpointWaits)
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
                // 발화 끝을 기다리기 바로 앞이다. 드레인 표시는 그 뒤라 이때 온 조각도 여느 때처럼 간다
                verify(timeout = 1_000) { fixture.handover.openHandover(sessionId, 1) }
                send(1)
                send(2)
                eventually { toProvider.size == 3 }
                endpointUntil(fixture.onProvider.captured) { !draining.isAlive }

                toProvider shouldContainExactly listOf<Byte>(0, 1, 2)
                fixture.puts.flatMap { (it.firstChunkSeq..it.lastChunkSeq).toList() } shouldContainExactly
                    listOf(0, 1, 2)
                sink.all<TranscriptionStreamEvent.Ack>().last().throughChunkSeq shouldBe 2
                // 넘기기 전에 받은 것까지 저장됐다고 말해야 브라우저가 새 서버에 다시 안 보낸다
                val reattachAt = sink.events.indexOfFirst { it is TranscriptionStreamEvent.Reattach }
                sink.events.indexOfLast { it is TranscriptionStreamEvent.Ack } shouldBeInRange (0 until reattachAt)
            }

            it("기다리는 동안 업체가 낸 글자를 화면에 계속 보낸다") {
                val fixture = fixture(waits = endpointWaits)
                val sink = fixture.attach()
                fixture.frame(0)
                verify(timeout = 1_000) { fixture.connection.sendAudio(any()) }

                val draining = Thread.ofVirtual().start { fixture.handler.drainAll(drainWithin) }
                verify(timeout = 1_000) { fixture.handover.openHandover(sessionId, 1) }
                val partial = SonioxRealtimeTranscriptionEvent.Tokens(
                    listOf(TranscriptToken("안녕", 0, 400, false, null, null)),
                )
                // 부착을 차지한 뒤 기다리기 전에는 화면에 안 낸다. 기다리기 시작하면 보인다
                eventually {
                    fixture.onProvider.captured(partial)
                    sink.all<TranscriptionStreamEvent.Partial>().any { it.pendingText == "안녕" }
                }

                endpointUntil(fixture.onProvider.captured) { !draining.isAlive }
            }

            // codex APP-725 #1. 제어면 신호로 시작한 드레인이 `<end>` 를 기다리는 사이 SIGTERM 이 오면 컨텍스트 종료의 드레인이
            // 곧바로 돌아와, 넘기기 전에 S3·DB 가 닫혔다
            it("이미 도는 드레인이 있으면 두 번째 드레인은 그 넘김까지 기다린다") {
                val fixture = fixture(waits = endpointWaits)
                val sink = fixture.attach()
                fixture.frame(0)
                verify(timeout = 1_000) { fixture.connection.sendAudio(any()) }
                val first = Thread.ofVirtual().start { fixture.handler.drainAll(drainWithin) }
                verify(timeout = 1_000) { fixture.handover.openHandover(sessionId, 1) }

                val second = Thread.ofVirtual().start { fixture.handler.drainAll(drainWithin) }
                awaitInside(second, CountDownLatch::class, "await")
                endpointUntil(fixture.onProvider.captured) { !first.isAlive }

                second.join(Duration.ofSeconds(5)) shouldBe true
                sink.all<TranscriptionStreamEvent.Reattach>().size shouldBe 1
                sink.closed shouldBe true
            }

            it("부착마다 따로 기다려 한 부착의 `<end>` 가 다른 부착을 기다리지 않는다") {
                val otherSession = TSID.fast().toString()
                val fixture = fixture(waits = endpointWaits)
                val providers = CopyOnWriteArrayList<(SonioxRealtimeTranscriptionEvent) -> Unit>()
                every { fixture.client.connect(any(), any(), any(), any()) } answers {
                    val onEvent = arg<(SonioxRealtimeTranscriptionEvent) -> Unit>(3)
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

                val draining = Thread.ofVirtual().start { fixture.handler.drainAll(drainWithin) }
                endpointUntil(providers[1]) { second.all<TranscriptionStreamEvent.Reattach>().isNotEmpty() }

                first.all<TranscriptionStreamEvent.Reattach>() shouldBe emptyList()
                endpointUntil(providers[0]) { !draining.isAlive }
                first.all<TranscriptionStreamEvent.Reattach>().size shouldBe 1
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
    })
