package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.MeetingRelationJudgment
import com.heymoa.analysis.domain.MeetingReviewSummaryStatus
import com.heymoa.proposal.domain.ProposalKind

/**
 * 화면 어휘로 다시 조립한 회의 요약. 클러스터와 문단이 주제 하나로 합쳐지고, 명제 참조는 전부 검토 항목 ID 로 풀려 있다.
 * 성공이 아니면 헤드라인·리드·주제가 비어 있다.
 */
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
        val outline: Outline,
        val openItemIds: List<String>,
        val signals: Signals,
    )

    data class Member(val itemId: String, val kind: ProposalKind, val uncertain: Boolean)

    data class RelationKey(val sourceItemId: String, val targetItemId: String, val kind: String)

    data class Relation(
        val key: RelationKey,
        val label: String,
        val reason: String,
        val judgment: MeetingRelationJudgment,
        val evidence: List<String>,
    )

    data class Sentence(val text: String, val itemIds: List<String>, val relations: List<RelationKey>)

    data class Outline(
        val decisions: List<DecisionEntry>,
        val actionItems: List<ActionItemEntry>,
        val issues: List<IssueEntry>,
        val observationItemIds: List<String>,
    )

    data class DecisionEntry(val itemId: String, val insightItemIds: List<String>)

    data class ActionItemEntry(val itemId: String, val progressItemIds: List<String>)

    data class IssueEntry(val itemId: String, val backgroundItemIds: List<String>, val resolvedByItemIds: List<String>)

    data class Signals(val itemCount: Int, val conclusionCount: Int, val openCount: Int, val agendaSequence: Long?)

    companion object {
        fun notAvailable() =
            MeetingReviewSummary(MeetingReviewSummaryStatus.NOT_AVAILABLE, null, null, emptyList(), emptyList())

        fun failed() = MeetingReviewSummary(MeetingReviewSummaryStatus.FAILED, null, null, emptyList(), emptyList())
    }
}
