package com.heymoa.diarization.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

/**
 * 합본 안의 위치를 **회의 축으로 되짚는다.**
 *
 * 되짚기가 두 단계인 것이 이 클래스의 존재 이유다.
 *
 * ```
 * 합본        소리가 있는 샘플만           ← 캡처 공백이 빠져 있다
 * 세션 캡처축  소리 + 그 사이의 공백        ← audio_samples ≤ capture_span_samples
 * 회의 축      note_offset_ms + 캡처축
 * ```
 *
 * **한 단계를 빼먹으면 공백이 있는 회의에서 화자가 통째로 밀린다.** 값이 있고 그럴듯해서
 * 아무도 못 알아챈다.
 */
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
                // 조각 둘 사이에 16000 샘플(1초) 공백이 있다. 합본에는 그 1초가 없다
                val plan = MergePlan.of(listOf(part("s1", 0, piece(0, 16_000), piece(32_000, 16_000))))

                // 합본 16000 = 두 번째 조각의 첫 샘플 = 캡처 32000 = 2초
                plan.toMeetingMs(16_000) shouldBe 2_000L
                // **공백을 안 되돌리면 여기가 1초로 나온다.** 화자가 1초씩 앞으로 밀린다
                plan.toMeetingMs(24_000) shouldBe 2_500L
            }

            it("세션의 캡처 원점이 0 이 아니어도 맞는다") {
                // AudioWorklet 의 currentFrame 은 AudioContext 가 생긴 뒤로 계속 오른다 —
                // 세션의 첫 조각이 이미 큰 수를 싣고 온다
                val plan = MergePlan.of(listOf(part("s1", 0, piece(5_000_000, 16_000))))

                plan.toMeetingMs(0) shouldBe 0L
                plan.toMeetingMs(8_000) shouldBe 500L
            }

            // 전사는 첫 조각으로 원점을 잡았는데 그 조각이 S3 에 끝내 안 남으면, 남은 첫 조각으로 다시 유도한 원점이
            // 늦어져 화자 구간이 빠진 길이만큼 앞당겨졌다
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

            // 업체가 주는 마지막 구간은 거의 항상 소리 끝에 닿는다. 끝은 배타적이라 합본
            // 길이와 같은데, 그것을 「밖」으로 보면 마지막 화자의 마지막 turn 이 통째로 버려진다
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
                // 조회가 순서를 보장 안 해도 합본은 캡처 순서여야 한다
                val plan = MergePlan.of(listOf(part("s1", 0, piece(32_000, 16_000), piece(0, 16_000))))

                plan.parts.single().pieces.map { it.captureStartSamples } shouldBe listOf(0L, 32_000L)
                plan.toMeetingMs(16_000) shouldBe 2_000L
            }
        }
    })

private fun MergePlan.offsetSamplesOf(transcriptionSessionId: String): Long =
    parts.takeWhile { it.transcriptionSessionId != transcriptionSessionId }.sumOf { it.audioSamples }
