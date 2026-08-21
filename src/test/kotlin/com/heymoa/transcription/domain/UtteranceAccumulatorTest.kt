package com.heymoa.transcription.domain

import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionEvent.Token
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

class UtteranceAccumulatorTest :
    DescribeSpec({
        fun token(text: String, startMs: Long, endMs: Long, isFinal: Boolean) =
            Token(text, startMs, endMs, isFinal, confidence = null, language = null)

        describe("발화 누적기는") {
            it("발화 끝 표시가 오기 전에는 발화를 안 낸다") {
                val accumulator = UtteranceAccumulator()

                val result = accumulator.accept(listOf(token("오늘", 0, 400, true)), streamOriginMs = 0)

                result.completed.shouldBeNull()
                result.confirmedText shouldBe "오늘"
                result.pendingText shouldBe ""
            }

            it("발화 끝 표시에서 확정 토큰을 발화 하나로 낸다") {
                val accumulator = UtteranceAccumulator()
                accumulator.accept(listOf(token("오늘", 0, 400, true)), 0)

                val result = accumulator.accept(listOf(token(Token.END_MARKER, 400, 400, true)), 0)

                val utterance = checkNotNull(result.completed)
                utterance.text shouldBe "오늘"
                utterance.startedAtMs shouldBe 0
                utterance.endedAtMs shouldBe 400
                // 표시는 텍스트에도 토큰 원본에도 안 들어간다
                utterance.tokens.map { it.text } shouldBe listOf("오늘")
            }

            // 비확정은 다음 응답에서 통째로 바뀐다. 저장하면 어느 것도 최종이 아니다.
            it("비확정은 통째로 교체되고 저장에 안 들어간다") {
                val accumulator = UtteranceAccumulator()
                accumulator.accept(listOf(token("오늘", 0, 400, true)), 0)
                accumulator.accept(listOf(token(" 배포를", 400, 900, false)), 0)

                val result = accumulator.accept(listOf(token(" 배포 일정을", 400, 950, false)), 0)

                // **경계가 밖으로 나간다.** 확정된 「오늘」은 안 바뀌고 뒤만 갈아치워진다 —
                // 예전에는 둘을 이어 붙여 내보내서 화면이 「오늘」까지 옅게 그렸다.
                result.confirmedText shouldBe "오늘"
                result.pendingText shouldBe " 배포 일정을"
                // 이어 붙이면 곧 사람이 읽는 한 문장이다.
                (result.confirmedText + result.pendingText) shouldBe "오늘 배포 일정을"
                checkNotNull(accumulator.drain(0)).text shouldBe "오늘"
            }

            // 이어 붙인 것을 한 번 trimStart 하던 때와 결과가 같아야 한다. 둘 다 털면
            // 어절 경계가 사라져 확정된 마지막 단어에 다음 단어가 붙는다.
            it("첫머리를 쥔 토막만 앞 공백을 턴다") {
                val accumulator = UtteranceAccumulator()

                // 확정이 비어 있으면 비확정이 첫머리다 — 그쪽을 턴다.
                val first = accumulator.accept(listOf(token(" 오늘", 0, 400, false)), 0)
                first.confirmedText shouldBe ""
                first.pendingText shouldBe "오늘"

                // 확정이 생기면 비확정의 앞 공백은 어절 경계다 — 남긴다.
                val second = accumulator.accept(
                    listOf(token(" 오늘", 0, 400, true), token(" 배포는", 400, 900, false)),
                    0,
                )
                second.confirmedText shouldBe "오늘"
                second.pendingText shouldBe " 배포는"
                (second.confirmedText + second.pendingText) shouldBe "오늘 배포는"
            }

            it("스트림 원점을 더해 회의 축으로 옮긴다") {
                val accumulator = UtteranceAccumulator()
                accumulator.accept(listOf(token("이어서", 0, 500, true)), streamOriginMs = 600_000)

                val utterance = checkNotNull(
                    accumulator.accept(listOf(token(Token.END_MARKER, 500, 500, true)), 600_000).completed,
                )
                utterance.startedAtMs shouldBe 600_000
                utterance.endedAtMs shouldBe 600_500
            }

            it("빈 발화는 안 낸다") {
                val accumulator = UtteranceAccumulator()

                accumulator.accept(listOf(token(Token.END_MARKER, 0, 0, true)), 0).completed.shouldBeNull()
            }

            // finalize 는 「여기까지가 끝」이라 남은 확정 토큰이 발화로 나와야 한다.
            it("finalize 표시에서도 남은 것을 낸다") {
                val accumulator = UtteranceAccumulator()
                accumulator.accept(listOf(token("마지막", 0, 300, true)), 0)

                val result = accumulator.accept(listOf(token(Token.FINALIZE_MARKER, 300, 300, true)), 0)

                checkNotNull(result.completed).text shouldBe "마지막"
            }

            it("한 응답에 확정과 발화 끝이 같이 와도 처리한다") {
                val accumulator = UtteranceAccumulator()

                val result = accumulator.accept(
                    listOf(
                        token("안녕", 0, 300, true),
                        token("하세요", 300, 700, true),
                        token(Token.END_MARKER, 700, 700, true),
                    ),
                    0,
                )

                checkNotNull(result.completed).text shouldBe "안녕하세요"
                result.confirmedText shouldBe ""
                result.pendingText shouldBe ""
            }

            // 낼 발화도 없이 비확정만 버리는 것 — 그 말은 어디에도 안 남는다
            it("낼 발화 없이 비확정만 버리면 센다") {
                val acc = UtteranceAccumulator()
                acc.accept(listOf(token("안녕", 0, 400, false)), 0)

                val result = acc.accept(listOf(token("<end>", 400, 400, true)), 0)

                result.completed shouldBe null
                result.discardedPartials shouldBe 1
            }

            // **여기가 급소다.** 업체는 비확정을 다음 응답에서 확정으로 다시 보낸다.
            // 그것까지 세면 정상 전이가 전부 유실로 신고되어 신호가 죽는다.
            it("비확정이 확정으로 다시 와서 발화가 나오면 안 센다") {
                val acc = UtteranceAccumulator()
                acc.accept(listOf(token("안녕", 0, 400, false)), 0)

                val result = acc.accept(
                    listOf(token("안녕", 0, 400, true), token("<end>", 400, 400, true)),
                    0,
                )

                result.completed?.text shouldBe "안녕"
                result.discardedPartials shouldBe 0
            }

            it("버릴 비확정이 없으면 0 이다") {
                val acc = UtteranceAccumulator()

                val result = acc.accept(listOf(token("네", 0, 200, true), token("<end>", 200, 200, true)), 0)

                result.discardedPartials shouldBe 0
            }

            it("스트림이 끝나면 남은 확정 토큰을 버리지 않는다") {
                val accumulator = UtteranceAccumulator()
                accumulator.accept(listOf(token("끊기기 직전", 0, 400, true)), streamOriginMs = 600_000)

                val utterance = checkNotNull(accumulator.drain(streamOriginMs = 600_000))
                utterance.text shouldBe "끊기기 직전"
                // **원점을 여기서도 더한다.** 안 더하면 마지막 발화만 회의 맨 앞으로 튄다
                utterance.startedAtMs shouldBe 600_000
                accumulator.drain(600_000).shouldBeNull()
            }
        }
    })
