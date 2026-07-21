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

            it("이미 RUNNING이면 멱등하게 유지한다") {
                val job = AnalysisJob.create("0HZX2K7M9Q4AB")
                job.markRunning()

                job.markRunning()

                job.status shouldBe AnalysisJobStatus.RUNNING
            }

            it("종료 상태면 no-op으로 되돌리지 않는다") {
                val job = AnalysisJob.create("0HZX2K7M9Q4AB")
                job.markSucceeded("개요", "", "")

                job.markRunning()

                job.status shouldBe AnalysisJobStatus.SUCCEEDED
            }
        }

        describe("markWatchdogRetried를 호출하면") {
            it("retriedByWatchdog 플래그를 세운다") {
                val job = AnalysisJob.create("0HZX2K7M9Q4AB")

                job.markWatchdogRetried()

                job.retriedByWatchdog shouldBe true
            }
        }

        describe("markSucceeded를 호출하면") {
            it("PENDING에서 결과를 채우고 SUCCEEDED로 전이한다") {
                val job = AnalysisJob.create("0HZX2K7M9Q4AB")

                job.markSucceeded("개요", "- 액션", "- 인사이트")

                job.status shouldBe AnalysisJobStatus.SUCCEEDED
                job.overview shouldBe "개요"
                job.actionItems shouldBe "- 액션"
                job.insights shouldBe "- 인사이트"
            }

            it("RUNNING에서도 SUCCEEDED로 전이한다") {
                val job = AnalysisJob.create("0HZX2K7M9Q4AB")
                job.markRunning()

                job.markSucceeded("개요", "", "")

                job.status shouldBe AnalysisJobStatus.SUCCEEDED
            }

            it("이미 종료 상태면 no-op으로 무시한다") {
                val job = AnalysisJob.create("0HZX2K7M9Q4AB")
                job.markSucceeded("첫 결과", "a", "b")

                job.markSucceeded("두번째 결과", "c", "d")

                job.overview shouldBe "첫 결과"
                job.status shouldBe AnalysisJobStatus.SUCCEEDED
            }
        }

        describe("markFailed를 호출하면") {
            it("에러를 채우고 FAILED로 전이한다") {
                val job = AnalysisJob.create("0HZX2K7M9Q4AB")

                job.markFailed("LLM_PROVIDER_ERROR", "provider 오류")

                job.status shouldBe AnalysisJobStatus.FAILED
                job.errorCode shouldBe "LLM_PROVIDER_ERROR"
                job.errorMessage shouldBe "provider 오류"
            }

            it("이미 SUCCEEDED면 no-op으로 무시한다") {
                val job = AnalysisJob.create("0HZX2K7M9Q4AB")
                job.markSucceeded("개요", "", "")

                job.markFailed("X", "무시됨")

                job.status shouldBe AnalysisJobStatus.SUCCEEDED
                job.errorCode shouldBe null
            }
        }
    })
