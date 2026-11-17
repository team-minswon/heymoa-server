package com.heymoa.note.domain

object AgendaSettlement {
    data class Draft(
        val agendaId: String?,
        val ref: String?,
        val title: String,
        val completed: Boolean,
        val proposalIds: List<String>,
        val description: List<Agenda.Sentence> = emptyList(),
        val conclusions: List<Agenda.Sentence> = emptyList(),
        val openItems: List<Agenda.Sentence> = emptyList(),
        val summary: String? = null,
    ) {
        val sentences: List<Agenda.Sentence> get() = description + conclusions + openItems
    }

    sealed interface Writer {
        data object LiveSettle : Writer

        data class Analysis(val requestId: String) : Writer
    }

    enum class Rule {
        UNKNOWN_AGENDA,
        DUPLICATE_AGENDA,
        UNKNOWN_PROPOSAL,
        PROPOSAL_IN_TWO_AGENDAS,
        SENTENCE_OUTSIDE_AGENDA,
    }

    sealed interface Result {
        data class Settled(val agendas: List<Agenda>) : Result

        data class Rejected(val rules: List<Rule>) : Result
    }

    fun settle(
        noteId: String,
        current: List<Agenda>,
        requested: List<Draft>,
        writer: Writer,
        noteProposals: Set<String>,
    ): Result {
        val drafts = if (writer is Writer.Analysis) {
            requested.map { draft ->
                draft.takeIf { current.any { it.id == draft.agendaId } }
                    ?: draft.copy(agendaId = null)
            }
        } else {
            requested
        }
        val continued = drafts.map { continued(current, it, writer) }
        val members = drafts.flatMap { it.proposalIds }
        val broken = listOf(
            Rule.UNKNOWN_AGENDA to
                drafts.any { draft -> draft.agendaId != null && current.none { it.id == draft.agendaId } },
            Rule.DUPLICATE_AGENDA to
                (continued.filterNotNull().hasDuplicate() || drafts.mapNotNull { it.ref }.hasDuplicate()),
            Rule.UNKNOWN_PROPOSAL to !noteProposals.containsAll(members),
            Rule.PROPOSAL_IN_TWO_AGENDAS to members.hasDuplicate(),
            Rule.SENTENCE_OUTSIDE_AGENDA to drafts.any { draft ->
                draft.sentences.any { !draft.proposalIds.containsAll(it.proposalIds) }
            },
        ).filter { it.second }.map { it.first }
        if (broken.isNotEmpty()) return Result.Rejected(broken)

        val previous = current.associateBy { it.id }
        val order = current.map { it.id }
        val agendas = drafts.zip(continued) { draft, id ->
            val before = id?.let(previous::get)
            Agenda(
                id = id,
                noteId = noteId,
                title = draft.title.trim(),
                completed = draft.completed,
                proposalIds = draft.proposalIds,
                description = draft.description,
                conclusions = draft.conclusions,
                openItems = draft.openItems,
                origin = originOf(draft, writer) ?: before?.origin,
                summary = draft.summary,
            )
        }
        val ordered = if (writer is Writer.Analysis) {
            agendas
        } else {
            agendas.sortedBy { agenda ->
                order.indexOf(agenda.id).takeIf { agenda.id != null && it >= 0 } ?: Int.MAX_VALUE
            }
        }
        return Result.Settled(ordered)
    }

    private fun continued(current: List<Agenda>, draft: Draft, writer: Writer): String? = draft.agendaId
        ?: originOf(draft, writer)?.let { origin -> current.firstOrNull { it.origin == origin }?.id }

    private fun originOf(draft: Draft, writer: Writer): Agenda.Origin? =
        (writer as? Writer.Analysis)?.let { analysis -> draft.ref?.let { Agenda.Origin(analysis.requestId, it) } }

    private fun List<String>.hasDuplicate() = size != toSet().size
}
