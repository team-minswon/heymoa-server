package com.heymoa.analysis.application.dto

import com.heymoa.proposal.domain.ProposalKind

/**
 * SUMMARY 결과. 명제를 주제 클러스터로 묶은 골격과 그 위의 서술이고, 클러스터와 문단은 `ordinal` 로 짝이 맞는다.
 * 명제 참조와 같은 실행 RELATIONS 결과의 관계 키만 담고, 인용 발화는 없다.
 */
data class MeetingSummaryResult(
    val clusters: List<Cluster>,
    val headline: Headline?,
    val lead: List<LeadSentence>,
    val paragraphs: List<Paragraph>,
) : MeetingAnalysisResult {
    override val references: Set<MeetingAnalysisReference>
        get() = (clusters.flatMap { it.references } + paragraphs.flatMap { it.references }).toSet()

    override val citations: Set<String>
        get() = emptySet()

    /** 클러스터와 문장이 가리키는 관계. 같은 callback 의 RELATIONS 결과에 있어야 한다. */
    val relationKeys: Set<MeetingRelationKey>
        get() = (clusters.flatMap { it.relations } + paragraphs.flatMap { p -> p.sentences.flatMap { it.relations } })
            .toSet()

    data class Cluster(
        val ordinal: Int,
        val agenda: MeetingAnalysisReference?,
        val center: MeetingAnalysisReference?,
        val members: List<Member>,
        val relations: List<MeetingRelationKey>,
        val also: List<MeetingAnalysisReference>,
        val signals: Signals,
    ) {
        val references: List<MeetingAnalysisReference>
            get() = listOfNotNull(agenda, center) + members.map { it.proposal } +
                relations.flatMap { it.references } + also
    }

    data class Member(val proposal: MeetingAnalysisReference, val kind: ProposalKind, val uncertain: Boolean)

    data class Signals(val proposals: Int, val conclusions: Int, val open: Int, val agendaSequence: Long?)

    data class Headline(val text: String, val clusters: List<Int>)

    data class LeadSentence(val text: String, val clusters: List<Int>)

    data class Paragraph(
        val ordinal: Int,
        val topic: String,
        val slots: Slots,
        val sentences: List<Sentence>,
        val open: List<MeetingAnalysisReference>,
    ) {
        val references: List<MeetingAnalysisReference>
            get() = slots.references + sentences.flatMap { it.references } + open
    }

    data class Slots(
        val decisions: List<DecisionSlot>,
        val actions: List<ActionSlot>,
        val issues: List<IssueSlot>,
        val observations: List<MeetingAnalysisReference>,
    ) {
        val references: List<MeetingAnalysisReference>
            get() = decisions.flatMap { listOf(it.proposal) + it.insights } +
                actions.flatMap { listOf(it.proposal) + it.progress } +
                issues.flatMap { listOf(it.proposal) + it.background + it.resolvedBy } +
                observations
    }

    data class DecisionSlot(val proposal: MeetingAnalysisReference, val insights: List<MeetingAnalysisReference>)

    data class ActionSlot(val proposal: MeetingAnalysisReference, val progress: List<MeetingAnalysisReference>)

    data class IssueSlot(
        val proposal: MeetingAnalysisReference,
        val background: List<MeetingAnalysisReference>,
        val resolvedBy: List<MeetingAnalysisReference>,
    )

    data class Sentence(
        val text: String,
        val proposals: List<MeetingAnalysisReference>,
        val relations: List<MeetingRelationKey>,
    ) {
        val references: List<MeetingAnalysisReference>
            get() = proposals + relations.flatMap { it.references }
    }
}
