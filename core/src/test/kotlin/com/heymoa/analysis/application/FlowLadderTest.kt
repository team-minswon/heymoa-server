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
    val ended: Boolean = false,
    val pending: Boolean = false,
    val overdue: Boolean = false,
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
        noteEnded = {
            asked += "ended"
            ended
        },
        inputPending = {
            asked += "pending"
            pending
        },
        inputOverdue = {
            asked += "overdue"
            overdue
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

            it("회의가 끝났어도 분석 입력이 준비 전이면 요청 전이 아니라 화자 분리 중이다") {
                decided(Facts(ended = true, pending = true)) shouldBe
                    (DIARIZING to listOf("legacy", "confirmed", "request", "ended", "pending", "overdue"))
            }

            it("입력 준비가 상한을 넘기면 무기한 화자 분리 중이 아니라 분석 실패다") {
                decided(Facts(ended = true, pending = true, overdue = true, grace = true)) shouldBe
                    (ANALYSIS_FAILED to listOf("legacy", "confirmed", "request", "ended", "pending", "overdue"))
            }

            it("회의가 끝났고 입력이 준비됐으면 요청 전이다") {
                decided(Facts(ended = true)) shouldBe
                    (NOT_REQUESTED to listOf("legacy", "confirmed", "request", "ended", "pending", "grace"))
            }

            it("종료 직후 자동 요청이 행을 만들기 전의 틈은 분석 중이다") {
                decided(Facts(ended = true, grace = true)) shouldBe
                    (ANALYZING to listOf("legacy", "confirmed", "request", "ended", "pending", "grace"))
            }

            it("회의가 끝나지 않았으면 입력 준비와 틈을 묻지 않는다") {
                decided(Facts(ended = false, pending = true, grace = true)) shouldBe
                    (DIARIZING to listOf("legacy", "confirmed", "request", "ended"))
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
                Facts(legacy = true, confirmed = true, request = REVIEWABLE, pending = true).decide() shouldBe
                    NOT_APPLICABLE
            }

            it("확정과 요청이 같이 있으면 확정이다") {
                Facts(confirmed = true, request = ANALYZING).decide() shouldBe CONFIRMED
            }

            it("요청이 있으면 입력 준비보다 요청의 상태다") {
                Facts(request = ANALYSIS_FAILED, ended = true, pending = true).decide() shouldBe ANALYSIS_FAILED
            }

            it("입력이 준비 전이면 틈 안이어도 화자 분리 중이다") {
                Facts(ended = true, pending = true, grace = true).decide() shouldBe DIARIZING
            }
        }

        describe("앞에서 정해지면 뒤 단계는 묻지 않는다") {
            it("요청이 있으면 노트·입력을 조회하지 않는다") {
                val facts = Facts(request = REVIEWABLE, ended = true, pending = true)
                decided(facts).second shouldBe listOf("legacy", "confirmed", "request")
            }

            it("입력 준비 전으로 정해지면 틈을 조회하지 않는다") {
                decided(Facts(ended = true, pending = true)).second shouldBe
                    listOf("legacy", "confirmed", "request", "ended", "pending", "overdue")
            }

            it("입력이 준비됐으면 상한을 조회하지 않는다") {
                decided(Facts(ended = true)).second shouldBe
                    listOf("legacy", "confirmed", "request", "ended", "pending", "grace")
            }
        }
    })
