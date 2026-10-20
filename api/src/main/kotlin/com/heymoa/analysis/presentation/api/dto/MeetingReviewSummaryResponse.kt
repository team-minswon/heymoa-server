package com.heymoa.analysis.presentation.api.dto

import com.heymoa.analysis.application.dto.MeetingReviewSummary
import com.heymoa.analysis.domain.MeetingReviewSummaryStatus
import com.heymoa.shared.domain.ProposalKind

data class MeetingReviewSummaryResponse(
    val noteId: String,
    val status: MeetingReviewSummaryStatus,
    val resultVersion: String?,
    val headline: HeadlineResponse?,
    val lead: List<LeadSentenceResponse>,
    val topics: List<TopicResponse>,
) {
    /** [topics] 의 새 이름(APP-925). 웹이 옮겨 가는 동안 두 이름으로 같은 목록을 내고, server ② 에서 [topics] 를 지웁니다. */
    val agendas: List<TopicResponse> get() = topics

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
        val openItemIds: List<String>,
        val agendaId: String?,
        val completed: Boolean,
        val description: List<SentenceResponse>,
        val conclusions: List<SentenceResponse>,
        val openItems: List<SentenceResponse>,
        val summary: String?,
        val memberships: List<MembershipResponse>,
    )

    data class MemberResponse(val itemId: String, val kind: ProposalKind)

    data class MembershipResponse(val itemId: String, val secondary: Boolean)

    data class RelationResponse(
        val sourceItemId: String,
        val targetItemId: String,
        val kind: String,
        val label: String,
    )

    data class SentenceResponse(val text: String, val itemIds: List<String>)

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
            topic.members.map { MemberResponse(it.itemId, it.kind) },
            topic.alsoItemIds,
            topic.relations.map { RelationResponse(it.sourceItemId, it.targetItemId, it.kind, it.label) },
            topic.sentences.map { SentenceResponse(it.text, it.itemIds) },
            topic.openItemIds,
            topic.agendaId,
            topic.completed,
            topic.description.map { SentenceResponse(it.text, it.itemIds) },
            topic.conclusions.map { SentenceResponse(it.text, it.itemIds) },
            topic.openItems.map { SentenceResponse(it.text, it.itemIds) },
            topic.summary,
            topic.memberships.map { MembershipResponse(it.itemId, it.secondary) },
        )
    }
}
