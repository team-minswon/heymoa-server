package com.heymoa.diarization.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class MergePlanTest :
    DescribeSpec({
        fun piece(captureStart: Long, samples: Long) = MergePlan.Piece("k-$captureStart", captureStart, samples)

        fun part(sessionId: String, noteOffsetMs: Long, vararg pieces: MergePlan.Piece) =
            MergePlan.Part(sessionId, noteOffsetMs, pieces.toList())

        describe("MergePlan") {
            it("세션 오프셋은 앞선 세션들의 소리 샘플 누적합이다") {
                val plan = MergePlan.of(
                    listOf(
                        part("s1", 0, piece(0, 16_000)),
                        part("s2", 60_000, piece(0, 32_000)),
                        part("s3", 90_000, piece(0, 8_000)),
                    ),
                )

                plan.offsetSamplesOf("s1") shouldBe 0L
                plan.offsetSamplesOf("s2") shouldBe 16_000L
                plan.offsetSamplesOf("s3") shouldBe 48_000L
                plan.expectedBytes shouldBe 112_000L
            }

            it("공백이 없으면 합본 위치가 그대로 세션 안 위치다") {
                val plan = MergePlan.of(listOf(part("s1", 0, piece(0, 16_000))))

                plan.toMeetingMs(0) shouldBe 0L
                plan.toMeetingMs(8_000) shouldBe 500L
            }

            it("캡처 공백을 되돌린다") {
                val plan = MergePlan.of(listOf(part("s1", 0, piece(0, 16_000), piece(32_000, 16_000))))

                plan.toMeetingMs(16_000) shouldBe 2_000L
                plan.toMeetingMs(24_000) shouldBe 2_500L
            }

            it("세션의 캡처 원점이 0 이 아니어도 맞는다") {
                // AudioWorklet 의 currentFrame 은 AudioContext 가 생긴 뒤로 계속 올라, 첫 조각이 이미 큰 수를 싣고 옵니다
                val plan = MergePlan.of(listOf(part("s1", 0, piece(5_000_000, 16_000))))

                plan.toMeetingMs(0) shouldBe 0L
                plan.toMeetingMs(8_000) shouldBe 500L
            }

            it("세션에 적힌 원점이 있으면 남은 첫 조각이 아니라 그 원점에서 센다") {
                val plan = MergePlan.of(
                    listOf(MergePlan.Part("s1", 0, listOf(piece(16_000, 16_000)), captureOriginSamples = 0)),
                )

                plan.toMeetingMs(0) shouldBe 1_000L
                plan.toMeetingMs(8_000) shouldBe 1_500L
            }

            it("적힌 원점보다 앞 조각은 세션 시작 자리에 붙는다") {
                val plan = MergePlan.of(
                    listOf(MergePlan.Part("s1", 5_000, listOf(piece(0, 32_000)), captureOriginSamples = 16_000)),
                )

                plan.toMeetingMs(0) shouldBe 5_000L
                plan.toMeetingMs(24_000) shouldBe 5_500L
            }

            it("앞선 세션의 길이가 회의 축에 더해진다") {
                val plan = MergePlan.of(
                    listOf(part("s1", 0, piece(0, 16_000)), part("s2", 1_000, piece(0, 16_000))),
                )

                plan.toMeetingMs(16_000) shouldBe 1_000L
                plan.toMeetingMs(24_000) shouldBe 1_500L
            }

            // 업체가 주는 마지막 구간은 거의 항상 소리 끝(배타적 끝 = 합본 길이)에 닿습니다
            it("구간의 끝이 소리 끝에 닿아도 되짚는다") {
                val plan = MergePlan.of(listOf(part("s1", 0, piece(0, 16_000))))

                plan.exclusiveEndToMeetingMs(16_000) shouldBe plan.toMeetingMs(15_999)
            }

            it("합본 밖을 가리키면 거절한다") {
                val plan = MergePlan.of(listOf(part("s1", 0, piece(0, 16_000))))

                shouldThrow<IllegalArgumentException> { plan.toMeetingMs(16_000) }
                shouldThrow<IllegalArgumentException> { plan.toMeetingMs(-1) }
            }

            it("소리가 없는 세션은 자리를 차지하지 않는다") {
                val plan = MergePlan.of(
                    listOf(part("s1", 0, piece(0, 16_000)), part("빈", 500), part("s3", 1_000, piece(0, 8_000))),
                )

                plan.offsetSamplesOf("s3") shouldBe 16_000L
                plan.toMeetingMs(16_000) shouldBe 1_000L
            }

            it("조립할 것이 하나도 없으면 거절한다") {
                shouldThrow<IllegalArgumentException> { MergePlan.of(emptyList()) }
                shouldThrow<IllegalArgumentException> { MergePlan.of(listOf(part("빈", 0))) }
            }

            it("조각 순서를 캡처 위치로 세운다") {
                val plan = MergePlan.of(listOf(part("s1", 0, piece(32_000, 16_000), piece(0, 16_000))))

                plan.parts.single().pieces.map { it.captureStartSamples } shouldBe listOf(0L, 32_000L)
                plan.toMeetingMs(16_000) shouldBe 2_000L
            }
        }
    })

private fun MergePlan.offsetSamplesOf(transcriptionSessionId: String): Long =
    parts.takeWhile { it.transcriptionSessionId != transcriptionSessionId }.sumOf { it.audioSamples }
