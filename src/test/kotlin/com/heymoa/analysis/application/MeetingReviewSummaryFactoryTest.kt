package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisReference
import com.heymoa.analysis.application.dto.MeetingRelationKey
import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.analysis.application.dto.MeetingReviewSummary
import com.heymoa.analysis.application.dto.MeetingSummaryRegion
import com.heymoa.analysis.application.dto.MeetingSummaryResult
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.analysis.domain.MeetingRelationJudgment
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.MeetingReviewSummaryStatus
import com.heymoa.analysis.domain.ReviewOriginalProposalRef
import com.heymoa.proposal.domain.ProposalKind
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

/** 조립은 DB 없이 도는 계산이라 단위 테스트다. 원천 읽기와 권한은 [MeetingReviewControllerApiTest] 가 본다. */
class MeetingReviewSummaryFactoryTest :
    DescribeSpec({
        val factory = MeetingReviewSummaryFactory()
        val decision = MeetingAnalysisReference("0K9GVJT2C4P01", 1)
        val insight = MeetingAnalysisReference("0K9GVJT2C4P02", 2)
        val decisionItem = "0K9GVJT2C4I01"
        val insightItem = "0K9GVJT2C4I02"
        val reviewItems = listOf(
            reviewItem(decisionItem, decision, ProposalKind.DECISION),
            reviewItem(insightItem, insight, ProposalKind.INSIGHT),
        )
        val key = MeetingRelationKey(insight, decision, "SUPPORTS_DECISION")
        val relations = MeetingRelationsResult(
            emptyList(),
            listOf(
                MeetingRelationsResult.Relation(
                    insight,
                    decision,
                    "SUPPORTS_DECISION",
                    "뒷받침",
                    1,
                    "근거",
                    MeetingRelationJudgment.UNCERTAIN,
                    listOf("0K9GVJT2C4S01"),
                ),
            ),
        )

        fun summary(paragraphOrdinal: Int = 1, member: MeetingAnalysisReference = insight) = MeetingSummaryResult(
            listOf(
                MeetingSummaryResult.Cluster(
                    1,
                    null,
                    decision,
                    listOf(
                        MeetingSummaryResult.Member(decision, ProposalKind.DECISION, false),
                        MeetingSummaryResult.Member(member, ProposalKind.INSIGHT, true),
                    ),
                    listOf(key),
                    emptyList(),
                    MeetingSummaryResult.Signals(2, 1, 0, null),
                ),
            ),
            MeetingSummaryResult.Headline("배포를 정했다", listOf(1)),
            listOf(MeetingSummaryResult.LeadSentence("목요일 배포로 정했다", listOf(1))),
            listOf(
                MeetingSummaryResult.Paragraph(
                    paragraphOrdinal,
                    "배포",
                    MeetingSummaryResult.Slots(
                        listOf(MeetingSummaryResult.DecisionSlot(decision, listOf(insight))),
                        emptyList(),
                        emptyList(),
                        emptyList(),
                    ),
                    listOf(MeetingSummaryResult.Sentence("목요일에 배포한다", listOf(decision), listOf(key))),
                    emptyList(),
                ),
            ),
        )

        fun succeeded(result: MeetingSummaryResult, relationsResult: MeetingRelationsResult? = relations) =
            MeetingSummaryRegion(MeetingRegionStatus.SUCCEEDED, "0K9GVJT2C4V01", result, relationsResult)

        describe("영역 상태") {
            it("SUMMARY 영역이 없으면 NOT_AVAILABLE, 실패면 FAILED 이고 둘 다 주제가 비어 있다") {
                factory.create(null, emptyList()).status shouldBe MeetingReviewSummaryStatus.NOT_AVAILABLE
                val failed = factory.create(
                    MeetingSummaryRegion(MeetingRegionStatus.FAILED, null, null, null),
                    emptyList(),
                )
                failed.status shouldBe MeetingReviewSummaryStatus.FAILED
                failed.topics.shouldBeEmpty()
            }
        }

        describe("성공한 SUMMARY") {
            it("클러스터와 문단을 주제 하나로 합치고 명제 참조를 검토 항목 ID 로 푼다") {
                val result = factory.create(succeeded(summary()), reviewItems)

                result.resultVersion shouldBe "0K9GVJT2C4V01"
                result.headline shouldBe MeetingReviewSummary.Headline("배포를 정했다", listOf(1))
                val topic = result.topics.single()
                topic.title shouldBe "배포"
                topic.centerItemId shouldBe decisionItem
                topic.members.map { it.itemId } shouldContainExactly listOf(decisionItem, insightItem)
                topic.sentences.single().itemIds shouldContainExactly listOf(decisionItem)
                topic.outline.decisions.single() shouldBe
                    MeetingReviewSummary.DecisionEntry(decisionItem, listOf(insightItem))
                topic.signals shouldBe MeetingReviewSummary.Signals(2, 1, 0, null)
            }

            it("관계와 문장 관계를 검토 항목으로 풀고 관계에는 RELATIONS 결과의 이름·이유·판정·근거를 붙인다") {
                val topic = factory.create(succeeded(summary()), reviewItems).topics.single()

                val keyOfItems = MeetingReviewSummary.RelationKey(insightItem, decisionItem, "SUPPORTS_DECISION")
                topic.relations.single() shouldBe MeetingReviewSummary.Relation(
                    keyOfItems,
                    "뒷받침",
                    "근거",
                    MeetingRelationJudgment.UNCERTAIN,
                    listOf("0K9GVJT2C4S01"),
                )
                topic.sentences.single().relations shouldContainExactly listOf(keyOfItems)
            }

            it("안건·함께 붙은 항목·리드·할 일·이슈·관찰·열린 항목의 참조를 각자의 자리로 푼다") {
                fun ref(n: Int) = MeetingAnalysisReference("0K9GVJT2C4Q%02d".format(n), 1)
                fun item(n: Int) = "0K9GVJT2C4J%02d".format(n)
                val items = (1..10).map { reviewItem(item(it), ref(it), ProposalKind.INSIGHT) }
                val result = MeetingSummaryResult(
                    listOf(
                        MeetingSummaryResult.Cluster(
                            1,
                            ref(1),
                            ref(2),
                            emptyList(),
                            emptyList(),
                            listOf(ref(3)),
                            MeetingSummaryResult.Signals(9, 3, 1, 4),
                        ),
                    ),
                    null,
                    listOf(MeetingSummaryResult.LeadSentence("리드", listOf(1))),
                    listOf(
                        MeetingSummaryResult.Paragraph(
                            1,
                            "주제",
                            MeetingSummaryResult.Slots(
                                emptyList(),
                                listOf(MeetingSummaryResult.ActionSlot(ref(4), listOf(ref(5)))),
                                listOf(MeetingSummaryResult.IssueSlot(ref(6), listOf(ref(7)), listOf(ref(8)))),
                                listOf(ref(9)),
                            ),
                            emptyList(),
                            listOf(ref(10)),
                        ),
                    ),
                )

                val summary = factory.create(succeeded(result), items)

                summary.lead shouldContainExactly listOf(MeetingReviewSummary.LeadSentence("리드", listOf(1)))
                val topic = summary.topics.single()
                topic.agendaItemId shouldBe item(1)
                topic.centerItemId shouldBe item(2)
                topic.alsoItemIds shouldContainExactly listOf(item(3))
                topic.outline shouldBe MeetingReviewSummary.Outline(
                    emptyList(),
                    listOf(MeetingReviewSummary.ActionItemEntry(item(4), listOf(item(5)))),
                    listOf(MeetingReviewSummary.IssueEntry(item(6), listOf(item(7)), listOf(item(8)))),
                    listOf(item(9)),
                )
                topic.openItemIds shouldContainExactly listOf(item(10))
                topic.signals shouldBe MeetingReviewSummary.Signals(9, 3, 1, 4)
            }

            it("사람이 추가한 항목은 번호가 맞는 주제의 members 에서 AI 멤버 뒤에 uncertain=false 로 붙는다") {
                val human = "0K9GVJT2C4H01"
                val items = reviewItems + humanItem(human, ProposalKind.ACTION_ITEM, 1)

                val topic = factory.create(succeeded(summary()), items).topics.single()

                topic.members.map { it.itemId } shouldContainExactly listOf(decisionItem, insightItem, human)
                topic.members.last() shouldBe MeetingReviewSummary.Member(human, ProposalKind.ACTION_ITEM, false)
                topic.outline.actionItems.shouldBeEmpty()
                topic.signals shouldBe MeetingReviewSummary.Signals(2, 1, 0, null)
            }

            it("번호가 없거나 요약에 없는 주제를 가리키는 사람 항목은 어느 members 에도 붙지 않는다") {
                val items = reviewItems + humanItem("0K9GVJT2C4H01", ProposalKind.DECISION, null) +
                    humanItem("0K9GVJT2C4H02", ProposalKind.DECISION, 7)

                val topic = factory.create(succeeded(summary()), items).topics.single()

                topic.members.map { it.itemId } shouldContainExactly listOf(decisionItem, insightItem)
            }

            it("RELATIONS 결과에 없는 관계 키와 대기 중인 영역은 불변식 위반이다") {
                shouldThrow<IllegalStateException> {
                    factory.create(succeeded(summary(), MeetingRelationsResult(emptyList(), emptyList())), reviewItems)
                }
                shouldThrow<IllegalStateException> {
                    factory.create(MeetingSummaryRegion(MeetingRegionStatus.PENDING, null, null, null), reviewItems)
                }
            }

            it("검토 항목으로 풀리지 않는 참조는 불변식 위반이다") {
                val outsider = MeetingAnalysisReference("0K9GVJT2C4P09", 1)
                shouldThrow<IllegalStateException> {
                    factory.create(succeeded(summary(member = outsider)), reviewItems)
                }
            }

            it("짝인 문단이 없는 클러스터와 RELATIONS 결과 없는 성공은 불변식 위반이다") {
                shouldThrow<IllegalStateException> {
                    factory.create(succeeded(summary(paragraphOrdinal = 2)), reviewItems)
                }
                shouldThrow<IllegalStateException> { factory.create(succeeded(summary(), null), reviewItems) }
            }
        }
    })

private fun reviewItem(itemId: String, reference: MeetingAnalysisReference, kind: ProposalKind) = MeetingReviewItem(
    itemId,
    1,
    kind,
    "내용",
    true,
    emptyList(),
    ReviewOriginalProposalRef(reference.proposalId, reference.revision),
    null,
)

private fun humanItem(itemId: String, kind: ProposalKind, topicOrdinal: Int?) =
    MeetingReviewItem(itemId, 1, kind, "내용", true, emptyList(), null, "0K9GVJT2C4U01", topicOrdinal = topicOrdinal)
