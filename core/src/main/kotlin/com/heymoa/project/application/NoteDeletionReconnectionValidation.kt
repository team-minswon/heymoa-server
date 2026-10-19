package com.heymoa.project.application

import com.heymoa.project.application.dto.NoteDeletionReconnectionInput
import com.heymoa.project.application.dto.NoteDeletionReconnectionResult
import com.heymoa.shared.application.exception.AiResultInvalidException

object NoteDeletionReconnectionValidation {
    fun validate(input: NoteDeletionReconnectionInput, result: NoteDeletionReconnectionResult) {
        fun requireValid(condition: Boolean) {
            if (!condition) throw AiResultInvalidException(input.requestId, fields = listOf("groups"))
        }
        requireValid(result.requestId == input.requestId && result.inputVersion == input.inputVersion)
        if (result.status == NoteDeletionReconnectionResult.Status.FAILED) {
            requireValid(result.groups.isEmpty() && !result.errorCode.isNullOrBlank())
            return
        }
        requireValid(result.errorCode == null)
        requireValid(result.groups.map { it.groupId }.toSet() == input.groups.map { it.groupId }.toSet())
        requireValid(result.groups.size == input.groups.size)
        val meetings = input.meetings.associateBy { it.noteId }
        result.groups.forEach { answer ->
            val group = input.groups.single { it.groupId == answer.groupId }
            fun covers(
                scopes: List<NoteDeletionReconnectionInput.Scope>,
                noteId: String,
                id: String,
                agenda: Boolean,
            ): Boolean = scopes.any { scope ->
                if (scope.noteId != noteId) {
                    false
                } else if (agenda) {
                    id in scope.agendaIds
                } else {
                    id in scope.proposalIds || meetings[noteId]?.agendas.orEmpty()
                        .any { it.agendaId in scope.agendaIds && id in it.proposalIds }
                }
            }
            fun earlier(source: String, target: String): Boolean {
                val from = meetings[source] ?: return false
                val to = meetings[target] ?: return false
                return to.startedAt.isBefore(from.startedAt)
            }
            val links = answer.meetingLinks + answer.conflicts
            requireValid(links.distinctBy { Triple(it.source, it.target, it.kind) }.size == links.size)
            links.forEach { link ->
                val from = meetings[link.source.noteId]?.proposals
                    ?.singleOrNull { it.proposalId == link.source.proposalId && it.revision == link.source.revision }
                val to = meetings[link.target.noteId]?.proposals
                    ?.singleOrNull { it.proposalId == link.target.proposalId && it.revision == link.target.revision }
                requireValid(
                    from != null && to != null && earlier(link.source.noteId, link.target.noteId) &&
                        covers(group.successors, link.source.noteId, link.source.proposalId, false) &&
                        covers(group.predecessors, link.target.noteId, link.target.proposalId, false) &&
                        link.kind.isNotBlank() && link.reason.isNotBlank() &&
                        link.evidenceSequences.isNotEmpty() &&
                        from.evidence.map { it.sequence }.containsAll(link.evidenceSequences),
                )
            }
            requireValid(answer.agendaLinks.distinct().size == answer.agendaLinks.size)
            answer.agendaLinks.forEach { link ->
                requireValid(
                    earlier(link.source.noteId, link.target.noteId) &&
                        covers(group.successors, link.source.noteId, link.source.agendaId, true) &&
                        covers(group.predecessors, link.target.noteId, link.target.agendaId, true),
                )
            }
        }
    }
}
