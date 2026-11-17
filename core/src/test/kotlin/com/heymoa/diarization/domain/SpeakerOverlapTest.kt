package com.heymoa.diarization.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class SpeakerOverlapTest :
    DescribeSpec({
        fun turn(label: String, start: Long, end: Long) = SpeakerOverlap.Turn(label, start, end)

        describe("SpeakerOverlap.winner") {
            it("겹침이 가장 긴 화자가 이긴다") {
                val winner = SpeakerOverlap.winner(
                    startedAtMs = 1_000,
                    endedAtMs = 5_000,
                    turns = listOf(turn("A", 0, 2_000), turn("B", 2_000, 6_000)),
                )

                winner shouldBe "B"
            }

            it("한 화자의 여러 turn 을 합산한다") {
                val winner = SpeakerOverlap.winner(
                    startedAtMs = 0,
                    endedAtMs = 30_000,
                    turns = listOf(
                        turn("A", 0, 3_000),
                        turn("A", 10_000, 13_000),
                        turn("A", 20_000, 23_000),
                        turn("B", 4_000, 12_000),
                    ),
                )

                winner shouldBe "A"
            }

            it("겹침이 0 이면 안 붙인다") {
                SpeakerOverlap.winner(0, 1_000, listOf(turn("A", 5_000, 9_000))) shouldBe null
            }

            it("turn 이 없으면 안 붙인다") {
                SpeakerOverlap.winner(0, 1_000, emptyList()) shouldBe null
            }

            it("경계만 닿는 것은 겹침이 아니다") {
                SpeakerOverlap.winner(1_000, 2_000, listOf(turn("A", 2_000, 3_000))) shouldBe null
                SpeakerOverlap.winner(1_000, 2_000, listOf(turn("A", 0, 1_000))) shouldBe null
            }

            it("겹침이 같으면 더 이른 turn 을 가진 화자가 이긴다") {
                val winner = SpeakerOverlap.winner(
                    startedAtMs = 0,
                    endedAtMs = 4_000,
                    turns = listOf(turn("B", 0, 2_000), turn("A", 2_000, 4_000)),
                )

                winner shouldBe "B"
            }

            it("겹침도 시작도 같으면 라벨 순으로 이긴다") {
                val winner = SpeakerOverlap.winner(
                    startedAtMs = 0,
                    endedAtMs = 2_000,
                    turns = listOf(turn("B", 0, 2_000), turn("A", 0, 2_000)),
                )

                winner shouldBe "A"
            }

            it("turn 순서가 바뀌어도 같은 답이 나온다") {
                val turns = listOf(turn("A", 0, 2_000), turn("B", 0, 2_000), turn("C", 0, 1_000))

                SpeakerOverlap.winner(0, 2_000, turns) shouldBe
                    SpeakerOverlap.winner(0, 2_000, turns.reversed())
            }
        }

        describe("SpeakerOverlap.contested") {
            it("두 화자 이상과 겹치면 다툰 문장이다") {
                SpeakerOverlap.contested(0, 4_000, listOf(turn("A", 0, 2_000), turn("B", 2_000, 4_000))) shouldBe true
            }

            it("한 화자만 겹치면 안 다툰 문장이다") {
                SpeakerOverlap.contested(0, 4_000, listOf(turn("A", 0, 2_000), turn("A", 2_000, 4_000))) shouldBe false
            }

            it("아무도 안 겹치면 안 다툰 문장이다") {
                SpeakerOverlap.contested(0, 1_000, listOf(turn("A", 5_000, 9_000))) shouldBe false
            }
        }
        // 공급자가 프레임(60ms) 하나만 정렬해 준 발화는 끝이 가짜입니다.
        describe("SpeakerOverlap.probeEnd") {
            it("한 프레임으로 무너진 발화는 끝을 500ms 까지 늘린다") {
                SpeakerOverlap.probeEnd(1_000, 1_060, null) shouldBe 1_500
            }

            it("폭이 정상인 발화는 늘리지 않는다") {
                SpeakerOverlap.probeEnd(1_000, 1_400, null) shouldBe 1_400
                SpeakerOverlap.probeEnd(1_000, 1_120, null) shouldBe 1_120
            }

            it("다음 발화 시작을 넘지 않는다") {
                SpeakerOverlap.probeEnd(1_000, 1_060, 1_200) shouldBe 1_200
            }

            it("다음 발화가 이 발화 안에서 시작해도 원래 끝보다 줄지 않는다") {
                SpeakerOverlap.probeEnd(1_000, 1_060, 1_020) shouldBe 1_060
            }

            it("늘린 끝은 열린 경계라 한계에서 시작하는 turn 과는 안 겹치고 1ms 안쪽이면 겹친다") {
                val end = SpeakerOverlap.probeEnd(1_000, 1_060, null)
                SpeakerOverlap.winner(1_000, end, listOf(turn("A", 1_500, 2_000))) shouldBe null
                SpeakerOverlap.winner(1_000, end, listOf(turn("A", 1_499, 2_000))) shouldBe "A"
            }

            it("그럴듯한 발화 길이 너머의 turn 은 끌어오지 않는다") {
                val end = SpeakerOverlap.probeEnd(1_000, 1_060, null)
                SpeakerOverlap.winner(1_000, end, listOf(turn("A", 3_000, 4_000))) shouldBe null
            }
        }
    })
