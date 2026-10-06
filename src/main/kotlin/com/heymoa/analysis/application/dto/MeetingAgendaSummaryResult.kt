package com.heymoa.analysis.application.dto

/** 판 2 SUMMARY 입니다. 안건마다 섹션이 있고 문장은 명제를 가리킵니다. 관계와 인용 발화는 싣지 않습니다. */
data class MeetingAgendaSummaryResult(
    val headline: String?,
    val decisions: List<Sentence>,
    val sections: List<Section>,
) : MeetingAnalysisResult {
    override val references: Set<MeetingAnalysisReference>
        get() = (decisions.flatMap { it.proposals } + sections.flatMap { it.references }).toSet()

    override val citations: Set<String>
        get() = emptySet()

    data class Section(
        val ordinal: Int,
        val title: String,
        val agenda: MeetingAnalysisReference?,
        val members: List<MeetingAnalysisReference>,
        val description: List<Sentence>,
        val conclusions: List<Sentence>,
        val openItems: List<Sentence>,
    ) {
        val references: List<MeetingAnalysisReference>
            get() = listOfNotNull(agenda) + members + (description + conclusions + openItems).flatMap { it.proposals }
    }

    data class Sentence(val text: String, val proposals: List<MeetingAnalysisReference>)
}
