package com.heymoa.transcription.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class HandoverSpliceTest :
    DescribeSpec({
        fun t(text: String, startMs: Long, endMs: Long = startMs + 60) =
            TranscriptToken(text, startMs, endMs, true, null, null)
        fun end() = TranscriptToken(TranscriptToken.END_MARKER, 0, 0, true, null, null)
        fun List<TranscriptToken>.from(index: Int) = drop(index).filterNot { it.isMarker }.joinToString("") { it.text }

        describe("두 스트림 이음매는") {
            it("새 스트림이 옛 끝 글자를 자른 자리 뒤 시각으로 다시 적었으면 그 글자 뒤부터 잇는다") {
                val tokens = listOf(
                    t(" 탓", 44_700), t("으로", 44_900), t(" 보", 45_800), t("입", 45_860), t("니", 45_900),
                    t("다.", 46_020, 46_020), t(" 1", 47_160), t("0", 47_220), t("번", 47_220), end(),
                )

                val splice = HandoverSplice.startIndex(
                    tokens,
                    cutMs = 45_600,
                    tail = "대기열에서 오래 기다린 탓으로 보입니다.",
                    atEnd = true,
                )

                tokens.from(splice.startIndex) shouldBe " 10번"
                splice.rule shouldBe HandoverSplice.Rule.ALIGN
            }

            it("같은 말이 되풀이되면 자른 자리에 가장 가까이 끝난 것을 잡는다") {
                val tokens = listOf(
                    t(" 50", 9_880),
                    t("회", 9_960),
                    t(",", 10_000, 10_000),
                    t(" 50", 10_500),
                    t("회", 10_560),
                    t("면", 10_620),
                    t(" 그게", 10_800),
                )

                val splice = HandoverSplice.startIndex(tokens, cutMs = 10_000, tail = "API 사용량이 뭐 50회.", atEnd = true)

                tokens.from(splice.startIndex) shouldBe " 50회면 그게"
            }

            it("끝 글자가 안 맞으면 자른 자리 0.6초 안의 새 스트림 발화 끝 뒤부터 잇는다") {
                val tokens = listOf(t(" 가나", 4_000), t("다.", 4_900, 4_900), end(), t(" 라마", 5_200))

                val splice = HandoverSplice.startIndex(tokens, cutMs = 5_000, tail = "전혀 다른 말입니다.", atEnd = true)

                tokens.from(splice.startIndex) shouldBe " 라마"
                splice.rule shouldBe HandoverSplice.Rule.END
            }

            it("자른 자리 뒤에 시작한 다른 발화의 끝은 발화 끝 규칙으로 버리지 않는다") {
                val tokens = listOf(t(" 맞", 10_060), t("아요.", 10_300, 10_400), end(), t(" 다음", 11_000))

                val splice = HandoverSplice.startIndex(tokens, cutMs = 10_000, tail = "네.", atEnd = true)

                tokens.from(splice.startIndex) shouldBe " 맞아요. 다음"
            }

            it("자른 자리 뒤로 밀려 찍힌 짧은 옛 끝 발화는 발화 끝 규칙으로 버린다") {
                val tokens = listOf(t(" 네.", 10_050, 10_150), end(), t(" 다음", 11_000))

                val splice = HandoverSplice.startIndex(tokens, cutMs = 10_000, tail = "알겠습니다. 네.", atEnd = true)

                tokens.from(splice.startIndex) shouldBe " 다음"
                splice.rule shouldBe HandoverSplice.Rule.END
            }

            it("둘 다 없으면 시각으로 자르고 옛 끝 글자와 겹친 머리를 뗀다") {
                val tokens = listOf(t(" 오", 2_600), t("늘", 2_700), t("니", 3_050), t("다", 3_100), t(" 다음", 3_500))

                val splice = HandoverSplice.startIndex(tokens, cutMs = 3_000, tail = "확인했습니다", atEnd = true)

                tokens.from(splice.startIndex) shouldBe " 다음"
                splice.rule shouldBe HandoverSplice.Rule.TIME
            }

            it("맞는 글자가 없으면 한 글자도 떼지 않는다") {
                val tokens = listOf(t(" 새", 3_050), t(" 말", 3_200))

                val splice = HandoverSplice.startIndex(tokens, cutMs = 3_000, tail = "확인했습니다", atEnd = true)

                tokens.from(splice.startIndex) shouldBe " 새 말"
            }

            it("이은 자리 앞머리에 남은 문장부호와 발화 끝 표시는 버린다") {
                val tokens =
                    listOf(
                        t(" 사용", 170_000),
                        t(".", 173_600, 173_600),
                        end(),
                        t(".", 173_700, 173_700),
                        end(),
                        t(" 자가", 174_000),
                    )

                val splice = HandoverSplice.startIndex(tokens, cutMs = 173_640, tail = "원래 발언을 연결하고, 사용.", atEnd = true)

                tokens.drop(splice.startIndex).first().text shouldBe " 자가"
            }

            it("새 스트림이 이음매 창 너머를 확정하거나 자른 자리 뒤에서 발화를 맺어야 이을 수 있다") {
                val beforeWindow = listOf(t(" 좋아", 76_800), t("졌", 77_340), t("습니다.", 77_400, 77_900), t(" 2", 78_000))

                HandoverSplice.settled(beforeWindow, cutMs = 77_320) shouldBe false
                HandoverSplice.settled(beforeWindow + t("0", 78_900), cutMs = 77_320) shouldBe true
                HandoverSplice.settled(beforeWindow + end(), cutMs = 77_320) shouldBe true
                HandoverSplice.settled(listOf(t(" 좋아", 76_800, 77_300), end()), cutMs = 77_320) shouldBe false
            }

            it("자른 자리 뒤에서 맺은 발화 끝이면 곧바로 이을 수 있다") {
                val tokens = listOf(t("볼", 299_360, 299_400), t("게요.", 299_400, 299_420), end())

                HandoverSplice.settled(tokens, cutMs = 298_900) shouldBe true
            }

            it("옛 스트림이 발화 가운데서 잘랐으면 넘긴 어절을 발화 끝 규칙으로 버리지 않는다") {
                val old = UtteranceAccumulator()
                old.accept(listOf(t(" 오늘", 9_600, 9_900), t(" 취소", 10_000, 10_300))) { it }
                val (utterance, cutMs) = old.cutBeforeLastWord({ it }, notBeforeMs = 5_000)
                val tokens = listOf(t(" 오늘", 9_600, 9_900), t(" 취소", 10_000, 10_300), end())

                val splice =
                    HandoverSplice.startIndex(tokens, checkNotNull(cutMs), checkNotNull(utterance).text, atEnd = false)

                utterance.text + tokens.from(splice.startIndex) shouldBe "오늘 취소"
            }

            it("옛 스트림이 발화 가운데서 잘랐으면 넘긴 어절이 옛 끝 어절과 같아도 버리지 않는다") {
                val tokens = listOf(t(" 취소", 9_660, 9_960), t(" 취소", 10_060, 10_360), end())

                val splice = HandoverSplice.startIndex(tokens, cutMs = 10_000, tail = "취소", atEnd = false)

                tokens.from(splice.startIndex) shouldBe " 취소"
            }

            it("발화 가운데서 잘랐으면 자른 자리 뒤에 시작한 발화는 옛 끝 글자와 같은 말만이어도 버리지 않는다") {
                val tokens = listOf(t(" 네", 10_100, 10_200), end(), t(" 다음", 10_600, 10_900))

                val splice = HandoverSplice.startIndex(tokens, cutMs = 10_000, tail = "네", atEnd = false)

                tokens.from(splice.startIndex) shouldBe " 네 다음"
            }

            it("같은 말이 되풀이돼도 자른 자리 뒤에 시작한 것은 옛 끝 글자로 잡지 않는다") {
                val tokens = listOf(
                    t(" 주문", 3_600, 3_950),
                    t(" 취소", 4_050, 4_400),
                    t(" 취소", 5_100, 5_450),
                    t(" 합니다", 5_500, 5_900),
                    end(),
                )

                val splice = HandoverSplice.startIndex(tokens, cutMs = 5_000, tail = "주문을 취소", atEnd = false)

                tokens.from(splice.startIndex) shouldBe " 취소 합니다"
            }

            it("시작이 창 밖이어도 끝이 창 안인 토큰은 글자 맞춤 후보다") {
                val tokens = listOf(t(" 취소", 8_160, 9_960), t(" 취소", 10_060, 10_360), end())

                val splice = HandoverSplice.startIndex(tokens, cutMs = 10_000, tail = "취소", atEnd = false)

                tokens.from(splice.startIndex) shouldBe " 취소"
            }
        }
    })
