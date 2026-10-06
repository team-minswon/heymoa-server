package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAgendaSummaryResult
import com.heymoa.analysis.application.dto.MeetingAnalysisReference
import com.heymoa.analysis.application.dto.MeetingReviewSummary
import com.heymoa.analysis.application.dto.MeetingSummaryRegion
import com.heymoa.analysis.application.dto.MeetingSummaryResult
import com.heymoa.analysis.application.dto.MeetingTopicRelation
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.MeetingReviewSummaryStatus
import org.springframework.stereotype.Component

/**
 * 보관한 SUMMARY 를 화면 어휘로 다시 조립합니다. 명제 참조를 검토 항목 ID 로 풀고, 주제의 관계는 양 끝이 그 주제 항목 안에 있는
 * 회의 안 관계를 고릅니다 — 요약은 관계를 가리키지 않습니다.
 *
 * 검토본은 처음 저장된 callback 때 원장 명제 전부로 만들어지므로, 요약이 가리키는 명제의 검토 항목이 없으면 불변식 위반입니다.
 */
@Component
class MeetingReviewSummaryFactory {
    fun create(
        region: MeetingSummaryRegion?,
        reviewItems: List<MeetingReviewItem>,
        relations: List<MeetingTopicRelation>,
    ): MeetingReviewSummary = when (region?.status) {
        null -> MeetingReviewSummary.notAvailable()

        MeetingRegionStatus.FAILED -> MeetingReviewSummary.failed()

        MeetingRegionStatus.PENDING -> error("저장한 callback 에 대기 중인 SUMMARY 영역이 있습니다.")

        MeetingRegionStatus.SUCCEEDED -> {
            val version = checkNotNull(region.resultVersion) { "성공한 SUMMARY 영역에 결과 판이 없습니다." }
            val items = Items(reviewItems, relations)
            region.agenda?.let { agenda(it, version, items) }
                ?: legacy(checkNotNull(region.legacy) { "성공한 SUMMARY 영역에 결과가 없습니다." }, version, items)
        }
    }

    private fun agenda(summary: MeetingAgendaSummaryResult, version: String, items: Items): MeetingReviewSummary {
        fun topicsOf(proposals: List<MeetingAnalysisReference>) = summary.sections.filter { section ->
            proposals.any { it in section.members || it == section.agenda }
        }.map { it.ordinal }

        val lead = summary.decisions.map { MeetingReviewSummary.LeadSentence(it.text, topicsOf(it.proposals)) }
        val topics = summary.sections.sortedBy { it.ordinal }.map { section ->
            val agenda = section.agenda?.let(items::item)
            val sentences = section.description + section.conclusions + section.openItems
            items.topic(
                section.ordinal,
                section.title,
                agenda,
                agenda,
                items.items(section.members),
                emptyList(),
                sentences.map { MeetingReviewSummary.Sentence(it.text, items.items(it.proposals)) },
                items.items(section.openItems.flatMap { it.proposals }.distinct()),
            )
        }
        val headline = summary.headline?.let { text ->
            MeetingReviewSummary.Headline(text, lead.flatMap { it.topics }.distinct())
        }
        return MeetingReviewSummary(MeetingReviewSummaryStatus.SUCCEEDED, version, headline, lead, topics)
    }

    private fun legacy(summary: MeetingSummaryResult, version: String, items: Items): MeetingReviewSummary {
        val paragraphs = summary.paragraphs.associateBy { it.ordinal }
        val topics = summary.clusters.sortedBy { it.ordinal }.map { cluster ->
            val paragraph = checkNotNull(paragraphs[cluster.ordinal]) {
                "클러스터와 짝인 문단이 없습니다: ordinal=${cluster.ordinal}"
            }
            items.topic(
                cluster.ordinal,
                paragraph.topic,
                cluster.agenda?.let(items::item),
                cluster.center?.let(items::item),
                items.items(cluster.members.map { it.proposal }),
                items.items(cluster.also),
                paragraph.sentences.map { MeetingReviewSummary.Sentence(it.text, items.items(it.proposals)) },
                items.items(paragraph.open),
            )
        }
        return MeetingReviewSummary(
            MeetingReviewSummaryStatus.SUCCEEDED,
            version,
            summary.headline?.let { MeetingReviewSummary.Headline(it.text, it.clusters) },
            summary.lead.map { MeetingReviewSummary.LeadSentence(it.text, it.clusters) },
            topics,
        )
    }

    private class Items(reviewItems: List<MeetingReviewItem>, private val relations: List<MeetingTopicRelation>) {
        private val byProposal = reviewItems
            .mapNotNull { item -> item.originalProposalRef?.let { it.proposalId to item } }
            .toMap()

        // 사람이 추가한 항목은 명제 참조가 없으므로, 저장된 주제 번호를 따라 그 주제 끝에 붙습니다
        private val addedByTopic = reviewItems.filter { it.originalProposalRef == null && it.topicOrdinal != null }
            .groupBy { it.topicOrdinal }

        fun item(reference: MeetingAnalysisReference): String = checkNotNull(byProposal[reference.proposalId]) {
            "SUMMARY 가 가리키는 명제의 검토 항목이 없습니다: proposalId=${reference.proposalId}"
        }.itemId

        fun items(references: List<MeetingAnalysisReference>) = references.map(::item)

        fun topic(
            ordinal: Int,
            title: String,
            agendaItemId: String?,
            centerItemId: String?,
            memberItemIds: List<String>,
            alsoItemIds: List<String>,
            sentences: List<MeetingReviewSummary.Sentence>,
            openItemIds: List<String>,
        ): MeetingReviewSummary.Topic {
            val byItem = byProposal.values.associateBy { it.itemId }
            val members = memberItemIds.map { MeetingReviewSummary.Member(it, byItem.getValue(it).kind) } +
                addedByTopic[ordinal].orEmpty().map { MeetingReviewSummary.Member(it.itemId, it.kind) }
            val inTopic = (listOfNotNull(agendaItemId, centerItemId) + memberItemIds + alsoItemIds).toSet()
            val topicRelations = relations.mapNotNull { relation ->
                val source = byProposal[relation.sourceProposalId]?.itemId
                val target = byProposal[relation.targetProposalId]?.itemId
                if (source in inTopic && target in inTopic && source != null && target != null) {
                    MeetingReviewSummary.Relation(source, target, relation.kind, relation.label)
                } else {
                    null
                }
            }
            return MeetingReviewSummary.Topic(
                ordinal,
                title,
                agendaItemId,
                centerItemId,
                members,
                alsoItemIds,
                topicRelations,
                sentences,
                openItemIds,
            )
        }
    }
}
