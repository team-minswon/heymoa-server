package com.heymoa.project.application.dto

import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.domain.ProposalStatus
import java.time.Instant

data class NoteDeletionReconnectionInput(
    val requestId: String,
    val projectId: String,
    val inputVersion: String,
    val groups: List<Group>,
    val meetings: List<Meeting>,
) {
    data class Group(val groupId: String, val predecessors: List<Scope>, val successors: List<Scope>)
    data class Scope(val noteId: String, val proposalIds: List<String>, val agendaIds: List<String>)
    data class Meeting(
        val noteId: String,
        val startedAt: Instant,
        val originalRequestId: String?,
        val proposals: List<Proposition>,
        val agendas: List<Agenda>,
    )
    data class Proposition(
        val proposalId: String,
        val revision: Long,
        val kind: ProposalKind,
        val content: String,
        val status: ProposalStatus,
        val evidence: List<Evidence>,
    )
    data class Evidence(val sequence: Long, val text: String)
    data class Agenda(val agendaId: String, val ordinal: Int, val title: String, val proposalIds: List<String>)
}

data class NoteDeletionReconnectionResult(
    val requestId: String,
    val inputVersion: String,
    val status: Status,
    val groups: List<Group>,
    val errorCode: String? = null,
) {
    enum class Status { SUCCEEDED, FAILED }
    data class Group(
        val groupId: String,
        val meetingLinks: List<Link>,
        val conflicts: List<Link>,
        val agendaLinks: List<AgendaLink>,
    )
    data class Reference(val noteId: String, val proposalId: String, val revision: Long)
    data class Link(
        val source: Reference,
        val target: Reference,
        val kind: String,
        val evidenceSequences: List<Long>,
        val reason: String,
    )
    data class AgendaReference(val noteId: String, val agendaId: String)
    data class AgendaLink(val source: AgendaReference, val target: AgendaReference)
}
