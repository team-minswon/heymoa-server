package com.heymoa.analysis.presentation.api.dto

import com.heymoa.analysis.application.dto.MeetingReviewSummary
import com.heymoa.analysis.domain.MeetingRelationJudgment
import com.heymoa.analysis.domain.MeetingReviewSummaryStatus
import com.heymoa.proposal.domain.ProposalKind

data class MeetingReviewSummaryResponse(
    val noteId: String,
    val status: MeetingReviewSummaryStatus,
    val resultVersion: String?,
    val headline: HeadlineResponse?,
    val lead: List<LeadSentenceResponse>,
    val topics: List<TopicResponse>,
) {
    data class HeadlineResponse(val text: String, val topics: List<Int>)

    data class LeadSentenceResponse(val text: String, val topics: List<Int>)

    data class TopicResponse(
        val ordinal: Int,
        val title: String,
        val agendaItemId: String?,
        val centerItemId: String?,
        val members: List<MemberResponse>,
        val alsoItemIds: List<String>,
        val relations: List<RelationResponse>,
        val sentences: List<SentenceResponse>,
        val outline: OutlineResponse,
        val openItemIds: List<String>,
        val signals: SignalsResponse,
    )

    data class MemberResponse(val itemId: String, val kind: ProposalKind, val uncertain: Boolean)

    data class RelationKeyResponse(val sourceItemId: String, val targetItemId: String, val kind: String)

    data class RelationResponse(
        val sourceItemId: String,
        val targetItemId: String,
        val kind: String,
        val label: String,
        val reason: String,
        val judgment: MeetingRelationJudgment,
        val evidence: List<String>,
    )

    data class SentenceResponse(val text: String, val itemIds: List<String>, val relations: List<RelationKeyResponse>)

    data class OutlineResponse(
        val decisions: List<DecisionResponse>,
        val actionItems: List<ActionItemResponse>,
        val issues: List<IssueResponse>,
        val observationItemIds: List<String>,
    )

    data class DecisionResponse(val itemId: String, val insightItemIds: List<String>)

    data class ActionItemResponse(val itemId: String, val progressItemIds: List<String>)

    data class IssueResponse(
        val itemId: String,
        val backgroundItemIds: List<String>,
        val resolvedByItemIds: List<String>,
    )

    data class SignalsResponse(
        val itemCount: Int,
        val conclusionCount: Int,
        val openCount: Int,
        val agendaSequence: Long?,
    )

    companion object {
        fun from(noteId: String, summary: MeetingReviewSummary) = MeetingReviewSummaryResponse(
            noteId,
            summary.status,
            summary.resultVersion,
            summary.headline?.let { HeadlineResponse(it.text, it.topics) },
            summary.lead.map { LeadSentenceResponse(it.text, it.topics) },
            summary.topics.map(::topic),
        )

        private fun topic(topic: MeetingReviewSummary.Topic) = TopicResponse(
            topic.ordinal,
            topic.title,
            topic.agendaItemId,
            topic.centerItemId,
            topic.members.map { MemberResponse(it.itemId, it.kind, it.uncertain) },
            topic.alsoItemIds,
            topic.relations.map {
                RelationResponse(
                    it.key.sourceItemId,
                    it.key.targetItemId,
                    it.key.kind,
                    it.label,
                    it.reason,
                    it.judgment,
                    it.evidence,
                )
            },
            topic.sentences.map { sentence ->
                SentenceResponse(
                    sentence.text,
                    sentence.itemIds,
                    sentence.relations.map { RelationKeyResponse(it.sourceItemId, it.targetItemId, it.kind) },
                )
            },
            topic.outline.let { outline ->
                OutlineResponse(
                    outline.decisions.map { DecisionResponse(it.itemId, it.insightItemIds) },
                    outline.actionItems.map { ActionItemResponse(it.itemId, it.progressItemIds) },
                    outline.issues.map { IssueResponse(it.itemId, it.backgroundItemIds, it.resolvedByItemIds) },
                    outline.observationItemIds,
                )
            },
            topic.openItemIds,
            topic.signals.let { SignalsResponse(it.itemCount, it.conclusionCount, it.openCount, it.agendaSequence) },
        )
    }
}
