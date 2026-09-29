package com.heymoa.diarization.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant

private val LEASE_UNTIL = Instant.parse("2026-09-29T00:15:00Z")

/**
 * 종료(배포) 인터럽트를 맞은 잡의 운명. 제출이 시작됐는지가 가른다 — 시작됐으면 업체가 받았을 수 있어 다시 내면
 * 두 번 과금되고 첫 업체 잡 번호는 영영 모른다. 시작 전이면 조립만 다시 하면 되니 놓아서 다시 집히게 한다.
 */
class DiarizationJobInterruptTest :
    DescribeSpec({
        fun claimed(owner: String = "owner-1") =
            DiarizationJob.create("0000000000001").apply { startAssembling(owner, LEASE_UNTIL) }

        describe("조립 중(합본 기록 전)에 끊기면") {
            it("lease 를 놓고 READY 로 되돌려 다시 집히게 한다") {
                val job = claimed()

                job.interrupt("owner-1", "종료") shouldBe DiarizationJob.Interruption.RELEASED

                job.stage shouldBe DiarizationStage.READY
                job.outcome.shouldBeNull()
                job.leaseOwner.shouldBeNull()
            }
        }

        describe("합본을 기록한 뒤(제출 시작 뒤)에 끊기면") {
            it("놓지 않고 실패로 확인 대기에 보낸다") {
                val job = claimed().apply { recordMerged("k", 8_000, false) }

                job.interrupt("owner-1", "종료") shouldBe DiarizationJob.Interruption.FAILED

                job.stage shouldBe DiarizationStage.AWAITING_REVIEW
                job.outcome shouldBe DiarizationOutcome.FAILED
                job.failureReason shouldBe "종료"
                job.leaseOwner.shouldBeNull()
            }
        }

        describe("앞선 시도가 합본을 남기고 lease 를 놓은 잡을") {
            // 차단기가 제출을 막으면 합본을 남긴 채 놓는다. 다음 시도의 조립 중 끊김을 제출 뒤로 오인하면 안 된다
            it("다시 집으면 제출 표시가 지워져 조립 중 끊김은 다시 놓는다") {
                val job = claimed("owner-1").apply {
                    recordMerged("k", 8_000, false)
                    releaseLease("owner-1")
                    startAssembling("owner-2", LEASE_UNTIL)
                }

                job.interrupt("owner-2", "종료") shouldBe DiarizationJob.Interruption.RELEASED

                job.stage shouldBe DiarizationStage.READY
            }
        }

        describe("남이 이미 다시 집은 잡이면") {
            it("아무것도 안 바꾼다") {
                val job = claimed("owner-2").apply { recordMerged("k", 8_000, false) }

                job.interrupt("owner-1", "종료") shouldBe DiarizationJob.Interruption.NOT_OWNER

                job.stage shouldBe DiarizationStage.ASSEMBLING
                job.leaseOwner shouldBe "owner-2"
                job.outcome.shouldBeNull()
            }
        }
    })
