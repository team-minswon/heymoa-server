package com.heymoa.analysis.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class AnalysisJobTest :
    DescribeSpec({
        describe("AnalysisJob을 생성하면") {
            it("PENDING 상태로 시작한다") {
                val job = AnalysisJob.create("0HZX2K7M9Q4AB")

                job.noteId shouldBe "0HZX2K7M9Q4AB"
                job.status shouldBe AnalysisJobStatus.PENDING
            }

            it("열세 자리가 아닌 노트 ID를 거부한다") {
                shouldThrow<IllegalArgumentException> { AnalysisJob.create("short") }
            }
        }

        describe("markRunning을 호출하면") {
            it("PENDING에서 RUNNING으로 전이한다") {
                val job = AnalysisJob.create("0HZX2K7M9Q4AB")

                job.markRunning()

                job.status shouldBe AnalysisJobStatus.RUNNING
            }

            it("PENDING이 아니면 거부한다") {
                val job = AnalysisJob.create("0HZX2K7M9Q4AB")
                job.markRunning()

                shouldThrow<IllegalArgumentException> { job.markRunning() }
            }
        }
    })
