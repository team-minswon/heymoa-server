package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.MeetingReviewSummaryStatus
import com.heymoa.shared.domain.ProposalKind

/**
 * 화면 어휘로 다시 조립한 회의 요약입니다. 판 2 의 안건 섹션과 옛 원문의 클러스터 · 문단이 같은 주제 모양이 되고, 명제 참조는
 * 모두 검토 항목 ID 로 풀려 있습니다. 성공이 아니면 헤드라인, 리드, 주제가 비어 있습니다.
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
        val openItemIds: List<String>,
        /** 노트 안건의 id. 회의 뒤 안건 확정이 쓴 노트만 있고 옛 노트는 null 입니다. */
        val agendaId: String? = null,
        val completed: Boolean = false,
        /** 옛 원문 요약은 전문을 설명에 보존하고, 안건 요약은 설명·결론·남은 일을 나눕니다. */
        val description: List<Sentence> = emptyList(),
        val conclusions: List<Sentence> = emptyList(),
        val openItems: List<Sentence> = emptyList(),
        /** 안건 요약. 회의 뒤 안건 확정이 쓴 노트에서 ai 가 보냈을 때만 있습니다. */
        val summary: String? = null,
    ) {
        /** 기존 members는 그대로 두어 옛 소비자의 주 소속 선택을 보존합니다. */
        val memberships: List<Membership>
            get() = (members.map { Membership(it.itemId, false) } + alsoItemIds.map { Membership(it, true) })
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
