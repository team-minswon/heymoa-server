package com.heymoa.diarization.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant

private val LEASE_UNTIL = Instant.parse("2026-09-29T00:15:00Z")

class DiarizationJobInterruptTest :
    DescribeSpec({
        fun claimed(owner: String = "owner-1") =
            DiarizationJob.create("0000000000001").apply { startAssembling(owner, LEASE_UNTIL) }

        describe("제출을 시작하기 전에 끊기면") {
            it("합본을 기록했어도 lease 를 놓고 READY 로 되돌려 다시 집히게 한다") {
                val job = claimed().apply { recordMerged("k", 8_000, false) }

                job.interrupt("owner-1", "종료") shouldBe DiarizationJob.Interruption.RELEASED

                job.stage shouldBe DiarizationStage.READY
                job.outcome.shouldBeNull()
                job.leaseOwner.shouldBeNull()
            }
        }

        describe("제출을 시작한 뒤 끊기면") {
            it("놓지 않고 실패로 확인 대기에 보낸다") {
                val job = claimed().apply {
                    recordMerged("k", 8_000, false)
                    beginSubmit("owner-1") shouldBe true
                }

                job.interrupt("owner-1", "종료") shouldBe DiarizationJob.Interruption.FAILED

                job.stage shouldBe DiarizationStage.AWAITING_REVIEW
                job.outcome shouldBe DiarizationOutcome.FAILED
                job.failureReason shouldBe "종료"
                job.leaseOwner.shouldBeNull()
            }
        }

        describe("제출을 시작하려면") {
            it("내 lease 이고 합본을 기록한 조립 단계여야 한다") {
                claimed().beginSubmit("owner-1") shouldBe false
                claimed("owner-2").apply { recordMerged("k", 8_000, false) }.beginSubmit("owner-1") shouldBe false

                val job = claimed().apply { recordMerged("k", 8_000, false) }
                job.beginSubmit("owner-1") shouldBe true
                job.stage shouldBe DiarizationStage.SUBMITTING
                job.leaseOwner shouldBe "owner-1"
                job.beginSubmit("owner-1") shouldBe false
            }
        }

        describe("남이 이미 다시 집은 잡이면") {
            it("아무것도 안 바꾼다") {
                val job = claimed("owner-2")

                job.interrupt("owner-1", "종료") shouldBe DiarizationJob.Interruption.NOT_OWNER

                job.stage shouldBe DiarizationStage.ASSEMBLING
                job.leaseOwner shouldBe "owner-2"
                job.outcome.shouldBeNull()
            }
        }
    })
