package com.heymoa.analysis.application.dto

data class MeetingAgendaSummaryResult(
    val headline: String?,
    val decisions: List<Sentence>,
    val sections: List<Section>,
    val asOfSequence: Long? = null,
    val abstract: String? = null,
    val agendaLinks: List<MeetingRelationsResult.AgendaLink>? = null,
) : MeetingAnalysisResult {
    val settled: Boolean get() = asOfSequence != null && sections.all { it.proposalIds != null }

    override val references: Set<MeetingAnalysisReference>
        get() = (decisions.flatMap { it.proposals } + sections.flatMap { it.references }).toSet()

    override val citations: Set<String>
        get() = emptySet()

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
