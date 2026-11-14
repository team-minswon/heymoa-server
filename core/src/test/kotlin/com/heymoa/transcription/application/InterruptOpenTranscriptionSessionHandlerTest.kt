package com.heymoa.transcription.application

import com.heymoa.note.domain.Note
import com.heymoa.shared.application.ProjectReader
import com.heymoa.shared.application.TestTraffic
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.shared.domain.TranscriptionSessionStatus
import com.heymoa.support.metrics.MeterCapture
import com.heymoa.transcription.domain.TranscriptionSession
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import java.time.Instant

class InterruptOpenTranscriptionSessionHandlerTest :
    DescribeSpec({
        val closedAt = Instant.parse("2026-09-29T00:00:00Z")

        fun handler(metrics: TranscriptionMetrics = TranscriptionMetrics()) = InterruptOpenTranscriptionSessionHandler(
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk<AudioObjectRepository> {
                every { findAllBySessionId(any()) } returns emptyList()
                every { existsByNoteId(any()) } returns false
            },
            mockk(relaxed = true),
            mockk<TranscriptSegmentRepository> { every { maxEndedAtMs(any()) } returns null },
            metrics,
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
        )

        fun session(status: TranscriptionSessionStatus = TranscriptionSessionStatus.ACTIVE) =
            mockk<TranscriptionSession>(relaxed = true) {
                every { id } returns "S"
                every { this@mockk.status } returns status
                every { leaseHeld(closedAt) } returns false
                every { audioSamples } returns null
                every { captureOriginSamples } returns 0L
                every { sampleRate } returns null
                every { noteOffsetMs } returns null
                every { startedAt } returns closedAt.minusSeconds(90)
            }

        fun note() = mockk<Note>(relaxed = true) {
            every { id } returns "N"
            every { projectId } returns "P"
            every { meetingStartedAt } returns closedAt
        }

        fun MeterCapture.sealedCauses() = listOf("abandoned", "ended_while_recording").associateWith {
            counter("transcription.session.sealed", "seal", "TRUNCATED", "cause", it)
        }.filterValues { it > 0 }

        // 리스가 식어 스트림이 봉인하지 못할 세션을 이 자리가 대신 봉인한다 (APP-755)
        describe("리스가 식은 녹음 세션을 닫으며 봉인할 때") {
            it("회의 종료가 닫았으면 ended_while_recording 이다") {
                MeterCapture().use { meters ->
                    handler().interrupt(note(), session(), TranscriptionSessionEndReason.MEETING_ENDED, closedAt)

                    meters.sealedCauses() shouldBe mapOf("ended_while_recording" to 1.0)
                }
            }

            it("워치독·새 시작이 닫았으면 abandoned 다") {
                MeterCapture().use { meters ->
                    handler().interrupt(note(), session(), TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT, closedAt)

                    meters.sealedCauses() shouldBe mapOf("abandoned" to 1.0)
                }
            }
        }

        // 7일 동안 중단 0 이었는데 워치독 종료 WARN 은 9건이었다. 스트림이 사라진 세션은 어느 인스턴스도 안 셌다 (APP-755)
        describe("녹음 세션을 닫으면") {
            it("중단을 닫은 까닭과 세션 길이로 한 번 센다") {
                MeterCapture().use { meters ->
                    handler().interrupt(note(), session(), TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT, closedAt)

                    meters.counter("transcription.session.interrupted", "reason", "HEARTBEAT_TIMEOUT") shouldBe 1.0
                    meters.timerTotalMs("transcription.session.duration", "result", "interrupted") shouldBe 90_000.0
                }
            }

            it("READY 세션은 녹음이 아니라 세지 않는다") {
                MeterCapture().use { meters ->
                    handler().interrupt(
                        note(),
                        session(TranscriptionSessionStatus.READY),
                        TranscriptionSessionEndReason.READY_TIMEOUT,
                        closedAt,
                    )

                    meters.counter("transcription.session.interrupted") shouldBe 0.0
                }
            }

            it("시험 워크스페이스의 회의면 봉인과 중단을 traffic=test 로 센다") {
                val projects = mockk<ProjectReader> {
                    every { findById("P") } returns mockk { every { workspaceId } returns "W-TEST" }
                }
                MeterCapture().use { meters ->
                    handler(TranscriptionMetrics(TestTraffic(setOf("W-TEST")), projects))
                        .interrupt(note(), session(), TranscriptionSessionEndReason.MEETING_ENDED, closedAt)

                    meters.counter("transcription.session.interrupted", "traffic", "test") shouldBe 1.0
                    meters.counter("transcription.session.sealed", "traffic", "test") shouldBe 1.0
                    meters.counter("transcription.session.sealed", "traffic", "user") shouldBe 0.0
                }
            }
        }
    })
