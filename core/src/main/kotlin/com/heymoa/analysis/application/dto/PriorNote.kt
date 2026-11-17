package com.heymoa.analysis.application.dto

import com.heymoa.note.domain.Agenda
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.domain.ProposalStatus
import java.time.Instant

data class PriorNote(
    val noteId: String,
    val startedAt: Instant,
    val agendas: List<Agenda>,
    val proposals: List<Proposal>,
    val speakers: List<Speaker>,
    val previousAgendas: Map<String, AgendaReference> = emptyMap(),
) {
    data class Proposal(
        val proposalId: String,
        val revision: Long,
        val kind: ProposalKind,
        val content: String,
        val status: ProposalStatus,
        val evidence: List<Evidence>,
        val taskStatus: KnowledgeTaskStatus? = null,
    )

    data class Evidence(val sequence: Long, val speakerId: String?, val text: String)

    data class Speaker(val id: String, val name: String?)

    data class AgendaReference(val noteId: String, val agendaId: String)
}
