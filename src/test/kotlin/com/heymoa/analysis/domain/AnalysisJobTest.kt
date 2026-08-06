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
                job.markSucceeded()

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
            it("PENDING에서 SUCCEEDED로 전이한다") {
                val job = AnalysisJob.create("0HZX2K7M9Q4AB")

                job.markSucceeded()

                job.status shouldBe AnalysisJobStatus.SUCCEEDED
            }

            it("RUNNING에서도 SUCCEEDED로 전이한다") {
                val job = AnalysisJob.create("0HZX2K7M9Q4AB")
                job.markRunning()

                job.markSucceeded()

                job.status shouldBe AnalysisJobStatus.SUCCEEDED
            }

            // 멱등 가드는 여기 없다. 항목 INSERT를 함께 막아야 하므로 PersistAnalysisResultService가
            // 같은 트랜잭션 안에서 isTerminal()로 지킨다 — 그 검증은 PersistAnalysisResultServiceIT에 있다.
            it("이미 SUCCEEDED여도 상태를 유지한다") {
                val job = AnalysisJob.create("0HZX2K7M9Q4AB")
                job.markSucceeded()

                job.markSucceeded()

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
                job.markSucceeded()

                job.markFailed("X", "무시됨")

                job.status shouldBe AnalysisJobStatus.SUCCEEDED
                job.errorCode shouldBe null
            }
        }
    })
