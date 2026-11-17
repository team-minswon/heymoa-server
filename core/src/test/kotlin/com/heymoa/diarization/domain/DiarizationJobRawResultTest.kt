package com.heymoa.diarization.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant

private val AT = Instant.parse("2026-09-25T00:00:00Z")

class DiarizationJobRawResultTest :
    DescribeSpec({
        describe("업체 원문은") {
            it("상한 안이면 남긴다") {
                val job = DiarizationJob.create("0000000000001")

                job.keepRawResult("""{"jobId":"p"}""", DiarizationJob.ORIGIN_POLL, AT) shouldBe true
                job.rawResult shouldBe """{"jobId":"p"}"""
                job.rawResultOrigin shouldBe "poll"
                job.rawResultAt shouldBe AT
            }

            it("상한을 넘으면 남기지 않는다") {
                val job = DiarizationJob.create("0000000000001")
                val huge = "{\"x\":\"" + "가".repeat(DiarizationJob.RAW_RESULT_MAX_BYTES / 3 + 1) + "\"}"

                job.keepRawResult(huge, DiarizationJob.ORIGIN_POLL, AT) shouldBe false
                job.rawResult.shouldBeNull()
                job.rawResultOrigin.shouldBeNull()
            }
        }
    })
