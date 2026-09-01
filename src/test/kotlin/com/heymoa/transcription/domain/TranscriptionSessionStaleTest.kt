package com.heymoa.transcription.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import java.time.Instant

class TranscriptionSessionStaleTest :
    DescribeSpec({
        val start = Instant.parse("2026-09-01T00:00:00Z")

        describe("isStale 은") {
            it("조각이 deadline 이전에 끊긴 ACTIVE 세션을 stale 로 본다") {
                val session = TranscriptionSession.create("0HZX2K7M9Q4AA", start.plusSeconds(600))
                session.activate(start, noteOffsetMs = 0, sampleRate = 16_000, channelCount = 1)
                session.touchChunk(start.plusSeconds(10))

                session.isStale(start.plusSeconds(310)) shouldBe true
            }

            it("조각이 최근에 온 세션은 stale 이 아니다") {
                val session = TranscriptionSession.create("0HZX2K7M9Q4AA", start.plusSeconds(600))
                session.activate(start, noteOffsetMs = 0, sampleRate = 16_000, channelCount = 1)
                session.touchChunk(start.plusSeconds(320))

                session.isStale(start.plusSeconds(310)) shouldBe false
            }

            it("조각이 한 번도 안 온 세션은 startedAt 으로 판정한다") {
                val session = TranscriptionSession.create("0HZX2K7M9Q4AA", start.plusSeconds(600))
                session.activate(start, noteOffsetMs = 0, sampleRate = 16_000, channelCount = 1)

                session.isStale(start.plusSeconds(310)) shouldBe true
            }

            it("ACTIVE 가 아니면 stale 이 아니다") {
                val session = TranscriptionSession.create("0HZX2K7M9Q4AA", start.plusSeconds(600))

                session.isStale(start.plusSeconds(310)) shouldBe false
            }
        }
    })
