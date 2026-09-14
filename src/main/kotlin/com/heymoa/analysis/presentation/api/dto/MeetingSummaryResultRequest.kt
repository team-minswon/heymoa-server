package com.heymoa.analysis.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import com.heymoa.analysis.application.dto.MeetingRelationKey
import com.heymoa.analysis.application.dto.MeetingSummaryResult
import com.heymoa.proposal.domain.ProposalKind
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue

/**
 * SUMMARY 결과. 모양은 heymoa-ai 계약이 정하고, 서버는 글과 개수를 해석하지 않아 그 품질 규칙을 두지 않는다.
 * 클러스터·문단의 `ordinal` 짝만 본다 — 계약이 설명으로만 적어 두었고, 어긋나면 요약을 조립할 때 짝 없는 원소가 생긴다.
 */
data class MeetingSummaryResultRequest(
    @field:Valid val clusters: List<Cluster>,
    @param:JsonProperty(required = true) val headline: Headline?,
    val lead: List<LeadSentence>,
    @field:Valid val paragraphs: List<Paragraph>,
) {
    /** 클러스터와 문단은 같은 번호 집합이고, 헤드라인·리드는 있는 번호만 가리키며, 클러스터가 없으면 헤드라인도 없다. */
    @JsonIgnore
    @AssertTrue
    fun isOrdinalsPaired(): Boolean {
        val ordinals = clusters.map { it.ordinal }
        val pointed = headline?.clusters.orEmpty() + lead.flatMap { it.clusters }
        return ordinals.distinct().size == ordinals.size &&
            paragraphs.map { it.ordinal }.sorted() == ordinals.sorted() &&
            ordinals.containsAll(pointed) &&
            (ordinals.isNotEmpty() || headline == null)
    }

    fun toResult() = MeetingSummaryResult(
        clusters.map { it.toCluster() },
        headline?.let { MeetingSummaryResult.Headline(it.text, it.clusters) },
        lead.map { MeetingSummaryResult.LeadSentence(it.text, it.clusters) },
        paragraphs.map { it.toParagraph() },
    )

    data class Cluster(
        val ordinal: Int,
        @param:JsonProperty(required = true) @field:Valid val agenda: MeetingAnalysisReferenceRequest?,
        @param:JsonProperty(required = true) @field:Valid val center: MeetingAnalysisReferenceRequest?,
        @field:Valid val members: List<Member>,
        @field:Valid val relations: List<RelationKey>,
        @field:Valid val also: List<MeetingAnalysisReferenceRequest>,
        val signals: Signals,
    ) {
        fun toCluster() = MeetingSummaryResult.Cluster(
            ordinal,
            agenda?.toReference(),
            center?.toReference(),
            members.map { MeetingSummaryResult.Member(it.proposal.toReference(), it.kind, it.uncertain) },
            relations.map { it.toKey() },
            also.map { it.toReference() },
            MeetingSummaryResult.Signals(signals.proposals, signals.conclusions, signals.open, signals.agendaSequence),
        )
    }

    data class Member(
        @field:Valid val proposal: MeetingAnalysisReferenceRequest,
        val kind: ProposalKind,
        val uncertain: Boolean,
    )

    data class RelationKey(
        @field:Valid val source: MeetingAnalysisReferenceRequest,
        @field:Valid val target: MeetingAnalysisReferenceRequest,
        val kind: String,
    ) {
        fun toKey() = MeetingRelationKey(source.toReference(), target.toReference(), kind)
    }

    data class Signals(
        val proposals: Int,
        val conclusions: Int,
        val open: Int,
        @param:JsonProperty(required = true) val agendaSequence: Long?,
    )

    data class Headline(val text: String, val clusters: List<Int>)

    data class LeadSentence(val text: String, val clusters: List<Int>)

    data class Paragraph(
        val ordinal: Int,
        val topic: String,
        @field:Valid val slots: Slots,
        @field:Valid val sentences: List<Sentence>,
        @field:Valid val open: List<MeetingAnalysisReferenceRequest>,
    ) {
        fun toParagraph() = MeetingSummaryResult.Paragraph(
            ordinal,
            topic,
            MeetingSummaryResult.Slots(
                slots.decisions.map { d ->
                    MeetingSummaryResult.DecisionSlot(d.proposal.toReference(), d.insights.map { it.toReference() })
                },
                slots.actions.map { a ->
                    MeetingSummaryResult.ActionSlot(a.proposal.toReference(), a.progress.map { it.toReference() })
                },
                slots.issues.map { i ->
                    MeetingSummaryResult.IssueSlot(
                        i.proposal.toReference(),
                        i.background.map { it.toReference() },
                        i.resolvedBy.map { it.toReference() },
                    )
                },
                slots.observations.map { it.toReference() },
            ),
            sentences.map { s ->
                MeetingSummaryResult.Sentence(
                    s.text,
                    s.proposals.map(MeetingAnalysisReferenceRequest::toReference),
                    s.relations.map(RelationKey::toKey),
                )
            },
            open.map { it.toReference() },
        )
    }

    data class Slots(
        @field:Valid val decisions: List<DecisionSlot>,
        @field:Valid val actions: List<ActionSlot>,
        @field:Valid val issues: List<IssueSlot>,
        @field:Valid val observations: List<MeetingAnalysisReferenceRequest>,
    )

    data class DecisionSlot(
        @field:Valid val proposal: MeetingAnalysisReferenceRequest,
        @field:Valid val insights: List<MeetingAnalysisReferenceRequest>,
    )

    data class ActionSlot(
        @field:Valid val proposal: MeetingAnalysisReferenceRequest,
        @field:Valid val progress: List<MeetingAnalysisReferenceRequest>,
    )

    data class IssueSlot(
        @field:Valid val proposal: MeetingAnalysisReferenceRequest,
        @field:Valid val background: List<MeetingAnalysisReferenceRequest>,
        @field:Valid val resolvedBy: List<MeetingAnalysisReferenceRequest>,
    )

    data class Sentence(
        val text: String,
        @field:Valid val proposals: List<MeetingAnalysisReferenceRequest>,
        @field:Valid val relations: List<RelationKey>,
    )
}
