package com.heymoa.note.domain

data class Agenda(
    val id: String?,
    val noteId: String,
    val title: String,
    val completed: Boolean,
    val proposalIds: List<String>,
    val description: List<Sentence> = emptyList(),
    val conclusions: List<Sentence> = emptyList(),
    val openItems: List<Sentence> = emptyList(),
    val origin: Origin? = null,
    val summary: String? = null,
) {
    companion object {
        const val MAX_CONTENT_LENGTH = 1_000
    }

    data class Sentence(val text: String, val proposalIds: List<String>)

    data class Origin(val requestId: String, val ref: String)

    fun without(excluded: Set<String>): Agenda {
        fun List<Sentence>.trim() = map { it.copy(proposalIds = it.proposalIds - excluded) }
        return copy(
            proposalIds = proposalIds - excluded,
            description = description.trim(),
            conclusions = conclusions.trim(),
            openItems = openItems.trim(),
        )
    }
}
