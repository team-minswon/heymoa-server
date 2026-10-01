package com.heymoa.transcription.application

import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import org.slf4j.event.Level
import java.time.Duration
import java.time.Instant

class LateUtterancePolicyTest :
    DescribeSpec({
        val start = Instant.parse("2026-09-01T00:00:00Z")
        val abandonAfter = Duration.ofSeconds(300)
        val grace = Duration.ofSeconds(10)

        fun active() = TranscriptionSession.create("0HZX2K7M9Q4AA", "0HZX2K7M9Q4AU", start.plusSeconds(600)).also {
            it.activate(start, noteOffsetMs = 0, sampleRate = 16_000, channelCount = 1)
        }

        fun completedAt(endedAt: Instant) = active().also { it.complete(endedAt) }

        fun interruptedAt(reason: TranscriptionSessionEndReason, endedAt: Instant) =
            active().also { it.interrupt(reason, endedAt) }

        fun judge(session: TranscriptionSession, receivedAt: Instant, meetingEnded: Boolean = false) =
            LateUtterancePolicy.judge(session, meetingEnded, receivedAt, abandonAfter, grace)

        describe("늦은 발화 판정은") {
            it("ACTIVE 세션이면 받은 시각과 회의 종료 여부와 상관없이 수락한다") {
                val session = active()

                judge(session, start.plusSeconds(1)) shouldBe LateUtteranceVerdict.Accept
                judge(session, start.plusSeconds(9999), meetingEnded = true) shouldBe LateUtteranceVerdict.Accept
            }

            it("정상 stop 으로 닫힌 세션은 유예 경계 정각까지 수락한다") {
                val ended = start.plusSeconds(60)
                val session = completedAt(ended)

                judge(session, ended.plus(grace)) shouldBe LateUtteranceVerdict.AcceptInGrace
            }

            it("정상 stop 으로 닫힌 세션은 유예를 1ms 넘기면 거절한다") {
                val ended = start.plusSeconds(60)
                val session = completedAt(ended)

                judge(session, ended.plus(grace).plusMillis(1)) shouldBe LateUtteranceVerdict.Reject(Level.ERROR)
            }

            it("닫히기 전에 받은 발화도 유예 안으로 수락한다") {
                val ended = start.plusSeconds(60)

                judge(completedAt(ended), ended.minusSeconds(5)) shouldBe LateUtteranceVerdict.AcceptInGrace
            }

            it("회의가 끝났으면 유예 안이어도 거절하고 WARN 으로 가린다") {
                val ended = start.plusSeconds(60)

                judge(completedAt(ended), ended, meetingEnded = true) shouldBe LateUtteranceVerdict.Reject(Level.WARN)
            }

            it("회의 종료로 닫힌 세션은 거절하고 WARN 으로 가린다") {
                val ended = start.plusSeconds(60)
                val session = interruptedAt(TranscriptionSessionEndReason.MEETING_ENDED, ended)

                judge(session, ended) shouldBe LateUtteranceVerdict.Reject(Level.WARN)
            }

            it("닫힌 시각을 모르는 세션은 유예로 보지 않는다") {
                val ready = TranscriptionSession.create("0HZX2K7M9Q4AA", "0HZX2K7M9Q4AU", start.plusSeconds(600))

                judge(ready, start) shouldBe LateUtteranceVerdict.Reject(Level.ERROR)
            }

            it("READY 로 닫힌 세션은 시작 시각이 없어 HEARTBEAT_TIMEOUT 이어도 유예로 보지 않는다") {
                val ready = TranscriptionSession.create("0HZX2K7M9Q4AA", "0HZX2K7M9Q4AU", start.plusSeconds(600))
                    .also { it.interrupt(TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT, start.plusSeconds(1)) }

                judge(ready, start.plusSeconds(2)) shouldBe LateUtteranceVerdict.Reject(Level.ERROR)
            }
        }

        describe("중단된 세션의 늦은 발화는") {
            TranscriptionSessionEndReason.entries.forEach { reason ->
                val ended = start.plusSeconds(60)
                val expected = when (reason) {
                    TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT -> LateUtteranceVerdict.AcceptInGrace
                    TranscriptionSessionEndReason.MEETING_ENDED -> LateUtteranceVerdict.Reject(Level.WARN)
                    else -> LateUtteranceVerdict.Reject(Level.ERROR)
                }

                it("종료 사유가 $reason 이면 $expected 로 판정한다") {
                    judge(interruptedAt(reason, ended), ended.plusSeconds(1)) shouldBe expected
                }
            }

            it("HEARTBEAT_TIMEOUT 이어도 닫을 때 이미 버려진 상태였으면 워치독이 닫은 것이라 거절한다") {
                // 마지막 생존 시각이 닫은 시각 - abandonAfter 보다 앞이면 버려진 뒤에 닫힌 것이다
                val ended = start.plus(abandonAfter).plusMillis(1)
                val session = interruptedAt(TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT, ended)

                judge(session, ended) shouldBe LateUtteranceVerdict.Reject(Level.ERROR)
            }

            it("HEARTBEAT_TIMEOUT 은 버려지기 정확히 직전에 닫혔으면 새 시작이 닫은 것이라 수락한다") {
                val ended = start.plus(abandonAfter)
                val session = interruptedAt(TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT, ended)

                judge(session, ended) shouldBe LateUtteranceVerdict.AcceptInGrace
            }

            it("HEARTBEAT_TIMEOUT 이어도 유예를 1ms 넘기면 거절한다") {
                val ended = start.plusSeconds(60)
                val session = interruptedAt(TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT, ended)

                judge(session, ended.plus(grace)) shouldBe LateUtteranceVerdict.AcceptInGrace
                judge(session, ended.plus(grace).plusMillis(1)) shouldBe LateUtteranceVerdict.Reject(Level.ERROR)
            }
        }
    })
