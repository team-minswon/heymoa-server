package com.heymoa.diarization.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

/**
 * 발화 하나에 어느 화자를 붙일지 (APP-420). **순수하다.**
 *
 * **같은 입력에 같은 결과가 나와야 한다.** 재실행이 다른 답을 내면 사람이 붙인 이름과
 * 어긋나고, 그 어긋남은 재현이 안 된다.
 */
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

                // A 는 1000..2000 로 1초, B 는 2000..5000 로 3초
                winner shouldBe "B"
            }

            it("한 화자의 여러 turn 을 합산한다") {
                // **가장 긴 turn 하나로 고르면 B 가 이긴다.** 실제로 더 많이 말한 것은 A 인데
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

                // A 합 9초, B 합 8초
                winner shouldBe "A"
            }

            it("겹침이 0 이면 안 붙인다") {
                // 가까운 화자를 끌어오지 않는다. 비어 있는 것이 틀린 이름보다 낫다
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

                // 둘 다 2초. B 의 turn 이 더 이르다
                winner shouldBe "B"
            }

            it("겹침도 시작도 같으면 라벨 순으로 이긴다") {
                // **세 번째까지 가면 반드시 하나로 결정된다.** 라벨이 유일하기 때문이다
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
                // **여기서 재면 공짜다.** 이 비율이 크면 발화를 쪼갤 근거가 된다
                SpeakerOverlap.contested(0, 4_000, listOf(turn("A", 0, 2_000), turn("B", 2_000, 4_000))) shouldBe true
            }

            it("한 화자만 겹치면 안 다툰 문장이다") {
                SpeakerOverlap.contested(0, 4_000, listOf(turn("A", 0, 2_000), turn("A", 2_000, 4_000))) shouldBe false
            }

            it("아무도 안 겹치면 안 다툰 문장이다") {
                SpeakerOverlap.contested(0, 1_000, listOf(turn("A", 5_000, 9_000))) shouldBe false
            }
        }
        // 공급자가 프레임(60ms) 하나만 정렬해 준 발화는 끝이 가짜다 (APP-478). 끝만 늘려서 본다.
        describe("SpeakerOverlap.probeEnd") {
            it("한 프레임으로 무너진 발화는 끝을 500ms 까지 늘린다") {
                SpeakerOverlap.probeEnd(1_000, 1_060, null) shouldBe 1_500
            }

            it("폭이 정상인 발화는 늘리지 않는다") {
                SpeakerOverlap.probeEnd(1_000, 1_400, null) shouldBe 1_400
                SpeakerOverlap.probeEnd(1_000, 1_120, null) shouldBe 1_120
            }

            // 늘리는 것은 이 발화의 끝을 모르기 때문이지 옆 발화를 가져오려는 것이 아니다
            it("다음 발화 시작을 넘지 않는다") {
                SpeakerOverlap.probeEnd(1_000, 1_060, 1_200) shouldBe 1_200
            }

            // 발화는 겹쳐 저장될 수 있다. 다음 시작을 그대로 쓰면 창이 원래보다 짧아진다
            it("다음 발화가 이 발화 안에서 시작해도 원래 끝보다 줄지 않는다") {
                SpeakerOverlap.probeEnd(1_000, 1_060, 1_020) shouldBe 1_060
            }

            it("늘린 끝은 열린 경계라 한계에서 시작하는 turn 과는 안 겹치고 1ms 안쪽이면 겹친다") {
                val end = SpeakerOverlap.probeEnd(1_000, 1_060, null)
                SpeakerOverlap.winner(1_000, end, listOf(turn("A", 1_500, 2_000))) shouldBe null
                SpeakerOverlap.winner(1_000, end, listOf(turn("A", 1_499, 2_000))) shouldBe "A"
            }

            // 2 초 뒤에 시작하는 turn 은 같은 발화가 아니다
            it("그럴듯한 발화 길이 너머의 turn 은 끌어오지 않는다") {
                val end = SpeakerOverlap.probeEnd(1_000, 1_060, null)
                SpeakerOverlap.winner(1_000, end, listOf(turn("A", 3_000, 4_000))) shouldBe null
            }
        }
    })
