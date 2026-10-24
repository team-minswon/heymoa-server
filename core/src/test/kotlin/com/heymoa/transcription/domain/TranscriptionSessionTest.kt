package com.heymoa.transcription.domain

import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.shared.domain.TranscriptionSessionStatus
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant

class TranscriptionSessionTest :
    DescribeSpec({
        val createdAt = Instant.parse("2026-07-13T00:00:00Z")
        val expiresAt = createdAt.plusSeconds(60)

        fun ready() = TranscriptionSession.create("0HZX2K7M9Q4AB", null, expiresAt)

        // 정지 이벤트가 싣는 값이다. 다음 세션의 원점(`MeetingAxis.lengthMs`)과 같아야 화면 시계가 안 튄다
        it("끝난 세션의 회의 축 끝은 봉인된 캡처 길이로 센다") {
            val session = ready().also {
                it.activate(createdAt, 10_000, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
            }
            session.recordAudio(0, 940_000)
            session.complete(createdAt.plusSeconds(60))

            session.recordedDurationMsAt(createdAt.plusSeconds(600)) shouldBe 68_750
        }

        describe("전사 세션 상태를 변경하면") {
            it("오디오 선택값 없이 READY 세션을 생성한다") {
                val session = ready()
                session.noteId shouldBe "0HZX2K7M9Q4AB"
                session.status shouldBe TranscriptionSessionStatus.READY
            }

            it("READY를 ACTIVE로 전환한다") {
                val session = ready()
                session.activate(createdAt, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
                session.status shouldBe TranscriptionSessionStatus.ACTIVE
                session.startedAt shouldBe createdAt
            }

            it("ACTIVE를 COMPLETED로 전환한다") {
                val session = ready().also {
                    it.activate(createdAt, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
                }
                val endedAt = createdAt.plusSeconds(10)
                session.complete(endedAt)
                session.status shouldBe TranscriptionSessionStatus.COMPLETED
                session.endedAt shouldBe endedAt
                session.endReason.shouldBeNull()
            }

            it("READY를 사유와 함께 INTERRUPTED로 전환한다") {
                val session = ready()
                session.interrupt(TranscriptionSessionEndReason.CLIENT_DISCONNECTED, createdAt)
                session.status shouldBe TranscriptionSessionStatus.INTERRUPTED
                session.endReason shouldBe TranscriptionSessionEndReason.CLIENT_DISCONNECTED
            }

            it("종결 상태를 다시 변경할 수 없다") {
                val session = ready().also {
                    it.interrupt(TranscriptionSessionEndReason.INTERNAL_ERROR, createdAt)
                }
                shouldThrow<IllegalArgumentException> {
                    session.activate(createdAt, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
                }
            }

            it("만료 시각 이후 READY 활성화를 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    ready().activate(expiresAt, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
                }
            }

            it("READY가 아닌 세션 활성화를 거부한다") {
                val active = ready().also {
                    it.activate(createdAt, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
                }
                shouldThrow<IllegalArgumentException> {
                    active.activate(createdAt, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
                }
            }

            it("ACTIVE가 아닌 세션 완료를 거부한다") {
                shouldThrow<IllegalArgumentException> { ready().complete(createdAt) }
            }

            it("ACTIVE도 사유와 함께 INTERRUPTED로 전환한다") {
                val session = ready().also {
                    it.activate(createdAt, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
                }
                session.interrupt(TranscriptionSessionEndReason.INTERNAL_ERROR, createdAt)
                session.status shouldBe TranscriptionSessionStatus.INTERRUPTED
            }

            it("READY 만료는 만료 시각 당일을 포함한다") {
                // 경계는 `readyExpiresAt <= now`다. 만료 시각 정각은 이미 만료이고,
                // activate가 그 시각을 거부하는 것과 같은 경계여야 한다.
                ready().isReadyExpired(expiresAt.minusMillis(1)) shouldBe false
                ready().isReadyExpired(expiresAt) shouldBe true
                ready().isReadyExpired(expiresAt.plusMillis(1)) shouldBe true
            }

            it("READY가 아닌 세션은 만료 시각이 지나도 만료로 보지 않는다") {
                val active = ready().also {
                    it.activate(createdAt, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
                }
                active.isReadyExpired(expiresAt.plusSeconds(60)) shouldBe false
            }

            it("종결 상태 중단을 거부한다") {
                val completed = ready().also {
                    it.activate(createdAt, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
                    it.complete(createdAt.plusSeconds(5))
                }
                shouldThrow<IllegalArgumentException> {
                    completed.interrupt(TranscriptionSessionEndReason.INTERNAL_ERROR, createdAt)
                }
            }
        }
    })
