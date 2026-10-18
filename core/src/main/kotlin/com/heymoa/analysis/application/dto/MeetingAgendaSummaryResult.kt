package com.heymoa.analysis.application.dto

/**
 * 판 2 SUMMARY 입니다. 안건마다 섹션이 있고 문장은 명제를 가리킵니다. 관계와 인용 발화는 싣지 않습니다.
 *
 * 섹션은 두 모양입니다. 옛 모양은 순서 번호·AGENDA 명제·소속 참조를 싣고, 새 모양(APP-1054)은 회의 뒤 안건 확정 결과라
 * agendaId 나 ref·완료·소속 명제 id 를 싣습니다. 새 모양이면 [asOfSequence] 가 있고 노트의 안건 목록을 통째로 바꿉니다.
 */
data class MeetingAgendaSummaryResult(
    val headline: String?,
    val decisions: List<Sentence>,
    val sections: List<Section>,
    val asOfSequence: Long? = null,
    val abstract: String? = null,
    val agendaLinks: List<MeetingRelationsResult.AgendaLink>? = null,
) : MeetingAnalysisResult {
    /** 회의 뒤 안건 확정 결과인가. 섹션이 모두 소속 명제 id 를 실었으면 그렇습니다. */
    val settled: Boolean get() = asOfSequence != null && sections.all { it.proposalIds != null }

    override val references: Set<MeetingAnalysisReference>
        get() = (decisions.flatMap { it.proposals } + sections.flatMap { it.references }).toSet()

    override val citations: Set<String>
        get() = emptySet()

    /** 옛 모양은 [ordinal]·[agenda]·[members], 새 모양은 [agendaId]|[ref]·[completed]·[proposalIds] 를 씁니다. */
    data class Section(
        val ordinal: Int?,
        val title: String,
        val agenda: MeetingAnalysisReference?,
        val members: List<MeetingAnalysisReference>,
        val description: List<Sentence>,
        val conclusions: List<Sentence>,
        val openItems: List<Sentence>,
        val agendaId: String? = null,
        val ref: String? = null,
        val completed: Boolean = false,
        val proposalIds: List<String>? = null,
        val summary: String? = null,
    ) {
        val references: List<MeetingAnalysisReference>
            get() = listOfNotNull(agenda) + members + (description + conclusions + openItems).flatMap { it.proposals }
    }

    data class Sentence(val text: String, val proposals: List<MeetingAnalysisReference>)
}
