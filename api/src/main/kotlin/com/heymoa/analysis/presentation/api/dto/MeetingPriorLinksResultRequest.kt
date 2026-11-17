package com.heymoa.analysis.presentation.api.dto

import com.heymoa.analysis.application.dto.MeetingAnalysisReference
import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.shared.domain.KnowledgeReference
import jakarta.validation.Valid

data class MeetingPriorLinksResultRequest(
    val projectRelations: List<@Valid MeetingRelationsResultRequest.ProjectRelation>,
    val taskChanges: List<@Valid MeetingRelationsResultRequest.TaskChange>,
    val meetingLinks: List<@Valid MeetingLink> = emptyList(),
    val agendaLinks: List<@Valid AgendaLink> = emptyList(),
    val conflicts: List<@Valid MeetingLink> = emptyList(),
) {
    fun toResult() = MeetingRelationsResult(
        contexts = emptyList(),
        relations = emptyList(),
        projectRelations = projectRelations.map { it.toProjectRelation() },
        taskChanges = taskChanges.map { it.toTaskChange() },
        meetingLinks = meetingLinks.map { it.toLink() },
        agendaLinks = agendaLinks.map { it.toLink() },
        conflicts = conflicts.map { it.toLink() },
    )

    data class MeetingLink(
        @field:Valid val source: MeetingAnalysisReferenceRequest,
        @field:Valid val target: Target,
        val kind: String,
        val evidenceSequences: List<Long>,
        val reason: String,
    ) {
        data class Target(
            val noteId: String? = null,
            val proposalId: String? = null,
            val revision: Long,
            val type: String? = null,
            val itemId: String? = null,
        )

        fun toLink() = MeetingRelationsResult.MeetingLink(
            source.toReference(),
            target.noteId?.takeIf { target.type == null && target.itemId == null },
            target.proposalId?.takeIf { target.type == null && target.itemId == null }
                ?.let { MeetingAnalysisReference(it, target.revision) },
            kind,
            evidenceSequences,
            reason,
            target.itemId?.takeIf {
                target.revision > 0 && target.type == "APPROVED" && target.noteId == null &&
                    target.proposalId == null
            }
                ?.let { KnowledgeReference(it, target.revision) },
        )
    }

    data class AgendaLink(val source: Source, val target: Target) {
        data class Source(val agendaId: String? = null, val ref: String? = null)

        data class Target(val noteId: String, val agendaId: String? = null, val ref: String? = null)

        fun toLink() =
            MeetingRelationsResult.AgendaLink(source.agendaId, source.ref, target.noteId, target.agendaId, target.ref)
    }
}
