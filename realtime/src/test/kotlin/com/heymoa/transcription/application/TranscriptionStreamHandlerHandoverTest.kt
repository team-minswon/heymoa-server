package com.heymoa.transcription.application

import ch.qos.logback.classic.Level
import com.heymoa.support.log.LogCapture
import com.heymoa.support.metrics.MeterCapture
import com.heymoa.transcription.application.dto.AttachedTranscriptionSession
import com.heymoa.transcription.application.dto.HandoverCut
import com.heymoa.transcription.application.dto.LeaseState
import com.heymoa.transcription.application.dto.PersistTranscriptSegmentCommand
import com.heymoa.transcription.application.dto.RealtimeTranscriptionEvent
import com.heymoa.transcription.application.dto.TranscriptSegmentResult
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent
import com.heymoa.transcription.domain.TranscriptGap
import com.heymoa.transcription.domain.TranscriptToken
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.longs.shouldBeInRange
import io.kotest.matchers.longs.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.verify
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

internal class TranscriptionStreamHandlerHandoverTest :
    TranscriptionStreamHandlerSpec({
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
                TranscriptToken(text, startMs, endMs, final, null, null)

            val end = tok("<end>", 0, 0)

            fun Fixture.tokens(vararg tokens: TranscriptToken) =
                onProvider.captured(RealtimeTranscriptionEvent.Tokens(tokens.toList()))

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

            fun Fixture.cutRead() = verify(timeout = 1_000) { handover.handoverCut(sessionId, 1) }

            fun Fixture.fromDiesWhen(dead: java.util.concurrent.atomic.AtomicBoolean) {
                every { handover.handoverFromStalledMs(sessionId, 1) } answers
                    { if (dead.get()) Long.MAX_VALUE else null }
            }

            fun Fixture.sendAll(seqs: IntRange) {
                seqs.forEach { frame(it) }
                verify(timeout = 1_000, exactly = seqs.last + 1) { connection.sendAudio(any()) }
            }

            it("옛 서버는 겹친다는 reattach 뒤 받은 소리를 업체로만 보내고, 새 부착이 붙은 뒤 문맥을 지난 `<end>` 에서 자른다") {
                val fixture = fixture(waits = handoverWaits)
                val saved = fixture.saved()
                val superseded = java.util.concurrent.atomic.AtomicBoolean()
                every { fixture.handover.openHandover(sessionId, 1) } returns true
                every { fixture.lifecycle.renewLease(sessionId, 1) } answers {
                    if (superseded.get()) LeaseState.SUPERSEDED else LeaseState.HELD
                }
                every { fixture.handover.handoverHeard(sessionId, 1) } returns Long.MAX_VALUE
                val sink = fixture.attach()
                fixture.sendAll(0..2)

                val draining = Thread.ofVirtual().start { fixture.handler.drainAll(drainWithin) }
                eventually { sink.all<TranscriptionStreamEvent.Reattach>().isNotEmpty() }
                fixture.sendAll(0..5)
                fixture.tokens(tok("안녕", 0, 200), end)
                superseded.set(true)
                verify(timeout = 1_000) { fixture.handover.handoverHeard(sessionId, 1) }
                fixture.sendAll(0..10)
                fixture.tokens(tok(" 하세요", 300, 500), end, tok(" 다음", 700, 950), end, tok(" 말", 1_000, 1_100))

                draining.join(Duration.ofSeconds(10)) shouldBe true
                sink.all<TranscriptionStreamEvent.Reattach>().single().overlap shouldBe true
                saved shouldContainExactly listOf("안녕", "하세요", "다음")
                verify { fixture.handover.closeHandover(sessionId, 1, 950, match { it.endsWith("다음") }, true) }
                fixture.puts.flatMap { (it.firstChunkSeq..it.lastChunkSeq).toList() } shouldContainExactly
                    listOf(0, 1, 2)
                sink.closed shouldBe true
            }

            it("옛 서버는 새 스트림이 발화 끝까지 따라오지 못했으면 자르지 않고 받아 적다가, 따라온 뒤의 `<end>` 에서 자른다") {
                val fixture = fixture(waits = handoverWaits)
                val saved = fixture.saved()
                val superseded = java.util.concurrent.atomic.AtomicBoolean()
                val heard = java.util.concurrent.atomic.AtomicReference<Long?>()
                val reads = java.util.concurrent.atomic.AtomicInteger()
                every { fixture.handover.openHandover(sessionId, 1) } returns true
                every { fixture.lifecycle.renewLease(sessionId, 1) } answers {
                    if (superseded.get()) LeaseState.SUPERSEDED else LeaseState.HELD
                }
                every { fixture.handover.handoverHeard(sessionId, 1) } answers {
                    reads.incrementAndGet()
                    heard.get()
                }
                val sink = fixture.attach()
                fixture.sendAll(0..2)
                val draining = Thread.ofVirtual().start { fixture.handler.drainAll(drainWithin) }
                eventually { sink.all<TranscriptionStreamEvent.Reattach>().isNotEmpty() }
                fixture.sendAll(0..5)
                fixture.tokens(tok("안녕", 0, 200), end)
                superseded.set(true)
                eventually { reads.get() > 0 }
                fixture.sendAll(0..29)

                fixture.tokens(tok(" 오늘", 1_000, 1_200), end)
                heard.set(2_000)
                val before = reads.get()
                eventually { reads.get() > before + 1 }
                fixture.tokens(tok(" 회의는", 2_100, 2_300), end, tok(" 끝", 2_400, 2_500), end)

                draining.join(Duration.ofSeconds(10)) shouldBe true
                saved shouldContainExactly listOf("안녕", "오늘", "회의는")
                verify { fixture.handover.closeHandover(sessionId, 1, 2_300, match { it.endsWith("회의는") }, true) }
            }

            it("옛 서버는 문맥을 지난 `<end>` 가 상한까지 안 오면 마지막 어절 앞에서 잘라 그 앞만 낸다") {
                val fixture = fixture(waits = handoverWaits.copy(handoverCap = Duration.ofMillis(300)))
                val saved = fixture.saved()
                every { fixture.handover.openHandover(sessionId, 1) } returns true
                every { fixture.lifecycle.renewLease(sessionId, 1) } returns LeaseState.SUPERSEDED
                val spoken = CountDownLatch(1)
                val overlapping = CountDownLatch(1)
                every { fixture.handover.handoverHeard(sessionId, 1) } answers {
                    overlapping.countDown()
                    spoken.await(5, TimeUnit.SECONDS)
                    Long.MAX_VALUE
                }
                fixture.attach()
                fixture.sendAll(0..9)
                val draining = Thread.ofVirtual().start { fixture.handler.drainAll(drainWithin) }
                overlapping.await(2, TimeUnit.SECONDS) shouldBe true
                fixture.sendAll(0..19)
                fixture.tokens(tok(" 오늘", 1_000, 1_200), tok(" 회의는", 1_300, 1_500), tok(" 출", 1_600, 1_700, false))
                spoken.countDown()

                draining.join(Duration.ofSeconds(5)) shouldBe true
                saved shouldContainExactly listOf("오늘")
                verify { fixture.handover.closeHandover(sessionId, 1, 1_300, match { it.endsWith("오늘") }, false) }
            }

            it("옛 서버는 옛 소켓이 먼저 닫히면 옛 스트림을 마무리하고 낸 말의 끝에서 자른다") {
                val fixture = fixture(waits = handoverWaits)
                val saved = fixture.saved()
                every { fixture.handover.openHandover(sessionId, 1) } returns true
                val sink = fixture.attach()
                fixture.sendAll(0..4)
                fixture.tokens(tok("안녕", 0, 400))

                val draining = Thread.ofVirtual().start { fixture.handler.drainAll(drainWithin) }
                eventually { sink.all<TranscriptionStreamEvent.Reattach>().isNotEmpty() }
                fixture.handler.detach(sessionId, "socket-1")

                draining.join(Duration.ofSeconds(5)) shouldBe true
                saved shouldContainExactly listOf("안녕")
                verify { fixture.handover.closeHandover(sessionId, 1, 400, match { it.endsWith("안녕") }, false) }
            }

            it("옛 서버는 새 부착이 상한까지 안 붙으면 옛 스트림을 마무리하고 낸 말의 끝에서 자른다") {
                val fixture = fixture(waits = handoverWaits.copy(handoverAttach = Duration.ZERO))
                val saved = fixture.saved()
                every { fixture.handover.openHandover(sessionId, 1) } returns true
                fixture.attach()
                fixture.sendAll(0..4)
                fixture.tokens(tok("안녕", 0, 400))

                fixture.handler.drainAll(drainWithin)

                saved shouldContainExactly listOf("안녕")
                verify { fixture.handover.closeHandover(sessionId, 1, 400, match { it.endsWith("안녕") }, false) }
            }

            it("옛 서버는 드레인 시한에 남기는 몫밖에 없으면 새 부착을 기다리지 않고 곧바로 마무리해 자른다") {
                MeterCapture().use { meters ->
                    val fixture = fixture(waits = handoverWaits.copy(handoverReserve = Duration.ofSeconds(1)))
                    val saved = fixture.saved()
                    every { fixture.handover.openHandover(sessionId, 1) } returns true
                    fixture.attach()
                    fixture.sendAll(0..4)
                    fixture.tokens(tok("안녕", 0, 400))

                    fixture.handler.drainAll(Duration.ofSeconds(1))

                    saved shouldContainExactly listOf("안녕")
                    meters.counter("transcription.handover.cut", "cause", "no_successor", "published", "true") shouldBe
                        1.0
                }
            }

            it("옛 서버는 겹치는 중에 드레인 시한이 겹침 상한보다 먼저 오면 시한 안에 자르고 끝낸다") {
                MeterCapture().use { meters ->
                    val fixture = fixture(waits = handoverWaits.copy(handoverReserve = Duration.ofSeconds(1)))
                    every { fixture.handover.openHandover(sessionId, 1) } returns true
                    every { fixture.lifecycle.renewLease(sessionId, 1) } returns LeaseState.SUPERSEDED
                    every { fixture.handover.handoverHeard(sessionId, 1) } returns Long.MAX_VALUE
                    fixture.attach()
                    fixture.sendAll(0..9)

                    fixture.handler.drainAll(Duration.ofMillis(1_500))

                    meters.counter("transcription.handover.cut", "cause", "cap", "published", "true") shouldBe 1.0
                }
            }

            it("옛 서버는 자른 자리 앞 발화를 저장하지 못했으면 자른 자리를 남기지 않는다") {
                val fixture = fixture(waits = handoverWaits)
                every { fixture.persistence(any()) } throws IllegalStateException("DB 에 못 닿음")
                every { fixture.handover.openHandover(sessionId, 1) } returns true
                every { fixture.lifecycle.renewLease(sessionId, 1) } returns LeaseState.SUPERSEDED
                every { fixture.handover.handoverHeard(sessionId, 1) } returns Long.MAX_VALUE
                val sink = fixture.attach()
                fixture.sendAll(0..2)

                val draining = Thread.ofVirtual().start { fixture.handler.drainAll(drainWithin) }
                eventually { sink.all<TranscriptionStreamEvent.Reattach>().isNotEmpty() }
                verify(timeout = 1_000) { fixture.handover.handoverHeard(sessionId, 1) }
                fixture.sendAll(0..10)
                fixture.tokens(tok(" 다음", 700, 950), end)

                draining.join(Duration.ofSeconds(10)) shouldBe true
                verify(exactly = 0) { fixture.handover.closeHandover(any(), any(), any(), any(), any()) }
            }

            it("옛 서버는 새 부착이 넘겨받았다고 적지 않았으면 겹치지 않고 곧바로 마무리해 그 끝에서 자른다") {
                val fixture = fixture(waits = handoverWaits)
                val saved = fixture.saved()
                every { fixture.handover.openHandover(sessionId, 1) } returns true
                every { fixture.lifecycle.renewLease(sessionId, 1) } returns LeaseState.SUPERSEDED
                every { fixture.handover.handoverAccepted(sessionId, 1) } returns false
                every { fixture.handover.handoverHeard(sessionId, 1) } returns Long.MAX_VALUE
                fixture.attach()
                fixture.sendAll(0..9)
                fixture.tokens(tok("안녕", 0, 400))

                val startedAt = System.nanoTime()
                fixture.handler.drainAll(drainWithin)

                Duration.ofNanos(System.nanoTime() - startedAt).toMillis() shouldBeLessThan 2_000
                saved shouldContainExactly listOf("안녕")
                verify { fixture.handover.closeHandover(sessionId, 1, 400, match { it.endsWith("안녕") }, false) }
            }

            it("옛 서버는 들은 말을 하나도 못 내고 끝내면 자른 자리를 남기지 않는다") {
                val fixture = fixture(waits = handoverWaits.copy(handoverAttach = Duration.ZERO))
                every { fixture.handover.openHandover(sessionId, 1) } returns true
                fixture.attach()
                fixture.sendAll(0..4)
                fixture.tokens(tok("안녕", 0, 400, final = false))

                fixture.handler.drainAll(drainWithin)

                verify(exactly = 0) { fixture.handover.closeHandover(any(), any(), any(), any(), any()) }
            }

            it("옛 서버는 넘기는 동안 업체 마무리를 기다리는 사이에도 살아 있다고 적고, 다 넘기면 그친다") {
                val fixture = fixture(waits = handoverWaits.copy(handoverAttach = Duration.ZERO))
                fixture.saved()
                every { fixture.handover.openHandover(sessionId, 1) } returns true
                val alive = java.util.concurrent.atomic.AtomicInteger()
                every { fixture.handover.markHandoverAlive(sessionId, 1) } answers { alive.incrementAndGet() }
                val duringFinish = java.util.concurrent.atomic.AtomicInteger()
                every { fixture.connection.finish() } answers {
                    val before = alive.get()
                    eventually { alive.get() - before > 1 }
                    duringFinish.set(alive.get() - before)
                    fixture.onProvider.captured(RealtimeTranscriptionEvent.Finished)
                }
                fixture.attach()
                fixture.sendAll(0..4)
                fixture.tokens(tok("안녕", 0, 400))

                fixture.handler.drainAll(drainWithin)

                duringFinish.get() shouldBeGreaterThan 1
                val after = alive.get()
                Thread.sleep(100)
                alive.get() shouldBeInRange after..after + 1
            }

            it("옛 서버가 살아 있다고 적지 못하는 실패가 되풀이돼도 WARN 은 한 번만 남긴다") {
                val fixture = fixture(waits = handoverWaits.copy(handoverAttach = Duration.ZERO))
                fixture.saved()
                every { fixture.handover.openHandover(sessionId, 1) } returns true
                val attempts = java.util.concurrent.atomic.AtomicInteger()
                every { fixture.handover.markHandoverAlive(sessionId, 1) } answers {
                    attempts.incrementAndGet()
                    throw IllegalStateException()
                }
                every { fixture.connection.finish() } answers {
                    eventually { attempts.get() >= 3 }
                    fixture.onProvider.captured(RealtimeTranscriptionEvent.Finished)
                }
                fixture.attach()
                fixture.sendAll(0..4)
                fixture.tokens(tok("안녕", 0, 400))

                LogCapture(TranscriptionStreamHandler::class).use { logs ->
                    fixture.handler.drainAll(drainWithin)

                    logs.lines("겹쳐 넘기기 폴링 실패", Level.WARN) shouldContainExactly listOf(
                        "겹쳐 넘기기 폴링 실패: sessionId=$sessionId, epoch=1, step=mark_alive, " +
                            "exception=IllegalStateException",
                    )
                }
            }

            it("옛 서버는 자를 때마다 까닭과 자른 자리를 남겼는지를 센다") {
                MeterCapture().use { meters ->
                    val fixture = fixture(waits = handoverWaits.copy(handoverAttach = Duration.ZERO))
                    fixture.saved()
                    every { fixture.handover.openHandover(sessionId, 1) } returns true
                    fixture.attach()
                    fixture.sendAll(0..4)
                    fixture.tokens(tok("안녕", 0, 400))

                    fixture.handler.drainAll(drainWithin)

                    meters.counter("transcription.handover.cut", "cause", "no_successor", "published", "true") shouldBe
                        1.0
                }
            }

            it("옛 서버는 상한에서 새 스트림이 듣기 전부터 확정 전인 말이 있으면 옛 스트림을 마무리해 그 끝에서 자른다") {
                val fixture = fixture(waits = handoverWaits.copy(handoverCap = Duration.ofMillis(300)))
                val saved = fixture.saved()
                every { fixture.handover.openHandover(sessionId, 1) } returns true
                every { fixture.lifecycle.renewLease(sessionId, 1) } returns LeaseState.SUPERSEDED
                every { fixture.handover.handoverHeard(sessionId, 1) } returns Long.MAX_VALUE
                every { fixture.connection.finish() } answers {
                    fixture.onProvider.captured(RealtimeTranscriptionEvent.Tokens(listOf(tok("안녕", 760, 960))))
                    fixture.onProvider.captured(RealtimeTranscriptionEvent.Finished)
                }
                fixture.attach()
                fixture.sendAll(0..9)
                fixture.tokens(tok("안녕", 760, 960, final = false))

                fixture.handler.drainAll(drainWithin)

                saved shouldContainExactly listOf("안녕")
                verify { fixture.handover.closeHandover(sessionId, 1, 960, match { it.endsWith("안녕") }, false) }
            }

            it("옛 서버는 자른 자리를 세션 행에 못 남기면 남기지 못한 것으로 센다") {
                MeterCapture().use { meters ->
                    val fixture = fixture(waits = handoverWaits.copy(handoverAttach = Duration.ZERO))
                    fixture.saved()
                    every { fixture.handover.openHandover(sessionId, 1) } returns true
                    every { fixture.handover.closeHandover(any(), any(), any(), any(), any()) } returns false
                    fixture.attach()
                    fixture.sendAll(0..4)
                    fixture.tokens(tok("안녕", 0, 400))

                    fixture.handler.drainAll(drainWithin)

                    meters.counter("transcription.handover.cut", "cause", "no_successor", "published", "false") shouldBe
                        1.0
                }
            }

            fun taking() = AttachedTranscriptionSession(
                sessionId,
                noteId,
                epoch = 2,
                noteOffsetMs = 0,
                durableThroughSeq = -1,
                captureOriginSamples = 0,
                handoverFromEpoch = 1,
            )

            it("새 부착은 옛 스트림이 자를 때까지 확정도 화면 글자도 안 내고, 자른 자리에 글자를 맞춰 그 뒤부터 낸다") {
                val fixture = fixture(attached = taking())
                val saved = fixture.saved()
                val cut = java.util.concurrent.atomic.AtomicReference<HandoverCut?>()
                every { fixture.handover.handoverCut(sessionId, 1) } answers { cut.get() }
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

            it("새 부착은 옛 스트림이 발화 가운데서 잘랐으면 넘긴 어절부터 낸다") {
                val fixture = fixture(attached = taking())
                val saved = fixture.saved()
                every { fixture.handover.handoverCut(sessionId, 1) } returns
                    HandoverCut(1_000, "회의는 오늘", atEnd = false)
                fixture.attach()
                fixture.sendAll(0..19)

                fixture.tokens(tok(" 오늘", 600, 900), tok(" 취소", 1_000, 1_300), end)

                eventually { saved.isNotEmpty() }
                saved shouldContainExactly listOf("취소")
            }

            it("새 부착은 새 스트림이 이음매 너머를 확정하기 전에는 오래 걸려도 풀지 않아, 뒤늦게 온 겹친 확정도 이음매에서 뗀다") {
                val fixture = fixture(attached = taking())
                val saved = fixture.saved()
                every { fixture.handover.handoverCut(sessionId, 1) } returns
                    HandoverCut(1_000, "문제로 보입니다.", atEnd = true)
                fixture.attach()
                fixture.sendAll(0..29)

                fixture.tokens(tok(" 보입", 1_100, 1_300, final = false))
                fixture.tokens(tok(" 보입니다.", 1_100, 1_400), end, tok(" 다음", 2_800, 3_000), end)

                eventually { saved.isNotEmpty() }
                Thread.sleep(100)
                saved shouldContainExactly listOf("다음")
            }

            it("새 부착은 새 스트림이 이음매 너머를 확정할 때까지 확정을 들되, 그동안 이음매 뒤를 화면에 먼저 보인다") {
                val fixture = fixture(attached = taking())
                val saved = fixture.saved()
                every { fixture.handover.handoverCut(sessionId, 1) } returns HandoverCut(1_320, "지난달보다 조금 좋아졌습니다.")
                val sink = fixture.attach()
                fixture.sendAll(0..29)

                fixture.cutRead()
                fixture.tokens(tok(" 조금", 500, 700), tok(" 좋아", 800, 1_200))
                fixture.tokens(
                    tok("졌", 1_340, 1_400),
                    tok("습니다.", 1_400, 1_900),
                    tok(" 2", 2_000, 2_060, final = false),
                )
                Thread.sleep(100)

                saved shouldBe emptyList()
                sink.all<TranscriptionStreamEvent.Partial>().last().let { it.confirmedText to it.pendingText } shouldBe
                    ("" to "2")
                fixture.tokens(tok(" 20번.", 2_000, 2_300), end)
                eventually(Duration.ofSeconds(1)) { saved.isNotEmpty() }
                saved shouldContainExactly listOf("20번.")
            }

            it("새 부착은 자른 자리를 안 뒤 상한까지 새 스트림이 이음매 너머를 확정하지 않으면 그때 잇는다") {
                MeterCapture().use { meters ->
                    val fixture =
                        fixture(
                            attached = taking(),
                            waits = periodsShortened.copy(handoverHold = Duration.ofMillis(300)),
                        )
                    every { fixture.handover.handoverCut(sessionId, 1) } returns
                        HandoverCut(1_000, "회의는 오늘", atEnd = false)
                    fixture.attach()
                    fixture.sendAll(0..19)

                    fixture.tokens(tok(" 오늘", 600, 900), tok(" 취소", 1_000, 1_300))

                    eventually {
                        meters.counter("transcription.handover.splice", "rule", "align", "forced", "true") == 1.0
                    }
                }
            }

            it("새 부착은 확정을 드는 동안 새 스트림의 확정 전 글자도 이음매 뒤만 화면에 보인다") {
                val fixture = fixture(attached = taking())
                every { fixture.handover.handoverCut(sessionId, 1) } returns HandoverCut(1_320, "지난달보다 조금 좋아졌습니다.")
                val sink = fixture.attach()
                fixture.sendAll(0..29)
                fixture.cutRead()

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

            it("새 부착은 이은 순간에도 새 스트림의 확정 전 글자를 화면에서 지우지 않는다") {
                val fixture = fixture(attached = taking())
                every { fixture.handover.handoverCut(sessionId, 1) } returns
                    HandoverCut(1_000, "문제로 보입니다.", atEnd = true)
                val sink = fixture.attach()
                fixture.sendAll(0..29)
                fixture.cutRead()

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
                    fixture(attached = taking(), waits = periodsShortened.copy(handoverHold = Duration.ofMillis(300)))
                val saved = fixture.saved()
                fixture.attach()
                fixture.sendAll(0..9)

                fixture.tokens(tok("안녕", 0, 400), end)

                eventually { saved.isNotEmpty() }
                saved shouldContainExactly listOf("안녕")
            }

            it("새 부착은 밀린 조각 중 옛 스트림이 자른 자리 뒤만 NOT_SENT 로 남긴다") {
                val fixture = fixture(attached = taking().copy(durableThroughSeq = 4))
                every { fixture.handover.handoverCut(sessionId, 1) } returns HandoverCut(800, "")
                fixture.attach()

                listOf(10, 5, 6, 7, 8, 9).forEach { fixture.frame(it) }

                eventually { fixture.handler.renewLeases().let { fixture.gaps.isNotEmpty() } }
                fixture.gaps.map { Triple(it.kind, it.startedAtMs, it.endedAtMs) } shouldContainExactly
                    listOf(Triple(TranscriptGap.Kind.NOT_SENT, 800L, 1_000L))
            }

            it("새 부착은 새 스트림이 문맥만큼 들은 뒤부터 들은 끝을 세션 행에 알리고, 스트림을 다시 열면 문맥을 다시 센다") {
                val fixture =
                    fixture(
                        attached = taking(),
                        waits = periodsShortened.copy(handoverContext = Duration.ofMillis(300)),
                    )
                val heard = CopyOnWriteArrayList<Long>()
                every { fixture.handover.recordHandoverHeard(sessionId, 1, 2, any()) } answers
                    { heard += arg<Long>(3) }
                fixture.attach()
                fixture.sendAll(0..9)

                fixture.tokens(tok("가", 0, 250, final = false))
                Thread.sleep(100)
                heard shouldBe emptyList()
                fixture.tokens(tok("가나", 0, 400, final = false))
                eventually { heard.isNotEmpty() }
                heard.last() shouldBe 400L

                fixture.onProvider.captured(RealtimeTranscriptionEvent.Error("408", "timeout", "request_timeout"))
                (10..14).forEach { fixture.frame(it) }
                verify(timeout = 3_000, exactly = 2) { fixture.client.connect(any(), any(), any(), any()) }
                verify(timeout = 3_000, exactly = 15) { fixture.connection.sendAudio(any()) }
                fixture.tokens(tok("라", 0, 200, final = false))
                Thread.sleep(100)
                heard.last() shouldBe 400L
                fixture.tokens(tok("라마", 0, 350, final = false))

                eventually { heard.last() == 1_350L }
                heard.toSet() shouldBe setOf(400L, 1_350L)
            }

            it("새 부착은 새 스트림이 못 들은 구간 중 옛 스트림이 자른 자리 앞은 공백으로 남기지 않는다") {
                val fixture = fixture(attached = taking())
                every { fixture.handover.handoverCut(sessionId, 1) } returns HandoverCut(500, "")
                every { fixture.connection.sentAudioBytes() } returns 32_000L
                fixture.attach()
                fixture.sendAll(0..9)

                fixture.onProvider.captured(RealtimeTranscriptionEvent.Error("408", "timeout", "request_timeout"))

                eventually { fixture.handler.renewLeases().let { fixture.gaps.isNotEmpty() } }
                fixture.gaps.map { Triple(it.kind, it.startedAtMs, it.endedAtMs) } shouldContainExactly
                    listOf(Triple(TranscriptGap.Kind.UNANSWERED, 500L, 1_000L))
            }

            it("새 부착은 자른 자리 없이 넘기기를 거두면 미뤄 둔 공백을 다 남긴다") {
                val fixture = fixture(attached = taking().copy(durableThroughSeq = 4))
                val dead = java.util.concurrent.atomic.AtomicBoolean()
                fixture.fromDiesWhen(dead)
                fixture.attach()

                listOf(10, 5, 6, 7, 8, 9).forEach { fixture.frame(it) }
                dead.set(true)

                eventually { fixture.handler.renewLeases().let { fixture.gaps.isNotEmpty() } }
                fixture.gaps.map { Triple(it.kind, it.startedAtMs, it.endedAtMs) } shouldContainExactly
                    listOf(Triple(TranscriptGap.Kind.NOT_SENT, 500L, 1_000L))
                verify { fixture.handover.abandonHandover(sessionId, 1) }
            }

            it("새 부착은 자른 자리 없이 옛 서버가 살아 있다고 적기를 멈추면 시한을 기다리지 않고 가장 늦게 저장된 발화로 잇는다") {
                MeterCapture().use { meters ->
                    val fixture = fixture(attached = taking())
                    val saved = fixture.saved()
                    val dead = java.util.concurrent.atomic.AtomicBoolean()
                    fixture.fromDiesWhen(dead)
                    every { fixture.handover.lastTranscribed(sessionId, any()) } returns
                        HandoverCut(250, "기다린 탓으로 보입니다.")
                    fixture.attach()
                    fixture.sendAll(0..19)

                    fixture.tokens(tok(" 보", 300, 360), tok("입", 360, 400), tok("니", 400, 440), tok("다.", 460, 470))
                    fixture.tokens(tok(" 1", 1_600, 1_660), tok("0", 1_660, 1_700), tok("번", 1_700, 1_760), end)
                    dead.set(true)

                    eventually { saved.isNotEmpty() }
                    saved shouldContainExactly listOf("10번")
                    verify { fixture.handover.abandonHandover(sessionId, 1) }
                    meters.counter("transcription.handover.cut", "cause", "from_dead", "published", "false") shouldBe
                        1.0
                }
            }

            it("새 부착은 stop 에서 자른 자리를 끝내 못 받으면 가장 늦게 저장된 발화로 이어 완료 전에 낸다") {
                val fixture =
                    fixture(
                        attached = taking(),
                        waits = periodsShortened.copy(handoverReserve = Duration.ofMillis(300)),
                    )
                val saved = fixture.saved()
                every { fixture.handover.lastTranscribed(sessionId, any()) } returns HandoverCut(250, "기다린 탓으로 보입니다.")
                val sink = fixture.attach()
                fixture.sendAll(0..19)
                fixture.tokens(tok(" 보", 300, 360), tok("입", 360, 400), tok("니", 400, 440), tok("다.", 460, 470))
                fixture.tokens(tok(" 1", 1_600, 1_660), tok("0", 1_660, 1_700), tok("번", 1_700, 1_760))

                fixture.handler.stop(sessionId, "socket-1", 19)

                saved shouldContainExactly listOf("10번")
                sink.events.last() shouldBe TranscriptionStreamEvent.Completed(sessionId)
            }

            it("새 부착은 업체 오류로 스트림이 끊긴 뒤 stop 해도 `<end>` 없는 확정을 낸다") {
                val fixture = fixture(attached = taking())
                val saved = fixture.saved()
                every { fixture.handover.handoverCut(sessionId, 1) } returns HandoverCut(250, "기다린 탓으로 보입니다.")
                fixture.attach()
                fixture.sendAll(0..19)
                fixture.tokens(tok(" 보", 300, 360), tok("입", 360, 400), tok("니", 400, 440), tok("다.", 460, 470))
                fixture.tokens(tok(" 1", 1_600, 1_660), tok("0", 1_660, 1_700), tok("번", 1_700, 1_720))
                fixture.onProvider.captured(RealtimeTranscriptionEvent.Error("408", "timeout", "request_timeout"))
                verify(timeout = 1_000) { fixture.connection.close() }

                fixture.handler.stop(sessionId, "socket-1", 19)

                eventually { saved.isNotEmpty() }
                saved shouldContainExactly listOf("10번")
            }

            it("새 부착은 든 채로 업체 오류로 스트림이 끝나면 그 자리를 발화 끝으로 잇는다") {
                val fixture = fixture(attached = taking())
                val saved = fixture.saved()
                val cut = java.util.concurrent.atomic.AtomicReference<HandoverCut?>()
                every { fixture.handover.handoverCut(sessionId, 1) } answers { cut.get() }
                fixture.attach()
                fixture.sendAll(0..19)
                fixture.tokens(tok(" 보", 300, 360), tok("입", 360, 400), tok("니", 400, 440), tok("다.", 460, 470))
                fixture.tokens(tok(" 1", 1_800, 1_860), tok("0", 1_860, 1_900), tok("번", 1_900, 1_920))
                fixture.onProvider.captured(RealtimeTranscriptionEvent.Error("408", "timeout", "request_timeout"))
                verify(timeout = 1_000) { fixture.connection.close() }

                cut.set(HandoverCut(250, "기다린 탓으로 보입니다.", atEnd = true))

                eventually { saved.isNotEmpty() }
                saved shouldContainExactly listOf("10번")
            }

            it("새 부착은 넘겨받는 중 드레인되면 자른 자리를 시한까지 기다려 든 것을 낸 뒤 끝낸다") {
                val fixture = fixture(
                    attached = taking(),
                    waits = noEndpointWait.copy(handoverReserve = Duration.ofSeconds(1)),
                )
                val saved = fixture.saved()
                every { fixture.handover.lastTranscribed(sessionId, any()) } returns HandoverCut(250, "기다린 탓으로 보입니다.")
                fixture.attach()
                fixture.sendAll(0..19)
                fixture.tokens(tok(" 보", 300, 360), tok("입", 360, 400), tok("니", 400, 440), tok("다.", 460, 470))
                fixture.tokens(tok(" 1", 1_600, 1_660), tok("0", 1_660, 1_700), tok("번", 1_700, 1_720), end)

                fixture.handler.drainAll(Duration.ofSeconds(1))

                saved shouldContainExactly listOf("10번")
            }

            it("새 부착은 끝나는 길에서 업체 스트림이 다 닫힌 뒤에 이어, 닫히는 동안 온 겹친 확정도 이음매에서 뗀다") {
                val fixture = fixture(attached = taking())
                val saved = fixture.saved()
                every { fixture.handover.handoverCut(sessionId, 1) } returns
                    HandoverCut(1_000, "문제로 보입니다.", atEnd = true)
                val sending = CountDownLatch(1)
                val unblock = CountDownLatch(1)
                val sent = java.util.concurrent.atomic.AtomicInteger()
                every { fixture.connection.sendAudio(any()) } answers {
                    if (sent.incrementAndGet() == 21) {
                        sending.countDown()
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
                awaitInside(ending, SonioxBranch::class, "close")
                fixture.tokens(tok(" 보입니다.", 1_100, 1_400), end, tok(" 다음", 2_800, 3_000), end)
                unblock.countDown()
                ending.join(Duration.ofSeconds(10)) shouldBe true

                eventually { saved.isNotEmpty() }
                Thread.sleep(100)
                saved shouldContainExactly listOf("다음")
            }

            it("새 부착은 이을 때마다 이음 규칙과 억지로 이었는지를 센다") {
                MeterCapture().use { meters ->
                    val fixture = fixture(attached = taking())
                    val saved = fixture.saved()
                    every { fixture.handover.handoverCut(sessionId, 1) } returns
                        HandoverCut(250, "기다린 탓으로 보입니다.", atEnd = true)
                    fixture.attach()
                    fixture.sendAll(0..19)

                    fixture.tokens(tok(" 보", 300, 360), tok("입", 360, 400), tok("니", 400, 440), tok("다.", 460, 470))
                    fixture.tokens(tok(" 1", 1_600, 1_660), tok("0", 1_660, 1_700), tok("번", 1_700, 1_760), end)

                    eventually { saved.isNotEmpty() }
                    meters.counter("transcription.handover.splice", "rule", "align", "forced", "false") shouldBe 1.0
                }
            }

            it("새 부착은 새 스트림이 자른 자리 뒤 소리부터 들었으면 아무것도 떼지 않는다") {
                val fixture = fixture(attached = taking().copy(durableThroughSeq = 9))
                val saved = fixture.saved()
                every { fixture.handover.handoverCut(sessionId, 1) } returns HandoverCut(1_000, "네", atEnd = false)
                fixture.attach()
                (10..29).forEach { fixture.frame(it) }
                verify(timeout = 1_000, exactly = 20) { fixture.connection.sendAudio(any()) }

                fixture.tokens(tok(" 네", 60, 360), end, tok(" 다음", 1_800, 2_000), end)

                eventually { saved.size == 2 }
                saved shouldContainExactly listOf("네", "다음")
            }

            it("새 부착은 대신 쓸 이음매를 든 말의 끝보다 앞에 끝난 발화에서 고른다") {
                val fixture = fixture(attached = taking())
                val saved = fixture.saved()
                val dead = java.util.concurrent.atomic.AtomicBoolean()
                fixture.fromDiesWhen(dead)
                val latest = listOf(HandoverCut(250, "기다린 탓으로 보입니다."), HandoverCut(9_000, "다음 부착이 적은 말"))
                every { fixture.handover.lastTranscribed(sessionId, any()) } answers {
                    val until = secondArg<Long?>()
                    latest.filter { until == null || it.cutMs <= until }.maxByOrNull { it.cutMs }
                }
                fixture.attach()
                fixture.sendAll(0..19)
                fixture.tokens(tok(" 보", 300, 360), tok("입", 360, 400), tok("니", 400, 440), tok("다.", 460, 470))
                fixture.tokens(tok(" 1", 1_600, 1_660), tok("0", 1_660, 1_700), tok("번", 1_700, 1_760), end)
                fixture.tokens(tok(" 다음", 3_200, 3_400), end)
                dead.set(true)

                eventually { saved.size == 2 }
                saved shouldContainExactly listOf("10번", "다음")
            }

            it("새 부착은 겹치는 중 stop 을 받으면 옛 스트림이 자를 때까지 기다려 그 뒤만 내고 끝낸다") {
                val fixture = fixture(attached = taking())
                val saved = fixture.saved()
                val cut = java.util.concurrent.atomic.AtomicReference<HandoverCut?>()
                every { fixture.handover.handoverCut(sessionId, 1) } answers { cut.get() }
                val sink = fixture.attach()
                fixture.sendAll(0..19)
                fixture.tokens(tok(" 보", 300, 360), tok("입", 360, 400), tok("니", 400, 440), tok("다.", 460, 470))
                fixture.tokens(tok(" 1", 1_600, 1_660), tok("0", 1_660, 1_700), tok("번", 1_700, 1_760))

                val stopping = Thread.ofVirtual().start { fixture.handler.stop(sessionId, "socket-1", 19) }
                awaitInside(stopping, HandoverReceiver::class, "awaitCut")
                cut.set(HandoverCut(250, "기다린 탓으로 보입니다."))
                stopping.join(Duration.ofSeconds(10)) shouldBe true

                saved shouldContainExactly listOf("10번")
                sink.events.last() shouldBe TranscriptionStreamEvent.Completed(sessionId)
            }

            it("새 부착은 넘겨받는 중 밀려나도 든 것을 곧바로 내지 않고, 옛 스트림이 자른 자리를 기다려 그 뒤만 낸다") {
                val fixture = fixture(attached = taking())
                val saved = fixture.saved()
                val cut = java.util.concurrent.atomic.AtomicReference<HandoverCut?>()
                every { fixture.handover.handoverCut(sessionId, 1) } answers { cut.get() }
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
    })
