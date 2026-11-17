package com.heymoa.transcription.application

import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSession
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import java.time.Duration
import java.time.Instant

class OpenSessionTakeoverTest :
    DescribeSpec({
        val me = "0HZX2K7M9Q4AU"
        val other = "0HZX2K7M9Q4AV"
        val start = Instant.parse("2026-09-01T00:00:00Z")
        val abandonAfter = Duration.ofSeconds(300)
        val leaseTtl = TranscriptionSession.LEASE_TTL

        fun ready(owner: String?, expiresAt: Instant) = TranscriptionSession.create("0HZX2K7M9Q4AA", owner, expiresAt)

        fun active(owner: String) = ready(owner, start.plusSeconds(600)).also {
            it.activate(start, noteOffsetMs = 0, sampleRate = 16_000, channelCount = 1)
        }

        fun TranscriptionSession.touchChunkLikeOldServer(at: Instant) {
            TranscriptionSession::class.java.getDeclaredField("lastChunkAt").apply { isAccessible = true }.set(this, at)
        }

        fun judge(open: TranscriptionSession, userId: String, now: Instant, clientInstanceId: String? = null) =
            OpenSessionTakeover.judge(open, userId, clientInstanceId, now, abandonAfter)

        fun interrupt(reason: TranscriptionSessionEndReason) = OpenSessionVerdict.Interrupt(reason)

        describe("열린 READY 세션은") {
            val expiresAt = start.plusSeconds(600)

            it("같은 사람이 만료 전에 다시 시작하면 그대로 돌려준다") {
                judge(ready(me, expiresAt), me, expiresAt.minusMillis(1)) shouldBe OpenSessionVerdict.Reuse
            }

            it("만료 시각 정각이면 재사용보다 만료가 먼저라 READY_TIMEOUT 으로 닫는다") {
                judge(ready(me, expiresAt), me, expiresAt) shouldBe
                    interrupt(TranscriptionSessionEndReason.READY_TIMEOUT)
            }

            it("만료된 남의 READY 도 READY_TIMEOUT 으로 닫는다") {
                judge(ready(other, expiresAt), me, expiresAt.plusSeconds(1)) shouldBe
                    interrupt(TranscriptionSessionEndReason.READY_TIMEOUT)
            }

            it("만료 전의 남의 READY 는 이미 녹음 중으로 거절한다") {
                judge(ready(other, expiresAt), me, start) shouldBe OpenSessionVerdict.AlreadyRecording
            }

            it("시작자를 모르는 만료 전 READY 는 누구에게든 이미 녹음 중으로 거절한다") {
                judge(ready(null, expiresAt), me, start) shouldBe OpenSessionVerdict.AlreadyRecording
            }
        }

        describe("열린 ACTIVE 세션은") {
            it("중지 마무리 중이면 같은 탭의 새 시작도 녹음을 가로채지 않는다") {
                val session = active(me).also {
                    it.attach("tab-a", start)
                    it.recordFinalChunkSeq(12)
                }
                judge(session, me, start.plusSeconds(1), "tab-a") shouldBe OpenSessionVerdict.AlreadyRecording
                judge(session, other, start.plusSeconds(1), "tab-b") shouldBe OpenSessionVerdict.AlreadyRecording
                judge(session, me, start.plus(leaseTtl).plus(abandonAfter).plusMillis(1), "tab-a") shouldBe
                    interrupt(TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT)
            }

            it("같은 사람이어도 ACTIVE 는 재사용하지 않고 리스가 식었으면 닫는다") {
                val session = active(me).also { it.attach("tab-a", start) }

                judge(session, me, start.plus(leaseTtl), "tab-b") shouldBe
                    interrupt(TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT)
            }

            it("버려지기 정확히 직전의 남의 세션은 리스가 식었으면 연결 끊김으로 거절한다") {
                val session = active(other).also { it.attach("tab-a", start) }
                val leaseEnd = start.plus(leaseTtl)

                judge(session, me, leaseEnd.plus(abandonAfter)) shouldBe OpenSessionVerdict.RecorderDisconnected
            }

            it("버려진 지 1ms 지난 남의 세션은 HEARTBEAT_TIMEOUT 으로 걷는다") {
                val session = active(other).also { it.attach("tab-a", start) }
                val leaseEnd = start.plus(leaseTtl)

                judge(session, me, leaseEnd.plus(abandonAfter).plusMillis(1)) shouldBe
                    interrupt(TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT)
            }

            it("남의 세션이 리스를 쥐고 있으면 이미 녹음 중으로 거절한다") {
                val session = active(other).also { it.attach("tab-a", start) }

                judge(session, me, start.plusSeconds(14), "tab-a") shouldBe OpenSessionVerdict.AlreadyRecording
            }

            it("남의 세션은 리스가 식은 순간부터 abandon 전까지 연결 끊김으로 거절한다") {
                val session = active(other).also { it.attach("tab-a", start) }

                judge(session, me, start.plus(leaseTtl)) shouldBe OpenSessionVerdict.RecorderDisconnected
            }

            it("자기 세션은 리스가 살아 있어도 연 탭이 다시 누른 것이면 닫는다") {
                val session = active(me).also { it.attach("tab-a", start) }

                judge(session, me, start.plusSeconds(1), "tab-a") shouldBe
                    interrupt(TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT)
            }

            it("자기 세션은 리스가 살아 있고 다른 탭이 누르면 이미 녹음 중으로 거절한다") {
                val session = active(me).also { it.attach("tab-a", start) }

                judge(session, me, start.plusSeconds(1), "tab-b") shouldBe OpenSessionVerdict.AlreadyRecording
            }

            it("자기 세션은 리스가 살아 있고 탭 표시가 없으면 이미 녹음 중으로 거절한다") {
                val session = active(me).also { it.attach("tab-a", start) }

                judge(session, me, start.plusSeconds(1), null) shouldBe OpenSessionVerdict.AlreadyRecording
            }

            it("자기 세션을 연 탭 표시가 없으면 같은 탭으로 보지 않아 리스가 살아 있는 동안 거절한다") {
                val session = active(me).also { it.attach(null, start) }

                judge(session, me, start.plusSeconds(1), "tab-a") shouldBe OpenSessionVerdict.AlreadyRecording
            }

            it("옛 서버가 조각 시각만 민 남의 세션은 리스가 없어도 살아 있다고 보고 거절한다") {
                val session = active(other).also { it.touchChunkLikeOldServer(start.plusSeconds(100)) }

                judge(session, me, start.plusSeconds(110)) shouldBe OpenSessionVerdict.AlreadyRecording
            }

            it("옛 서버가 조각 시각만 민 남의 세션도 15초가 지나면 연결 끊김으로 거절한다") {
                val session = active(other).also { it.touchChunkLikeOldServer(start.plusSeconds(100)) }

                judge(session, me, start.plusSeconds(115)) shouldBe OpenSessionVerdict.RecorderDisconnected
            }
        }
    })
