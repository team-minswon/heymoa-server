package com.heymoa.note.domain

/**
 * 안건 목록을 통째로 다시 정하는 순수 함수입니다. 직전 목록과 쓰는 쪽이 보낸 안건으로 새 목록을 계산하고, 규칙을 어기면
 * 목록 대신 깨진 규칙을 돌려줍니다. 저장은 부르는 쪽이 노트 잠금 아래에서 합니다.
 */
object AgendaSettlement {
    /** 쓰는 쪽이 보낸 안건. 이어 쓰면 [agendaId], 분석이 새로 만들면 [ref](요청 안 임시 참조). 둘 다 없으면 새 안건입니다. */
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

    /** 누가 쓰나. 회의 중 확정 일꾼과 회의 뒤 분석 callback 둘이고, 분석만 요청 id 를 갖습니다. */
    sealed interface Writer {
        data object LiveSettle : Writer

        data class Analysis(val requestId: String) : Writer
    }

    /** 규칙 이름입니다. 로그와 예외에만 실리고 응답 계약에는 나가지 않습니다(어기면 모두 같은 400). 빈 제목은 요청 DTO 가 막습니다. */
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

    /**
     * 회의 중에는 이어 쓴 안건의 자리를 지키고 새 안건을 끝에 붙입니다. 회의 뒤 분석은 최종 섹션 순서를 따릅니다.
     * [noteProposals] 는 이 노트의 명제 id 입니다.
     * 분석은 회의 뒤 정본이라, 출발점을 읽은 뒤 회의 중 확정이 지운 안건을 가리켜도 거절하지 않고 새 안건으로 받습니다.
     */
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

    /** 이 안건이 잇는 직전 안건의 id. 같은 분석 요청이 같은 ref 를 다시 보내면 처음 만든 안건입니다. */
    private fun continued(current: List<Agenda>, draft: Draft, writer: Writer): String? = draft.agendaId
        ?: originOf(draft, writer)?.let { origin -> current.firstOrNull { it.origin == origin }?.id }

    private fun originOf(draft: Draft, writer: Writer): Agenda.Origin? =
        (writer as? Writer.Analysis)?.let { analysis -> draft.ref?.let { Agenda.Origin(analysis.requestId, it) } }

    private fun List<String>.hasDuplicate() = size != toSet().size
}
