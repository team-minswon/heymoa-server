package com.heymoa.diarization.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant

private val LEASE_UNTIL = Instant.parse("2026-09-29T00:15:00Z")

/**
 * 종료(배포) 인터럽트를 맞은 잡의 운명. 업체 제출 호출에 들어갔는지가 가른다 — 들어갔으면 업체가 받았을 수 있어
 * 다시 내면 두 번 과금되고 첫 업체 잡 번호는 영영 모른다. 들어가기 전이면(합본 기록 뒤여도) 놓아서 다시 집히게 한다.
 */
class DiarizationJobInterruptTest :
    DescribeSpec({
        fun claimed(owner: String = "owner-1") =
            DiarizationJob.create("0000000000001").apply { startAssembling(owner, LEASE_UNTIL) }

        describe("업체 제출 호출에 들어가기 전에 끊기면") {
            it("합본을 기록했어도 lease 를 놓고 READY 로 되돌려 다시 집히게 한다") {
                val job = claimed().apply { recordMerged("k", 8_000, false) }

                job.interrupt("owner-1", "종료", submitStarted = false) shouldBe DiarizationJob.Interruption.RELEASED

                job.stage shouldBe DiarizationStage.READY
                job.outcome.shouldBeNull()
                job.leaseOwner.shouldBeNull()
            }
        }

        describe("업체 제출 호출에 들어간 뒤 끊기면") {
            it("놓지 않고 실패로 확인 대기에 보낸다") {
                val job = claimed().apply { recordMerged("k", 8_000, false) }

                job.interrupt("owner-1", "종료", submitStarted = true) shouldBe DiarizationJob.Interruption.FAILED

                job.stage shouldBe DiarizationStage.AWAITING_REVIEW
                job.outcome shouldBe DiarizationOutcome.FAILED
                job.failureReason shouldBe "종료"
                job.leaseOwner.shouldBeNull()
            }
        }

        describe("남이 이미 다시 집은 잡이면") {
            it("아무것도 안 바꾼다") {
                val job = claimed("owner-2")

                job.interrupt("owner-1", "종료", submitStarted = true) shouldBe DiarizationJob.Interruption.NOT_OWNER

                job.stage shouldBe DiarizationStage.ASSEMBLING
                job.leaseOwner shouldBe "owner-2"
                job.outcome.shouldBeNull()
            }
        }
    })
