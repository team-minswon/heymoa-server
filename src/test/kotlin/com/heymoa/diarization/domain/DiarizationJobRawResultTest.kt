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

            // 프레임 단위 확률을 켜면 수 MB 가 된다. 한 행에 그만큼 넣으면 잡 조회마다 끌려온다
            it("상한을 넘으면 남기지 않는다") {
                val job = DiarizationJob.create("0000000000001")
                val huge = "{\"x\":\"" + "가".repeat(DiarizationJob.RAW_RESULT_MAX_BYTES / 3 + 1) + "\"}"

                job.keepRawResult(huge, DiarizationJob.ORIGIN_POLL, AT) shouldBe false
                job.rawResult.shouldBeNull()
                job.rawResultOrigin.shouldBeNull()
            }
        }
    })
