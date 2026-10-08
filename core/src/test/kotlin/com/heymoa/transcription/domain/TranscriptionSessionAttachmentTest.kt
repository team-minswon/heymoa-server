package com.heymoa.transcription.domain

import com.heymoa.shared.domain.TranscriptionSessionEndReason
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import java.time.Instant

class TranscriptionSessionAttachmentTest :
    DescribeSpec({
        val start = Instant.parse("2026-09-01T00:00:00Z")

        fun active() = TranscriptionSession.create("0HZX2K7M9Q4AA", "0HZX2K7M9Q4AU", start.plusSeconds(600)).also {
            it.activate(start, noteOffsetMs = 0, sampleRate = 16_000, channelCount = 1)
        }

        describe("부착은") {
            it("붙을 때마다 에포크를 하나 올리고 리스를 15초 연다") {
                val session = active()

                session.attach("tab-a", start)
                session.attach("tab-a", start.plusSeconds(3))

                session.ownerEpoch shouldBe 2
                session.leaseUntil shouldBe start.plusSeconds(18)
            }

            it("리스를 쥔 다른 기기가 있으면 그 기기가 붙어 있다고 본다") {
                val session = active().also { it.attach("tab-a", start) }

                session.heldByAnotherDevice("tab-b", start.plusSeconds(14)) shouldBe true
            }

            it("같은 기기이거나, 기기 표시가 없거나, 리스가 식었으면 막지 않는다") {
                val session = active().also { it.attach("tab-a", start) }

                session.heldByAnotherDevice("tab-a", start.plusSeconds(1)) shouldBe false
                session.heldByAnotherDevice(null, start.plusSeconds(1)) shouldBe false
                session.heldByAnotherDevice("tab-b", start.plusSeconds(15)) shouldBe false
            }
        }

        describe("버려진 세션은") {
            it("리스가 끝난 뒤 창이 지나야 버려진 것이다") {
                val session = active().also { it.attach(null, start) }
                val leaseEnd = start.plusSeconds(15)

                val window = java.time.Duration.ofSeconds(60)

                session.isAbandoned(leaseEnd.plus(window), window) shouldBe false
                session.isAbandoned(leaseEnd.plus(window).plusMillis(1), window) shouldBe true
            }

            it("한 번도 안 붙은 ACTIVE 세션은 시작 시각으로 판정한다") {
                val session = active()

                session.isAbandoned(start.plusSeconds(301), window = java.time.Duration.ofSeconds(300)) shouldBe true
            }

            // 시각은 조건을 만족시켜 둔다. 그래야 status 가드만이 판정을 가른다
            it("시각이 지났어도 ACTIVE 가 아니면 버려진 것이 아니다") {
                val session = active()
                session.interrupt(TranscriptionSessionEndReason.MEETING_ENDED, start.plusSeconds(20))

                session.isAbandoned(start.plusSeconds(900), window = java.time.Duration.ofSeconds(300)) shouldBe false
            }
        }
    })
