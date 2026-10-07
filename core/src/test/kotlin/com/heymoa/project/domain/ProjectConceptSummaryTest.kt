package com.heymoa.project.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

/**
 * 요청이 연달아 오면 뒤 요청이 요약 행의 주인이 된다. 그때 **앞 요청의 성공을 버리지 않는다.**
 *
 * 2026-09-22 운영에서 할 일 수정 일곱 번이 요청 일곱 개를 만들었고, 판 9 만 성공했는데 그 결과가
 * 사라졌다. 사용자는 낡은 요약 대신 아무것도 없는 FAILED 를 봤다 (APP-676).
 *
 * `status` 는 여전히 최신 요청이 정한다 — 「FAILED 인데 낡은 결과가 있다」가 표현되고, 읽기
 * 경로의 `stale` 이 그 사실을 말한다.
 */
class ProjectConceptSummaryTest :
    DescribeSpec({
        val older = "0RPMG7WZAWJ9T"
        val newer = "0RPMG8RP27YT0"

        fun generating(requestId: String) = ProjectConceptSummary.create("0R1Q3V9N6P4NH")
            .also { it.begin(requestId) }

        describe("뒤 요청이 자리를 가져간 뒤 앞 요청이 성공하면") {
            it("결과를 남긴다 — 낡았어도 없는 것보다 낫다") {
                val summary = generating(older)
                summary.begin(newer)

                summary.succeed(older, 1, 9, "v1", "원본")

                summary.successRequestId shouldBe older
                summary.successResultVersion shouldBe "v1"
            }

            it("status 는 최신 요청이 정한다 — 앞 요청이 status 를 되돌리지 않는다") {
                val summary = generating(older)
                summary.begin(newer)

                summary.succeed(older, 1, 9, "v1", "원본")

                summary.status shouldBe ProjectConceptSummaryStatus.GENERATING
            }
        }

        describe("판이 새롭지 않은 성공은 덮지 않는다") {
            it("이미 새 판의 결과가 있으면 무시한다") {
                val summary = generating(newer)
                summary.succeed(newer, 1, 11, "v2", "원본")
                summary.begin("0RPMGZZZZZZZZ")

                summary.succeed(older, 1, 9, "v1", "원본")

                summary.successResultVersion shouldBe "v2"
            }
        }

        describe("자기 차례에 성공하면") {
            it("결과와 status 를 같이 옮긴다") {
                val summary = generating(newer)

                summary.succeed(newer, 1, 11, "v2", "원본")

                summary.status shouldBe ProjectConceptSummaryStatus.SUCCEEDED
                summary.successResultVersion shouldBe "v2"
                summary.generationErrorCode.shouldBeNull()
            }
        }
    })
