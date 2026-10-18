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

/** 할 일 담당을 조회 시점 모양으로 풀고, 사람이 고른 담당이 고를 수 있는 대상인지 본다. */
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
    /**
     * 담당마다 조회 시점의 모양입니다. 사람은 이름과 사진을 붙입니다. 회의 라벨은 그 노트에서 그 라벨의 발화마다 발화별 지정 → 라벨 지정 순으로
     * 참여자를 찾아, 모두 한 참여자면 그 계정·임시 참여자로, 아니면 노트·라벨 그대로 내립니다. 지워진 사람은 결과에서 빠집니다.
     *
     * 계정 이름은 [workspaceId] 에서 보이는 이름(표시 이름, 없으면 계정 이름)입니다(APP-1204). **이름을 내보내는 자리는
     * 반드시 넘깁니다.** null 은 누가 담당인지(종류·id)만 보는 자리 — 이름을 버리는 비교 — 에만 씁니다.
     */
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

    /**
     * 조회 응답에 실리는 모양의 담당입니다. 한 사람으로 풀린 회의 라벨은 그 사람이고, 나머지는 저장한 그대로입니다.
     * 에이전트가 승인 카드에 보인 담당(`before`)은 이 모양이라, 지금 담당과 비교할 때 씁니다.
     */
    fun shown(stored: Assignee?): Assignee? {
        if (stored == null || stored.person) return stored
        val person = resolve(listOf(stored), workspaceId = null)[stored] as? ResolvedAssignee.Person ?: return stored
        return Assignee(person.type, person.id)
    }

    /** [resolve] 를 노트가 속한 워크스페이스의 이름으로 합니다. 노트가 없으면 계정 이름입니다. */
    fun resolveOnNote(noteId: String, assignees: Collection<Assignee>): Map<Assignee, ResolvedAssignee> {
        val workspaceId = noteRepository.findById(noteId)?.let { projects.findById(it.projectId) }?.workspaceId
        return resolve(assignees, workspaceId)
    }

    /** 사람 담당이 그 워크스페이스의 멤버·임시 참여자인지, 회의 라벨이 그 노트에서 발화한 라벨인지 봅니다. */
    fun assignable(workspaceId: String, noteId: String?, assignee: Assignee): Boolean = when (assignee.type) {
        AssigneeType.USER -> members.findByWorkspaceIdAndUserId(workspaceId, assignee.id) != null

        AssigneeType.GUEST -> guests.findAllByWorkspaceIdAndIdIn(workspaceId, listOf(assignee.id)).isNotEmpty()

        AssigneeType.SPEAKER_LABEL ->
            noteId != null && assignee.id == noteId &&
                speakers.hasUtterance(noteId, requireNotNull(assignee.label))
    }

    /** 검토 항목의 담당. 노트가 속한 워크스페이스로 [assignable] 을 봅니다. */
    fun assignableOnNote(userId: String, noteId: String, assignee: Assignee): Boolean {
        val workspaceId = notes.requireNoteWithProject(userId, noteId).project.workspaceId
        return assignable(workspaceId, noteId, assignee)
    }

    private fun person(assignee: Assignee, faces: Map<Assignee, Face>): ResolvedAssignee? =
        faces[assignee]?.let { ResolvedAssignee.Person(assignee.type, assignee.id, it.name, it.image) }

    /**
     * 이름과 함께 사진도 담는다. `findAllByIdIn` 이 이미 [com.heymoa.user.domain.User] 를
     * 통째로 읽고 있어서 조회가 늘지 않는다 — 버리던 열을 안 버릴 뿐이다.
     *
     * 임시 참여자는 사진이 없다. `workspace_guests` 에 열이 없어서이지 계정이 사진을 안 올려서가 아니다.
     */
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
