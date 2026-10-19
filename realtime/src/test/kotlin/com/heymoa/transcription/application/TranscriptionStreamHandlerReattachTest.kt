package com.heymoa.transcription.application

import ch.qos.logback.classic.Level
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.support.log.LogCapture
import com.heymoa.transcription.application.dto.AttachedTranscriptionSession
import com.heymoa.transcription.application.dto.LeaseState
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent
import com.heymoa.transcription.domain.TranscriptGap
import com.heymoa.transcription.domain.TranscriptToken
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionConnection
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionEvent
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.longs.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

internal class TranscriptionStreamHandlerReattachTest :
    TranscriptionStreamHandlerSpec({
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
                    logs.of("전사 리스 연장 멈춤") to logs.of("전사 리스 연장 재개")
                }

                listOf("sessionId=$sessionId", "epoch=1", "lastChunkAgeMs=10000")
                    .forEach { key -> withClue(lines) { lines.first.single().contains(key) shouldBe true } }
                listOf("sessionId=$sessionId", "epoch=1", "lastChunkAgeMs=1000")
                    .forEach { key -> withClue(lines) { lines.second.single().contains(key) shouldBe true } }
            }
        }

        // docker p51final2 drop-final2. 조용한 망 끊김 동안 회의가 끝났고, 망이 풀리자 밀린 조각이 업체로 가 발화 9건이
        // 「종료된 세션의 발화 거절」 ERROR 로 버려졌다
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

            it("삭제된 회의가 재개되면 대기 소리와 공백을 버리고 업로드하지 않는다") {
                val clock = MutableClock()
                val fixture =
                    fixture(clock = clock, flushBytes = frameBytes * 100L, flushInterval = Duration.ofMinutes(1))
                val sink = fixture.attach()
                fixture.frame(0)
                verify(timeout = 1_000, exactly = 1) { fixture.connection.sendAudio(any()) }
                clock.now = clock.now.plusSeconds(10)
                every { fixture.lifecycle.renewLease(sessionId, 1) } returns LeaseState.DELETED

                fixture.frame(1)
                eventually { sink.closed }

                fixture.puts shouldBe emptyList()
                fixture.gaps shouldBe emptyList()
                verify(exactly = 1) { fixture.connection.sendAudio(any()) }
                verify(exactly = 0) { fixture.lifecycle.sealAudio(any(), any(), any(), any(), any(), any(), any()) }
                sink.all<TranscriptionStreamEvent.Completed>().size shouldBe 1
            }

            it("세션이 회의 종료로 닫혔으면 업체로 안 보내고 MEETING_ENDED 로 알린 뒤 끊는다") {
                val idle = idleAttachment()
                val fixture = idle.fixture
                every { fixture.lifecycle.renewLease(sessionId, 1) } returns LeaseState.CLOSED
                every { fixture.lifecycle.closedReason(sessionId) } returns TranscriptionSessionEndReason.MEETING_ENDED

                val lines = LogCapture(TranscriptionStreamHandler::class).use { logs ->
                    fixture.frame(1)
                    fixture.frame(2)
                    eventually { idle.sink.closed }
                    logs.of("쉬던 전사 부착 종료 완료", Level.INFO)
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
                    logs.of("쉬던 전사 부착 종료 완료", Level.INFO) to
                        logs.of("세션이 닫혔는데 받은 소리를 다 저장하지 못했습니다", Level.ERROR)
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
                    logs.of("세션이 닫혔는데 받은 소리를 다 저장하지 못했습니다", Level.ERROR)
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
                    logs.of("세션이 닫혔는데 받은 소리를 다 저장하지 못했습니다", Level.ERROR)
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
                    every { fixture.client.connect(any(), any(), any(), any()) } answers {
                        callbacks += arg<(SonioxRealtimeTranscriptionEvent) -> Unit>(3)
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
                // 보낸 번호는 sendAudio 가 돌아온 뒤에 적히고, 갈래는 그다음에 답 없는 소리를 잰다
                verify(timeout = 1_000, exactly = 5) { streams.old.unansweredAudioBytes() }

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
                val fixture = fixture(finalDrainTimeout = Duration.ZERO)
                val streams = Streams(fixture)
                every { streams.old.finish() } just Runs
                every { streams.old.sentAudioBytes() } returns 5L * frameBytes
                every { streams.old.answeredAudioBytes() } returns 0
                fixture.attach()
                (0..4).forEach { fixture.frame(it) }
                // 보낸 번호는 sendAudio 가 돌아온 뒤에 적히고, 갈래는 그다음에 답 없는 소리를 잰다
                verify(timeout = 1_000, exactly = 5) { streams.old.unansweredAudioBytes() }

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
            /** 업체가 finish 에 [answer] 가 열린 뒤에 답한다. */
            fun Fixture.finishAnswersAfter(answer: CountDownLatch, text: String) {
                every { connection.finish() } answers {
                    Thread.ofVirtual().start {
                        answer.await(5, TimeUnit.SECONDS)
                        onProvider.captured(
                            SonioxRealtimeTranscriptionEvent.Tokens(
                                listOf(
                                    TranscriptToken(text, 0, 400, true, null, null),
                                    TranscriptToken("<end>", 400, 400, true, null, null),
                                ),
                            ),
                        )
                        onProvider.captured(SonioxRealtimeTranscriptionEvent.Finished)
                    }
                }
            }

            it("detach 뒤 3초 안에 온 final 을 저장하고 부착 끝 줄에 마무리 시간을 싣는다") {
                val fixture = fixture()
                val answer = CountDownLatch(1)
                fixture.finishAnswersAfter(answer, "마무리")
                fixture.attach()
                fixture.frame(0)
                verify(timeout = 1_000) { fixture.connection.sendAudio(any()) }

                val lines = LogCapture(TranscriptionStreamHandler::class).use { logs ->
                    fixture.handler.detach(sessionId, "socket-1")
                    verify(timeout = 1_000) { fixture.connection.finish() }
                    answer.countDown()
                    verify(timeout = 5_000) { fixture.persistence(match { it.utterance.text == "마무리" }) }
                    eventually(Duration.ofSeconds(5)) { logs.of("전사 부착 종료 완료").isNotEmpty() }
                    logs.of("전사 부착 종료 완료")
                }

                withClue(lines.single()) {
                    Regex("providerFinishElapsedMs=\\d+").containsMatchIn(lines.single()) shouldBe true
                }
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

                fixture.handler.detach(sessionId, "socket-1")

                // 업체 마무리 대기(30초)가 아니라 마무리 상한에서 닫는다
                verify(timeout = 1_000) { fixture.connection.finish() }
                verify(timeout = 1_500) { fixture.connection.close() }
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
    })
