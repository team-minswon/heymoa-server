package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.AssigneeType
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.note.application.NoteRepository
import com.heymoa.shared.application.ProjectReader
import com.heymoa.user.application.UserRepository
import com.heymoa.workspace.application.WorkspaceGuestRepository
import com.heymoa.workspace.application.WorkspaceMemberNameHandler
import com.heymoa.workspace.application.WorkspaceMemberRepository
import org.springframework.stereotype.Component

@Component
class AssigneeHandler(
    private val speakers: SpeakerAssigneeQueryDao,
    private val participants: NoteParticipantRepository,
    private val users: UserRepository,
    private val guests: WorkspaceGuestRepository,
    private val members: WorkspaceMemberRepository,
    private val notes: NoteAccessHandler,
    private val noteRepository: NoteRepository,
    private val projects: ProjectReader,
    private val memberNames: WorkspaceMemberNameHandler,
) {
    fun resolve(assignees: Collection<Assignee>, workspaceId: String?): Map<Assignee, ResolvedAssignee> {
        val distinct = assignees.toSet()
        val labelAssignees = distinct.filterNot { it.person }
        val effective = speakers.effectiveParticipants(labelAssignees.map { it.id to requireNotNull(it.label) })
        val ownerIds = effective.values.flatten().filterNotNull().toSet()
        val owners = if (ownerIds.isEmpty()) emptyMap() else participants.findAllByIdIn(ownerIds).associateBy { it.id }
        val labelPeople = labelAssignees.associateWith { assignee ->
            val owner = effective[assignee.id to requireNotNull(assignee.label)]?.singleOrNull()?.let { owners[it] }
            owner?.let { it.userId?.let(Assignee::user) ?: it.guestId?.let(Assignee::guest) }
        }
        val faces = faces(distinct.filter { it.person } + labelPeople.values.filterNotNull(), workspaceId)
        return distinct.mapNotNull { assignee ->
            val resolved = if (assignee.person) {
                person(assignee, faces)
            } else {
                labelPeople[assignee]?.let { person(it, faces) }
                    ?: ResolvedAssignee.SpeakerLabel(assignee.id, requireNotNull(assignee.label))
            }
            resolved?.let { assignee to it }
        }.toMap()
    }

    fun shown(stored: Assignee?): Assignee? {
        if (stored == null || stored.person) return stored
        val person = resolve(listOf(stored), workspaceId = null)[stored] as? ResolvedAssignee.Person ?: return stored
        return Assignee(person.type, person.id)
    }

    fun resolveOnNote(noteId: String, assignees: Collection<Assignee>): Map<Assignee, ResolvedAssignee> {
        val workspaceId = noteRepository.findById(noteId)?.let { projects.findById(it.projectId) }?.workspaceId
        return resolve(assignees, workspaceId)
    }

    fun assignable(workspaceId: String, noteId: String?, assignee: Assignee): Boolean = when (assignee.type) {
        AssigneeType.USER -> members.findByWorkspaceIdAndUserId(workspaceId, assignee.id) != null

        AssigneeType.GUEST -> guests.findAllByWorkspaceIdAndIdIn(workspaceId, listOf(assignee.id)).isNotEmpty()

        AssigneeType.SPEAKER_LABEL ->
            noteId != null && assignee.id == noteId &&
                speakers.hasUtterance(noteId, requireNotNull(assignee.label))
    }

    fun assignableOnNote(userId: String, noteId: String, assignee: Assignee): Boolean {
        val workspaceId = notes.requireNoteWithProject(userId, noteId).project.workspaceId
        return assignable(workspaceId, noteId, assignee)
    }

    private fun person(assignee: Assignee, faces: Map<Assignee, Face>): ResolvedAssignee? =
        faces[assignee]?.let { ResolvedAssignee.Person(assignee.type, assignee.id, it.name, it.image) }

    private fun faces(people: Collection<Assignee>, workspaceId: String?): Map<Assignee, Face> {
        val userIds = people.filter { it.type == AssigneeType.USER }.map { it.id }.toSet()
        val guestIds = people.filter { it.type == AssigneeType.GUEST }.map { it.id }.toSet()
        val userFaces = if (userIds.isEmpty()) {
            emptyList()
        } else {
            val names = workspaceId?.let { memberNames.namesOf(it, userIds) }.orEmpty()
            users.findAllByIdIn(userIds).map {
                val id = requireNotNull(it.id)
                Assignee.user(id) to Face(names[id] ?: it.name, it.image)
            }
        }
        val guestFaces = if (guestIds.isEmpty()) {
            emptyList()
        } else {
            guests.findAllByIdIn(guestIds).map { Assignee.guest(requireNotNull(it.id)) to Face(it.displayName, null) }
        }
        return (userFaces + guestFaces).toMap()
    }

    private data class Face(val name: String, val image: String?)
}
