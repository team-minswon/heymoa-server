package com.heymoa.transcription.application

import com.heymoa.common.infra.Traffic
import com.heymoa.support.metrics.MeterCapture
import com.heymoa.transcription.domain.TranscriptToken
import com.heymoa.transcription.infra.TranscriptionMetrics
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.springframework.context.ApplicationEventPublisher
import java.time.Clock
import java.util.concurrent.locks.ReentrantLock

/** 버려진 발화가 글자 보존 지표(`gap.duration`)에 들어가는지 본다 (APP-877). */
class UtteranceWriterTest :
    DescribeSpec({
        fun token(text: String, startMs: Long, endMs: Long, isFinal: Boolean) =
            TranscriptToken(text, startMs, endMs, isFinal, confidence = null, language = null)

        fun writer(persist: PersistTranscriptSegmentHandler) = UtteranceWriter(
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
            finalLatency = { null },
            onQueued = {},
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
