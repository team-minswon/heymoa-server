package com.heymoa.transcription.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

class TranscriptGapsTest :
    DescribeSpec({
        val sessionId = "0HZX2K7M9Q4AB"

        fun gap(kind: TranscriptGap.Kind, from: Long, to: Long, epoch: Int = 2) =
            TranscriptGap.create(sessionId, epoch, kind, from, to)

        fun List<TranscriptGaps.Gap>.spans() = map { it.startedAtMs to it.endedAtMs }

        describe("보이는 전사 공백은") {
            it("발화가 없으면 기록 그대로다") {
                TranscriptGaps.visible(listOf(gap(TranscriptGap.Kind.TRIM, 1_000, 6_000)), emptyList()).spans() shouldBe
                    listOf(1_000L to 6_000L)
            }

            // D-15. 오차가 앞뒤 수 초라 기록이 저장된 발화를 덮을 수 있다. 말이 남은 곳에 「받아쓰지 못했어요」를 그리면 거짓이다
            it("발화가 덮는 부분을 빼고 남은 조각으로 나뉜다") {
                val visible = TranscriptGaps.visible(
                    listOf(gap(TranscriptGap.Kind.UNANSWERED, 0, 20_000)),
                    listOf(8_000L to 11_000L, 18_000L to 25_000L),
                )

                visible.spans() shouldContainExactly listOf(0L to 8_000L, 11_000L to 18_000L)
            }

            it("발화가 다 덮으면 남기지 않는다") {
                TranscriptGaps.visible(
                    listOf(gap(TranscriptGap.Kind.NOT_SENT, 1_000, 3_000)),
                    listOf(500L to 2_000L, 2_000L to 3_500L),
                ).shouldBeEmpty()
            }

            // 운영 PRO-51 검증 5: 15초 끊김 뒤 업체가 끊기기 전 말과 다시 붙은 뒤 말을 한 발화로 이어(62.2~71.5초)
            // 보내지 않은 구간(65.1~70.4초)을 통째로 덮었다. 14번 문장이 표시 없이 사라졌다
            it("업체로 가지 않은 구간을 한 발화가 걸쳐 덮으면 이어 붙인 흔적이라 가리지 않는다") {
                TranscriptGaps.visible(
                    listOf(
                        gap(TranscriptGap.Kind.NOT_SENT, 65_100, 70_400),
                        gap(TranscriptGap.Kind.TRIM, 80_000, 84_000),
                    ),
                    listOf(62_220L to 71_540L, 79_000L to 85_000L),
                ).spans() shouldContainExactly listOf(65_100L to 70_400L, 80_000L to 84_000L)
            }

            // 답 안 한 구간은 경계가 업체 응답 시각이라 수 초 틀린다. 걸친 발화는 실제로 들은 말일 수 있다
            it("답 안 한 구간은 걸친 발화가 덮으면 가린다") {
                TranscriptGaps.visible(
                    listOf(gap(TranscriptGap.Kind.UNANSWERED, 65_100, 70_400)),
                    listOf(62_220L to 71_540L),
                ).shouldBeEmpty()
            }

            // 발화 사이 쉼만 남은 조각을 줄로 그리면 받아쓴 회의가 구멍투성이로 보인다
            it("1초보다 짧게 남은 조각은 버린다") {
                TranscriptGaps.visible(
                    listOf(gap(TranscriptGap.Kind.NOT_SENT, 0, 10_000)),
                    listOf(300L to 4_000L, 4_500L to 9_600L),
                ).shouldBeEmpty()
            }

            it("회의 축 순서로 서고 같은 기록에서 같은 id 를 낸다") {
                val gaps = listOf(
                    gap(TranscriptGap.Kind.UNANSWERED, 30_000, 35_000),
                    gap(TranscriptGap.Kind.TRIM, 10_000, 15_000),
                )

                val first = TranscriptGaps.visible(gaps, listOf(12_000L to 13_000L))
                val second = TranscriptGaps.visible(gaps, listOf(12_000L to 13_000L))

                first.spans() shouldContainExactly listOf(10_000L to 12_000L, 13_000L to 15_000L, 30_000L to 35_000L)
                first.map { it.gapId } shouldBe second.map { it.gapId }
                first.map { it.gapId }.toSet().size shouldBe 3
                first.map { it.kind } shouldContainExactly
                    listOf(TranscriptGap.Kind.TRIM, TranscriptGap.Kind.TRIM, TranscriptGap.Kind.UNANSWERED)
            }
        }
    })
