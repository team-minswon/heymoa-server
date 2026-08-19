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
                result.partialText shouldBe "오늘"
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

                result.partialText shouldBe "오늘 배포 일정을"
                checkNotNull(accumulator.drain(0)).text shouldBe "오늘"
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
                result.partialText shouldBe ""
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
