package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAgendaSummaryResult
import com.heymoa.analysis.application.dto.MeetingAnalysisReference
import com.heymoa.analysis.application.dto.MeetingRelationKey
import com.heymoa.analysis.application.dto.MeetingReviewSummary
import com.heymoa.analysis.application.dto.MeetingSummaryRegion
import com.heymoa.analysis.application.dto.MeetingSummaryResult
import com.heymoa.analysis.application.dto.MeetingTopicRelation
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.MeetingReviewSummaryStatus
import com.heymoa.analysis.domain.ReviewOriginalProposalRef
import com.heymoa.note.domain.Agenda
import com.heymoa.shared.domain.ProposalKind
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
        val supports = MeetingTopicRelation(insight.proposalId, decision.proposalId, "SUPPORTS_DECISION", "뒷받침")

        fun legacy(paragraphOrdinal: Int = 1, member: MeetingAnalysisReference = insight) = MeetingSummaryResult(
            listOf(
                MeetingSummaryResult.Cluster(
                    1,
                    null,
                    decision,
                    listOf(
                        MeetingSummaryResult.Member(decision, ProposalKind.DECISION, false),
                        MeetingSummaryResult.Member(member, ProposalKind.INSIGHT, true),
                    ),
                    listOf(MeetingRelationKey(insight, decision, "SUPPORTS_DECISION")),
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
                    MeetingSummaryResult.Slots(emptyList(), emptyList(), emptyList(), emptyList()),
                    listOf(MeetingSummaryResult.Sentence("목요일에 배포한다", listOf(decision), emptyList())),
                    emptyList(),
                ),
            ),
        )

        fun agenda(member: MeetingAnalysisReference = insight) = MeetingAgendaSummaryResult(
            "배포를 정했다",
            listOf(MeetingAgendaSummaryResult.Sentence("목요일 배포로 정했다", listOf(decision))),
            listOf(
                MeetingAgendaSummaryResult.Section(
                    1,
                    "배포",
                    decision,
                    listOf(decision, member),
                    listOf(MeetingAgendaSummaryResult.Sentence("배포 일정을 논의했다", listOf(decision))),
                    listOf(MeetingAgendaSummaryResult.Sentence("목요일에 배포한다", listOf(decision))),
                    listOf(MeetingAgendaSummaryResult.Sentence("롤백 계획이 남았다", listOf(insight))),
                ),
            ),
        )

        fun legacyRegion(result: MeetingSummaryResult) =
            MeetingSummaryRegion(MeetingRegionStatus.SUCCEEDED, "0K9GVJT2C4V01", null, result, emptyList())

        fun agendaRegion(result: MeetingAgendaSummaryResult) =
            MeetingSummaryRegion(MeetingRegionStatus.SUCCEEDED, "0K9GVJT2C4V01", result, null, emptyList())

        describe("영역 상태") {
            it("SUMMARY 영역이 없으면 NOT_AVAILABLE, 실패면 FAILED 이고 둘 다 주제가 비어 있다") {
                factory.create(null, emptyList(), emptyList()).status shouldBe MeetingReviewSummaryStatus.NOT_AVAILABLE
                val failed = factory.create(
                    MeetingSummaryRegion(MeetingRegionStatus.FAILED, null, null, null, emptyList()),
                    emptyList(),
                    emptyList(),
                )
                failed.status shouldBe MeetingReviewSummaryStatus.FAILED
                failed.topics.shouldBeEmpty()
            }

            it("대기 중인 영역은 불변식 위반이다") {
                shouldThrow<IllegalStateException> {
                    factory.create(
                        MeetingSummaryRegion(MeetingRegionStatus.PENDING, null, null, null, emptyList()),
                        reviewItems,
                        emptyList(),
                    )
                }
            }
        }

        describe("판 2 안건 요약") {
            it("섹션을 주제로 풀고 안건이 가운데이며 문장은 설명 · 결론 · 남은 일 순서다") {
                val result = factory.create(agendaRegion(agenda()), reviewItems, emptyList())

                result.resultVersion shouldBe "0K9GVJT2C4V01"
                val topic = result.topics.single()
                topic.title shouldBe "배포"
                topic.agendaItemId shouldBe decisionItem
                topic.centerItemId shouldBe decisionItem
                topic.members.map { it.itemId } shouldContainExactly listOf(decisionItem, insightItem)
                topic.sentences.map { it.text } shouldContainExactly
                    listOf("배포 일정을 논의했다", "목요일에 배포한다", "롤백 계획이 남았다")
                topic.openItemIds shouldContainExactly listOf(insightItem)
                topic.alsoItemIds.shouldBeEmpty()
            }

            it("결정 문장은 그 명제가 속한 섹션을 가리키고 헤드라인은 결정 문장들의 섹션을 모은다") {
                val result = factory.create(agendaRegion(agenda()), reviewItems, emptyList())

                result.lead shouldContainExactly listOf(MeetingReviewSummary.LeadSentence("목요일 배포로 정했다", listOf(1)))
                result.headline shouldBe MeetingReviewSummary.Headline("배포를 정했다", listOf(1))
            }

            it("주제 관계는 양 끝이 그 주제 항목 안인 관계만 고른다") {
                val outsider = MeetingTopicRelation(insight.proposalId, "0K9GVJT2C4P09", "SUPPORTS_DECISION", "뒷받침")

                val topic = factory.create(
                    agendaRegion(agenda()),
                    reviewItems,
                    listOf(supports, outsider),
                ).topics.single()

                topic.relations shouldContainExactly
                    listOf(MeetingReviewSummary.Relation(insightItem, decisionItem, "SUPPORTS_DECISION", "뒷받침"))
            }

            it("검토 항목으로 풀리지 않는 참조는 불변식 위반이다") {
                shouldThrow<IllegalStateException> {
                    factory.create(
                        agendaRegion(agenda(member = MeetingAnalysisReference("0K9GVJT2C4P09", 1))),
                        reviewItems,
                        emptyList(),
                    )
                }
            }
        }

        describe("회의 뒤 안건 확정 요약") {
            val settled = MeetingAgendaSummaryResult(
                "배포를 정했다",
                listOf(MeetingAgendaSummaryResult.Sentence("목요일 배포로 정했다", listOf(decision))),
                emptyList(),
                asOfSequence = 9,
            )
            val rows = listOf(
                Agenda(
                    "0K9GVJT2C4A01",
                    "0K9GVJT2C4N01",
                    "배포",
                    true,
                    listOf(decision.proposalId, insight.proposalId, "0K9GVJT2C4P99"),
                    conclusions = listOf(Agenda.Sentence("목요일에 배포한다", listOf(decision.proposalId))),
                    summary = "목요일 배포로 정했다",
                ),
            )

            it("주제를 안건 행에서 만들고 agendaId·완료를 싣고 검토본에 없는 명제는 뺀다") {
                val topic = factory.create(agendaRegion(settled), reviewItems, emptyList(), rows).topics.single()

                topic.agendaId shouldBe "0K9GVJT2C4A01"
                topic.completed shouldBe true
                topic.title shouldBe "배포"
                topic.members.map { it.itemId } shouldBe listOf(decisionItem, insightItem)
                topic.sentences.single().itemIds shouldBe listOf(decisionItem)
                topic.description shouldBe emptyList()
                topic.conclusions.single().text shouldBe "목요일에 배포한다"
                topic.openItems shouldBe emptyList()
                topic.summary shouldBe "목요일 배포로 정했다"
            }

            it("판 2 옛 모양 섹션도 설명·결론·남은 일을 나눠 싣는다") {
                val topic = factory.create(agendaRegion(agenda()), reviewItems, emptyList()).topics.single()

                topic.description.single().text shouldBe "배포 일정을 논의했다"
                topic.conclusions.single().text shouldBe "목요일에 배포한다"
                topic.openItems.single().itemIds shouldBe listOf(insightItem)
            }

            it("결정 문장은 그 명제가 속한 안건을 가리킨다") {
                factory.create(agendaRegion(settled), reviewItems, emptyList(), rows).lead.single().topics shouldBe
                    listOf(1)
            }
        }

        describe("옛 원문 요약") {
            it("클러스터와 문단을 같은 주제 모양으로 합치고 관계는 같은 규칙으로 고른다") {
                val result = factory.create(legacyRegion(legacy()), reviewItems, listOf(supports))

                result.headline shouldBe MeetingReviewSummary.Headline("배포를 정했다", listOf(1))
                val topic = result.topics.single()
                topic.centerItemId shouldBe decisionItem
                topic.members.map { it.itemId } shouldContainExactly listOf(decisionItem, insightItem)
                topic.sentences.single().itemIds shouldContainExactly listOf(decisionItem)
                topic.description shouldBe topic.sentences
                topic.relations.single().label shouldBe "뒷받침"
            }

            it("옛 전문의 줄바꿈과 순서와 항목 참조를 설명에도 보존한다") {
                val original = legacy()
                val sentences = listOf(
                    MeetingSummaryResult.Sentence("첫 설명\n다음 줄", listOf(decision), emptyList()),
                    MeetingSummaryResult.Sentence("마지막 설명", listOf(insight), emptyList()),
                )
                val source = original.copy(
                    paragraphs = listOf(original.paragraphs.single().copy(sentences = sentences)),
                )

                val topic = factory.create(legacyRegion(source), reviewItems, emptyList()).topics.single()

                topic.description shouldContainExactly listOf(
                    MeetingReviewSummary.Sentence("첫 설명\n다음 줄", listOf(decisionItem)),
                    MeetingReviewSummary.Sentence("마지막 설명", listOf(insightItem)),
                )
                topic.sentences shouldBe topic.description
                topic.conclusions.shouldBeEmpty()
                topic.openItems.shouldBeEmpty()
            }

            it("앞 주제의 보조 소속과 뒤 주제의 주 소속을 구분하고 기존 목록은 바꾸지 않는다") {
                val original = legacy()
                val cluster = original.clusters.single()
                val source = original.copy(
                    clusters = listOf(
                        cluster.copy(
                            center = insight,
                            members = listOf(MeetingSummaryResult.Member(insight, ProposalKind.INSIGHT, true)),
                            also = listOf(decision, insight, decision),
                        ),
                        cluster.copy(ordinal = 2),
                    ),
                    paragraphs = original.paragraphs + original.paragraphs.single().copy(ordinal = 2),
                )

                val topics = factory.create(legacyRegion(source), reviewItems, listOf(supports)).topics

                topics[0].members.map { it.itemId } shouldContainExactly listOf(insightItem)
                topics[0].alsoItemIds shouldContainExactly listOf(decisionItem, insightItem, decisionItem)
                topics[0].memberships shouldContainExactly listOf(
                    MeetingReviewSummary.Membership(insightItem, false),
                    MeetingReviewSummary.Membership(decisionItem, true),
                )
                topics[1].memberships shouldContainExactly listOf(
                    MeetingReviewSummary.Membership(decisionItem, false),
                    MeetingReviewSummary.Membership(insightItem, false),
                )
                topics[0].relations.single().label shouldBe "뒷받침"
            }

            it("관계가 없어도 요약은 조립된다") {
                factory.create(
                    legacyRegion(legacy()),
                    reviewItems,
                    emptyList(),
                ).topics.single().relations.shouldBeEmpty()
            }

            it("주 소속 없이 보조 소속만 있는 항목도 보존한다") {
                val original = legacy()
                val source = original.copy(
                    clusters = listOf(original.clusters.single().copy(members = emptyList(), also = listOf(insight))),
                )

                val topic = factory.create(legacyRegion(source), reviewItems, emptyList()).topics.single()

                topic.members.shouldBeEmpty()
                topic.memberships shouldContainExactly listOf(MeetingReviewSummary.Membership(insightItem, true))
            }

            it("짝인 문단이 없는 클러스터는 불변식 위반이다") {
                shouldThrow<IllegalStateException> {
                    factory.create(legacyRegion(legacy(paragraphOrdinal = 2)), reviewItems, emptyList())
                }
            }
        }

        describe("사람이 추가한 항목") {
            it("번호가 맞는 주제의 members 끝에 붙고 번호가 없거나 없는 주제면 붙지 않는다") {
                val human = "0K9GVJT2C4H01"
                val items = reviewItems + humanItem(human, ProposalKind.ACTION_ITEM, 1) +
                    humanItem("0K9GVJT2C4H02", ProposalKind.DECISION, null) +
                    humanItem("0K9GVJT2C4H03", ProposalKind.DECISION, 7)

                val topic = factory.create(agendaRegion(agenda()), items, emptyList()).topics.single()

                topic.members.map { it.itemId } shouldContainExactly listOf(decisionItem, insightItem, human)
                topic.members.last() shouldBe MeetingReviewSummary.Member(human, ProposalKind.ACTION_ITEM)
                topic.memberships.last() shouldBe MeetingReviewSummary.Membership(human, false)
            }

            it("안건 id 를 기억한 항목은 재분석으로 주제 번호가 밀려도 같은 안건에 붙는다") {
                val settled = MeetingAgendaSummaryResult("요약", emptyList(), emptyList(), asOfSequence = 9)
                fun row(id: String, title: String) = Agenda(id, "0K9GVJT2C4N01", title, false, emptyList())
                val human = humanItem("0K9GVJT2C4H01", ProposalKind.ACTION_ITEM, 2, topicAgendaId = "0K9GVJT2C4A02")

                // 처음에는 안건 둘의 두 번째(번호 2)에 더했고, 재분석이 첫 안건을 빼 그 안건이 번호 1 이 됐다
                val topics = factory.create(
                    agendaRegion(settled),
                    reviewItems + human,
                    emptyList(),
                    listOf(row("0K9GVJT2C4A02", "예산")),
                ).topics

                topics.single().members.map { it.itemId } shouldContainExactly listOf("0K9GVJT2C4H01")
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

private fun humanItem(itemId: String, kind: ProposalKind, topicOrdinal: Int?, topicAgendaId: String? = null) =
    MeetingReviewItem(
        itemId,
        1,
        kind,
        "내용",
        true,
        emptyList(),
        null,
        "0K9GVJT2C4U01",
        topicOrdinal = topicOrdinal,
        topicAgendaId = topicAgendaId,
    )
