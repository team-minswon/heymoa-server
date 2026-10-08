package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisReference
import com.heymoa.analysis.application.dto.MeetingAssigneeReference
import com.heymoa.analysis.application.dto.MeetingItemEnrichmentResult
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.ReviewOriginalProposalRef
import com.heymoa.shared.application.MeetingReviewLifecycle
import com.heymoa.shared.domain.ProposalKind
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.springframework.test.util.ReflectionTestUtils
import java.time.LocalDate

class ApplyItemEnrichmentToReviewHandlerTest :
    DescribeSpec({
        val noteId = "0K9GVJT2C4N01"
        val proposal = MeetingAnalysisReference("0K9GVJT2C4P01", 1)
        val person = Assignee.user("0K9GVJT2C4U01")
        val earlier = Assignee.user("0K9GVJT2C4U02")
        val due = LocalDate.of(2026, 10, 9)

        fun item(
            kind: ProposalKind = ProposalKind.ACTION_ITEM,
            edited: Boolean = false,
            assignee: Assignee? = null,
            due: LocalDate? = null,
        ) = MeetingReviewItem(
            "0K9GVJT2C4I01",
            1,
            kind,
            "배포한다",
            true,
            emptyList(),
            ReviewOriginalProposalRef(proposal.proposalId, 1),
            null,
            edited = edited,
            assignee = assignee,
            due = due,
        )

        fun result(assignee: Assignee?, due: LocalDate?) = MeetingItemEnrichmentResult(
            listOf(
                MeetingItemEnrichmentResult.Assignment(
                    proposal,
                    assignee?.let(MeetingAssigneeReference::Participant),
                    due,
                    emptyList(),
                ),
            ),
        )

        fun review(item: MeetingReviewItem) = MeetingReview.create(noteId, listOf(item)).also {
            ReflectionTestUtils.setField(it, "id", "0K9GVJT2C4R01")
        }

        lateinit var reviews: MeetingReviewRepository

        fun apply(review: MeetingReview, enrichment: MeetingItemEnrichmentResult): MeetingReviewLifecycle {
            reviews = mockk<MeetingReviewRepository>()
            every { reviews.findByNoteIdForUpdate(noteId) } returns review
            every { reviews.save(any()) } answers { firstArg() }
            val lifecycle = mockk<MeetingReviewLifecycle>(relaxed = true)
            ApplyItemEnrichmentToReviewHandler(reviews, mockk(), lifecycle)(noteId, emptyList(), enrichment)
            return lifecycle
        }

        describe("ITEM_ENRICHMENT 반영") {
            it("손대지 않은 항목의 담당과 기한을 채우고 판을 올린다") {
                val review = review(item())

                val lifecycle = apply(review, result(person, due))

                val saved = review.items.single()
                saved.assignee shouldBe person
                saved.due shouldBe due
                saved.edited shouldBe false
                saved.revision shouldBe 2
                review.revision shouldBe 2
                verify { lifecycle.enriched(noteId, "0K9GVJT2C4R01", 1, 2) }
                verify(exactly = 1) { reviews.save(review) }
            }

            it("사람이 고친 항목은 덮지 않는다") {
                val review = review(item(edited = true, assignee = earlier, due = LocalDate.of(2026, 12, 1)))

                apply(review, result(person, due))

                review.items.single().assignee shouldBe earlier
                review.items.single().due shouldBe LocalDate.of(2026, 12, 1)
                review.revision shouldBe 1
                verify(exactly = 0) { reviews.save(any()) }
            }

            it("기한만 있는 결과는 지금 담당을 그대로 두고 기한만 채운다") {
                val review = review(item(assignee = earlier))

                apply(review, result(null, due))

                review.items.single().assignee shouldBe earlier
                review.items.single().due shouldBe due
                verify(exactly = 1) { reviews.save(review) }
            }

            it("결과에 없는 항목과 값이 같은 결과는 판을 올리지 않는다") {
                val unrelated = MeetingItemEnrichmentResult(
                    listOf(
                        MeetingItemEnrichmentResult.Assignment(
                            MeetingAnalysisReference("0K9GVJT2C4P99", 1),
                            null,
                            due,
                            emptyList(),
                        ),
                    ),
                )
                val review = review(item(assignee = person, due = due))

                apply(review, unrelated)
                verify(exactly = 0) { reviews.save(any()) }
                apply(review, result(person, due))
                verify(exactly = 0) { reviews.save(any()) }

                review.revision shouldBe 1
            }

            it("확정된 검토본은 바꾸지 않는다") {
                val review = review(item()).also { it.approve("0K9GVJT2C4Q01") }

                val lifecycle = apply(review, result(person, due))

                review.items.single().assignee shouldBe null
                review.revision shouldBe 1
                verify { lifecycle.enrichmentSkipped(noteId, "0K9GVJT2C4R01", "CONFIRMED") }
                verify(exactly = 0) { reviews.save(any()) }
            }

            it("담당을 받지 않는 종류의 항목은 건너뛴다") {
                val review = review(item(kind = ProposalKind.DECISION))

                apply(review, result(person, due))

                review.items.single().assignee shouldBe null
                review.revision shouldBe 1
                verify(exactly = 0) { reviews.save(any()) }
            }
        }
    })
