package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.AssigneeType
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.user.application.UserRepository
import com.heymoa.workspace.application.WorkspaceGuestRepository
import com.heymoa.workspace.application.WorkspaceMemberRepository
import org.springframework.stereotype.Component

/** 할 일 담당을 조회 시점 모양으로 풀고, 사람이 고른 담당이 고를 수 있는 대상인지 본다. */
@Component
class AssigneeHandler(
    private val sources: MeetingAnalysisSourceQueryDao,
    private val participants: NoteParticipantRepository,
    private val users: UserRepository,
    private val guests: WorkspaceGuestRepository,
    private val members: WorkspaceMemberRepository,
    private val notes: NoteAccessHandler,
) {
    /**
     * 담당마다 조회 시점의 모양입니다. 사람은 이름을 붙입니다. 회의 라벨은 그 노트에서 그 라벨의 발화마다 발화별 지정 → 라벨 지정 순으로
     * 참여자를 찾아, 모두 한 참여자면 그 계정·임시 참여자로, 아니면 노트·라벨 그대로 내립니다. 지워진 사람은 결과에서 빠집니다.
     */
    fun resolve(assignees: Collection<Assignee>): Map<Assignee, ResolvedAssignee> {
        val distinct = assignees.toSet()
        val labelPeople = distinct.filterNot { it.person }.groupBy { it.id }.flatMap { (noteId, labels) ->
            // ponytail: 노트마다 분석 원본 전체(발화·원장·실행)를 읽는다. 담당이 노트 수십 개에 걸치면 느려진다 — 그때 라벨·지정만 읽는 질의로 바꾼다
            val contents = sources.findByNoteId(noteId)
            val byLabel = contents.labelAssignments.associate { it.label to it.participantId }
            val owners = participants.findAllByIdIn(
                contents.participants.map {
                    it.participantId
                },
            ).associateBy { it.id }
            labels.map { assignee ->
                val effective = contents.utterances.filter { it.speakerLabel == assignee.label }
                    .map { it.assignedParticipantId ?: byLabel[assignee.label] }
                    .distinct()
                val owner = effective.singleOrNull()?.let { owners[it] }
                assignee to owner?.let { it.userId?.let(Assignee::user) ?: it.guestId?.let(Assignee::guest) }
            }
        }.toMap()
        val names = names(distinct.filter { it.person } + labelPeople.values.filterNotNull())
        return distinct.mapNotNull { assignee ->
            val resolved = if (assignee.person) {
                person(assignee, names)
            } else {
                labelPeople[assignee]?.let { person(it, names) }
                    ?: ResolvedAssignee.SpeakerLabel(assignee.id, requireNotNull(assignee.label))
            }
            resolved?.let { assignee to it }
        }.toMap()
    }

    /** 사람 담당이 그 워크스페이스의 멤버·임시 참여자인지, 회의 라벨이 그 노트에서 발화한 라벨인지 봅니다. */
    fun assignable(workspaceId: String, noteId: String?, assignee: Assignee): Boolean = when (assignee.type) {
        AssigneeType.USER -> members.findByWorkspaceIdAndUserId(workspaceId, assignee.id) != null

        AssigneeType.GUEST -> guests.findAllByWorkspaceIdAndIdIn(workspaceId, listOf(assignee.id)).isNotEmpty()

        AssigneeType.SPEAKER_LABEL ->
            noteId != null && assignee.id == noteId &&
                sources.findByNoteId(noteId).utterances.any { it.speakerLabel == assignee.label }
    }

    /** 검토 항목의 담당. 노트가 속한 워크스페이스로 [assignable] 을 봅니다. */
    fun assignableOnNote(userId: String, noteId: String, assignee: Assignee): Boolean {
        val projectId = notes.requireNoteMember(userId, noteId).projectId
        return assignable(notes.requireProjectMember(userId, projectId).workspaceId, noteId, assignee)
    }

    private fun person(assignee: Assignee, names: Map<Assignee, String>): ResolvedAssignee? =
        names[assignee]?.let { ResolvedAssignee.Person(assignee.type, assignee.id, it) }

    private fun names(people: Collection<Assignee>): Map<Assignee, String> {
        val userIds = people.filter { it.type == AssigneeType.USER }.map { it.id }.toSet()
        val guestIds = people.filter { it.type == AssigneeType.GUEST }.map { it.id }.toSet()
        val userNames = if (userIds.isEmpty()) {
            emptyList()
        } else {
            users.findAllByIdIn(userIds).map { Assignee.user(requireNotNull(it.id)) to it.name }
        }
        val guestNames = if (guestIds.isEmpty()) {
            emptyList()
        } else {
            guests.findAllByIdIn(guestIds).map { Assignee.guest(requireNotNull(it.id)) to it.displayName }
        }
        return (userNames + guestNames).toMap()
    }
}
