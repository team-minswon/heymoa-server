package com.heymoa.transcription.application

import com.heymoa.shared.application.Traffic
import com.heymoa.support.metrics.MeterCapture
import com.heymoa.transcription.application.dto.PersistTranscriptSegmentCommand
import com.heymoa.transcription.application.dto.TranscriptSegmentResult
import com.heymoa.transcription.domain.TranscriptToken
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.springframework.context.ApplicationEventPublisher
import java.time.Clock
import java.time.Duration
import java.util.concurrent.locks.ReentrantLock

/** 버려진 발화가 글자 보존 지표(`gap.duration`)에 들어가는지 본다 (APP-877). */
class UtteranceWriterTest :
    DescribeSpec({
        fun token(text: String, startMs: Long, endMs: Long, isFinal: Boolean) =
            TranscriptToken(text, startMs, endMs, isFinal, confidence = null, language = null)

        fun writer(
            persist: PersistTranscriptSegmentHandler,
            maxUtteranceLength: Duration = Duration.ZERO,
            finalLatency: (Long) -> Duration? = { null },
        ) = UtteranceWriter(
            sessionId = "0HZX2K7M9Q4AB",
            noteId = "0HZX2K7M9Q4AC",
            lock = ReentrantLock(),
            persistTranscriptSegmentHandler = persist,
            metrics = TranscriptionMetrics(),
            traffic = Traffic.USER,
            eventPublisher = mockk<ApplicationEventPublisher>(relaxed = true),
            clock = Clock.systemUTC(),
            emit = { true },
            showsPartial = { false },
            finalLatency = finalLatency,
            onQueued = {},
            maxUtteranceLength = maxUtteranceLength,
        )

        describe("발화 저장 줄이 상한을 넘으면") {
            it("버린 발화의 시간을 gap.duration{kind=queue_overflow} 에 더한다") {
                MeterCapture().use { meters ->
                    // DB 에 닿지 못한다 — 저장이 늘 실패해 발화가 줄에 쌓인다
                    val persist = mockk<PersistTranscriptSegmentHandler> {
                        every { this@mockk(any()) } throws IllegalStateException("db down")
                    }
                    val writer = writer(persist)

                    // 발화마다 1초. 상한(200)을 하나 넘기면 가장 오래된 하나가 버려진다
                    repeat(201) { i ->
                        val start = i * 2_000L
                        writer.accept(
                            listOf(
                                token("말$i", start, start + 1_000, true),
                                token("<end>", start + 1_000, start + 1_000, true),
                            ),
                        ) { it }
                    }

                    meters.counter("transcription.gap.duration", "kind", "queue_overflow", "traffic", "user") shouldBe
                        1_000.0
                    writer.pendingCount() shouldBe 200
                }
            }
        }

        it("회의 삭제 후 대기 발화를 비우고 늦은 업체 발화를 다시 쌓지 않는다") {
            var attempts = 0
            val persist = mockk<PersistTranscriptSegmentHandler> {
                every { this@mockk(any()) } answers {
                    attempts++
                    throw IllegalStateException("db down")
                }
            }
            val writer = writer(persist)
            val tokens = listOf(token("발화", 0, 1000, true), token("<end>", 1000, 1000, true))
            writer.accept(tokens) { it }
            writer.pendingCount() shouldBe 1
            writer.discard()
            writer.accept(tokens) { it }
            writer.drain()
            writer.flushPending()

            writer.pendingCount() shouldBe 0
            writer.tail() shouldBe ""
            attempts shouldBe 1
        }

        describe("확정이 길이 상한을 넘으면") {
            it("앞부분을 행으로 저장하되 발화 끝에서 저장까지의 지표에는 넣지 않는다") {
                val saved = mutableListOf<String>()
                val persist = mockk<PersistTranscriptSegmentHandler> {
                    every { this@mockk(any()) } answers {
                        val utterance = firstArg<PersistTranscriptSegmentCommand>().utterance
                        TranscriptSegmentResult(
                            segmentId = "S${saved.size}",
                            transcriptionSessionId = "0HZX2K7M9Q4AB",
                            sequence = saved.size.toLong(),
                            text = utterance.text,
                            startedAtMs = utterance.startedAtMs,
                            endedAtMs = utterance.endedAtMs,
                        ).also { saved += utterance.text }
                    }
                }
                var latencyLookups = 0
                val writer = writer(persist, Duration.ofSeconds(10)) {
                    latencyLookups++
                    null
                }
                // 숨 쉴 틈 없이 30초. 업체가 발화 끝을 안 주다가 마지막에 준다
                val words = (0 until 60).map { i -> token(" 말$i", i * 500L, i * 500L + 400, true) }

                writer.accept(words + token("<end>", 29_900, 29_900, true)) { it }

                saved.size shouldBe 3
                // 발화 끝 표시로 닫은 마지막 행만 지표에 든다
                latencyLookups shouldBe 1
            }
        }

        describe("발화 끝에서 낼 발화 없이 확정 전 말만 버리면") {
            it("그 말의 시간을 gap.duration{kind=discarded_partial} 에 더한다") {
                MeterCapture().use { meters ->
                    val writer = writer(mockk(relaxed = true))
                    writer.accept(listOf(token("안녕", 0, 400, false))) { it }

                    writer.accept(listOf(token("<end>", 400, 400, true))) { it }

                    meters.counter(
                        "transcription.gap.duration",
                        "kind",
                        "discarded_partial",
                        "traffic",
                        "user",
                    ) shouldBe
                        400.0
                }
            }

            it("발화가 나오면 세지 않는다") {
                MeterCapture().use { meters ->
                    val writer = writer(mockk(relaxed = true))
                    writer.accept(listOf(token("안녕", 0, 400, false))) { it }

                    writer.accept(listOf(token("안녕", 0, 400, true), token("<end>", 400, 400, true))) { it }

                    meters.counter("transcription.gap.duration", "kind", "discarded_partial") shouldBe 0.0
                }
            }
        }
    })
