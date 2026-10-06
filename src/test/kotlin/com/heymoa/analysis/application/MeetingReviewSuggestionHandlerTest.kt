package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisReference
import com.heymoa.analysis.application.dto.MeetingItemEnrichmentResult
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.ReviewOriginalProposalRef
import com.heymoa.proposal.domain.ProposalKind
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import java.time.LocalDate

class MeetingReviewSuggestionHandlerTest :
    DescribeSpec({
        val handler = MeetingReviewSuggestionHandler(mockk(), mockk())
        val action = MeetingAnalysisReference("0K9GVJT2C4P01", 1)
        val item = MeetingReviewItem(
            "0K9GVJT2C4I01",
            1,
            ProposalKind.ACTION_ITEM,
            "배포한다",
            true,
            emptyList(),
            ReviewOriginalProposalRef(action.proposalId, 3),
            null,
        )

        describe("담당 · 기한 제안") {
            it("판이 달라도 같은 명제의 검토 항목에 붙는다") {
                val assignment = MeetingItemEnrichmentResult.Assignment(
                    action,
                    null,
                    LocalDate.of(2026, 10, 8),
                    emptyList(),
                )

                val suggested = handler.suggestionsOf(
                    null,
                    listOf(item),
                    MeetingItemEnrichmentResult(listOf(assignment)),
                )

                suggested.getValue(item.itemId).assignment shouldBe assignment
            }

            it("관계 결과도 담당 결과도 없으면 제안이 없다") {
                handler.suggestionsOf(null, listOf(item)).shouldBeEmpty()
            }
        }
    })
