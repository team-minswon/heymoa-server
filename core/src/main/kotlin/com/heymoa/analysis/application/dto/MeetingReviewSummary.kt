package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.MeetingReviewSummaryStatus
import com.heymoa.shared.domain.ProposalKind

data class MeetingReviewSummary(
    val status: MeetingReviewSummaryStatus,
    val resultVersion: String?,
    val headline: Headline?,
    val lead: List<LeadSentence>,
    val topics: List<Topic>,
) {
    data class Headline(val text: String, val topics: List<Int>)

    data class LeadSentence(val text: String, val topics: List<Int>)

    data class Topic(
        val ordinal: Int,
        val title: String,
        val agendaItemId: String?,
        val centerItemId: String?,
        val members: List<Member>,
        val alsoItemIds: List<String>,
        val relations: List<Relation>,
        val sentences: List<Sentence>,
        val openItemIds: List<String>,
        val agendaId: String? = null,
        val completed: Boolean = false,
        val description: List<Sentence> = emptyList(),
        val conclusions: List<Sentence> = emptyList(),
        val openItems: List<Sentence> = emptyList(),
        val summary: String? = null,
    ) {
        val memberships: List<Membership>
            get() = (
                members.map { Membership(it.itemId, secondary = false) } +
                    alsoItemIds.map { Membership(it, secondary = true) }
                )
                .distinctBy { it.itemId }
    }

    data class Member(val itemId: String, val kind: ProposalKind)

    data class Membership(val itemId: String, val secondary: Boolean)

    data class Relation(val sourceItemId: String, val targetItemId: String, val kind: String, val label: String)

    data class Sentence(val text: String, val itemIds: List<String>)

    companion object {
        fun notAvailable() =
            MeetingReviewSummary(MeetingReviewSummaryStatus.NOT_AVAILABLE, null, null, emptyList(), emptyList())

        fun failed() = MeetingReviewSummary(MeetingReviewSummaryStatus.FAILED, null, null, emptyList(), emptyList())
    }
}
