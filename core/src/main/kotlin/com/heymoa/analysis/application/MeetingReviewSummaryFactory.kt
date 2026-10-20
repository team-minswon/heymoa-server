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
import com.heymoa.note.domain.Agenda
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
        agendas: List<Agenda> = emptyList(),
    ): MeetingReviewSummary = when (region?.status) {
        null -> MeetingReviewSummary.notAvailable()

        MeetingRegionStatus.FAILED -> MeetingReviewSummary.failed()

        MeetingRegionStatus.PENDING -> error("저장한 callback 에 대기 중인 SUMMARY 영역이 있습니다.")

        MeetingRegionStatus.SUCCEEDED -> {
            val version = checkNotNull(region.resultVersion) { "성공한 SUMMARY 영역에 결과 판이 없습니다." }
            val items = Items(reviewItems, relations)
            region.agenda?.let { if (it.settled) settled(it, agendas, version, items) else agenda(it, version, items) }
                ?: legacy(checkNotNull(region.legacy) { "성공한 SUMMARY 영역에 결과가 없습니다." }, version, items)
        }
    }

    private fun agenda(summary: MeetingAgendaSummaryResult, version: String, items: Items): MeetingReviewSummary {
        // 옛 모양 섹션은 순번을 늘 싣습니다(요청 DTO 가 봅니다)
        fun ordinalOf(section: MeetingAgendaSummaryResult.Section) =
            checkNotNull(section.ordinal) { "옛 모양 SUMMARY 섹션에 순번이 없습니다." }

        fun topicsOf(proposals: List<MeetingAnalysisReference>) = summary.sections.filter { section ->
            proposals.any { it in section.members || it == section.agenda }
        }.map(::ordinalOf)

        val lead = summary.abstract?.let { listOf(MeetingReviewSummary.LeadSentence(it, emptyList())) }
            ?: summary.decisions.map { MeetingReviewSummary.LeadSentence(it.text, topicsOf(it.proposals)) }
        fun sentences(sentences: List<MeetingAgendaSummaryResult.Sentence>) =
            sentences.map { MeetingReviewSummary.Sentence(it.text, items.items(it.proposals)) }

        val topics = summary.sections.sortedBy(::ordinalOf).map { section ->
            val agenda = section.agenda?.let(items::item)
            items.topic(
                ordinalOf(section),
                section.title,
                agenda,
                agenda,
                items.items(section.members),
                emptyList(),
                sentences(section.description + section.conclusions + section.openItems),
                items.items(section.openItems.flatMap { it.proposals }.distinct()),
            ).copy(
                description = sentences(section.description),
                conclusions = sentences(section.conclusions),
                openItems = sentences(section.openItems),
            )
        }
        val headline = summary.headline?.let { text ->
            MeetingReviewSummary.Headline(text, lead.flatMap { it.topics }.distinct())
        }
        return MeetingReviewSummary(MeetingReviewSummaryStatus.SUCCEEDED, version, headline, lead, topics)
    }

    /**
     * 회의 뒤 안건 확정이 쓴 노트이면 주제를 안건 행(정본)에서 만듭니다. 문장·완료·소속이 행에 있고 SUMMARY 원문은 머리말과
     * 결정 문장만 줍니다. 검토본에 없는 명제(검토본 뒤에 생겼거나 철회된 것)는 주제에서 빠집니다.
     */
    private fun settled(
        summary: MeetingAgendaSummaryResult,
        agendas: List<Agenda>,
        version: String,
        items: Items,
    ): MeetingReviewSummary {
        fun ordinalsOf(proposalIds: List<String>) = agendas.withIndex()
            .filter { (_, agenda) -> agenda.proposalIds.any(proposalIds::contains) }
            .map { it.index + 1 }

        fun sentences(sentences: List<Agenda.Sentence>) =
            sentences.map { MeetingReviewSummary.Sentence(it.text, it.proposalIds.mapNotNull(items::itemOf)) }

        val lead = summary.abstract?.let { listOf(MeetingReviewSummary.LeadSentence(it, emptyList())) }
            ?: summary.decisions.map { sentence ->
                MeetingReviewSummary.LeadSentence(sentence.text, ordinalsOf(sentence.proposals.map { it.proposalId }))
            }
        val topics = agendas.mapIndexed { index, agenda ->
            items.topic(
                index + 1,
                agenda.title,
                null,
                null,
                agenda.proposalIds.mapNotNull(items::itemOf),
                emptyList(),
                sentences(agenda.description + agenda.conclusions + agenda.openItems),
                agenda.openItems.flatMap { it.proposalIds }.distinct().mapNotNull(items::itemOf),
                agenda.id,
                agenda.completed,
            ).copy(
                description = sentences(agenda.description),
                conclusions = sentences(agenda.conclusions),
                openItems = sentences(agenda.openItems),
                summary = agenda.summary,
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
            ).let { it.copy(description = it.sentences) }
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

        // 사람이 추가한 항목은 명제 참조가 없으므로 저장된 주제를 따라 그 주제 끝에 붙습니다. 안건 id 가 있으면 그것으로,
        // 없으면(옛 요약에서 더한 항목) 주제 번호로 찾습니다 — 재분석이 안건을 빼도 번호가 밀린 다른 주제에 붙지 않습니다
        private val added = reviewItems.filter { it.originalProposalRef == null && it.topicOrdinal != null }

        private fun addedTo(ordinal: Int, agendaId: String?) = added.filter { item ->
            item.topicAgendaId?.let { it == agendaId } ?: (item.topicOrdinal == ordinal)
        }

        fun item(reference: MeetingAnalysisReference): String = checkNotNull(byProposal[reference.proposalId]) {
            "SUMMARY 가 가리키는 명제의 검토 항목이 없습니다: proposalId=${reference.proposalId}"
        }.itemId

        fun items(references: List<MeetingAnalysisReference>) = references.map(::item)

        fun itemOf(proposalId: String): String? = byProposal[proposalId]?.itemId

        fun topic(
            ordinal: Int,
            title: String,
            agendaItemId: String?,
            centerItemId: String?,
            memberItemIds: List<String>,
            alsoItemIds: List<String>,
            sentences: List<MeetingReviewSummary.Sentence>,
            openItemIds: List<String>,
            agendaId: String? = null,
            completed: Boolean = false,
        ): MeetingReviewSummary.Topic {
            val byItem = byProposal.values.associateBy { it.itemId }
            val members = memberItemIds.map { MeetingReviewSummary.Member(it, byItem.getValue(it).kind) } +
                addedTo(ordinal, agendaId).map { MeetingReviewSummary.Member(it.itemId, it.kind) }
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
                agendaId,
                completed,
            )
        }
    }
}
