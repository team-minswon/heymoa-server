package com.heymoa.analysis.application

import com.heymoa.shared.domain.MeetingAnalysisFlowStatus
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus.ANALYSIS_FAILED
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus.ANALYZING
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus.CONFIRMED
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus.DIARIZING
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus.NOT_APPLICABLE
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus.NOT_REQUESTED
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus.REVIEWABLE
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

/** 각 단계의 사실을 호출 횟수를 세는 람다로 넘겨, 결과와 「어디까지 물었나」를 함께 본다. */
private class Facts(
    val legacy: Boolean = false,
    val confirmed: Boolean = false,
    val request: MeetingAnalysisFlowStatus? = null,
    val unsealed: Boolean = false,
    val ended: Boolean = false,
    val grace: Boolean = false,
) {
    val asked = mutableListOf<String>()

    fun decide() = FlowLadder.decide(
        hasLegacyResult = {
            asked += "legacy"
            legacy
        },
        confirmed = {
            asked += "confirmed"
            confirmed
        },
        latestRequestStatus = {
            asked += "request"
            request
        },
        hasUnsealedEndedSession = {
            asked += "unsealed"
            unsealed
        },
        noteEnded = {
            asked += "ended"
            ended
        },
        inAutoRequestGrace = {
            asked += "grace"
            grace
        },
    )
}

class FlowLadderTest :
    DescribeSpec({
        fun decided(facts: Facts) = facts.decide() to facts.asked.toList()

        describe("흐름 상태는") {
            it("옛 분석 결과가 있으면 적용 대상 아님이다") {
                decided(Facts(legacy = true)) shouldBe (NOT_APPLICABLE to listOf("legacy"))
            }

            it("승인된 검토가 있으면 확정이다") {
                decided(Facts(confirmed = true)) shouldBe (CONFIRMED to listOf("legacy", "confirmed"))
            }

            it("최신 요청이 있으면 그 요청의 상태다") {
                decided(Facts(request = REVIEWABLE)) shouldBe (REVIEWABLE to listOf("legacy", "confirmed", "request"))
                decided(Facts(request = ANALYZING)).first shouldBe ANALYZING
                decided(Facts(request = ANALYSIS_FAILED)).first shouldBe ANALYSIS_FAILED
            }

            it("미봉인 종료 세션이 있으면 화자 분리 중이다") {
                decided(Facts(unsealed = true)) shouldBe
                    (DIARIZING to listOf("legacy", "confirmed", "request", "unsealed"))
            }

            it("회의가 끝났으면 화자 분리를 묻지 않고 요청 전이다") {
                decided(Facts(ended = true)) shouldBe
                    (NOT_REQUESTED to listOf("legacy", "confirmed", "request", "unsealed", "ended", "grace"))
            }

            it("종료 직후 자동 요청이 행을 만들기 전의 틈은 분석 중이다") {
                decided(Facts(ended = true, grace = true)) shouldBe
                    (ANALYZING to listOf("legacy", "confirmed", "request", "unsealed", "ended", "grace"))
            }

            it("회의가 끝나지 않았으면 틈을 묻지 않는다") {
                decided(Facts(ended = false, grace = true)) shouldBe
                    (DIARIZING to listOf("legacy", "confirmed", "request", "unsealed", "ended"))
            }

            it("회의가 끝나지 않았으면 분석 전(화자 분리 중)이다") {
                Facts(ended = false).decide() shouldBe DIARIZING
            }

            it("노트가 없으면 끝나지 않은 것으로 보아 화자 분리 중이다") {
                Facts(ended = false).decide() shouldBe DIARIZING
            }
        }

        describe("앞 단계가 뒤 단계보다 우선한다") {
            it("옛 결과와 확정이 같이 있으면 적용 대상 아님이다") {
                Facts(legacy = true, confirmed = true, request = REVIEWABLE, unsealed = true).decide() shouldBe
                    NOT_APPLICABLE
            }

            it("확정과 요청이 같이 있으면 확정이다") {
                Facts(confirmed = true, request = ANALYZING).decide() shouldBe CONFIRMED
            }

            it("요청이 있으면 미봉인 세션보다 요청의 상태다") {
                Facts(request = ANALYSIS_FAILED, unsealed = true).decide() shouldBe ANALYSIS_FAILED
            }

            it("미봉인 세션이 있으면 회의가 끝났어도 화자 분리 중이다") {
                Facts(unsealed = true, ended = true).decide() shouldBe DIARIZING
            }
        }

        describe("앞에서 정해지면 뒤 단계는 묻지 않는다") {
            it("요청이 있으면 세션·노트를 조회하지 않는다") {
                val facts = Facts(request = REVIEWABLE, unsealed = true)
                decided(facts).second shouldBe listOf("legacy", "confirmed", "request")
            }

            it("미봉인 세션으로 정해지면 노트를 조회하지 않는다") {
                decided(Facts(unsealed = true, ended = true)).second shouldBe
                    listOf("legacy", "confirmed", "request", "unsealed")
            }
        }
    })
