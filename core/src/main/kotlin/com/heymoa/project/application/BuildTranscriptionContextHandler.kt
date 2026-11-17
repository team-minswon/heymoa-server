package com.heymoa.project.application

import com.heymoa.note.application.AgendaRepository
import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.note.application.NoteRepository
import com.heymoa.transcription.application.TranscriptionContextPort
import com.heymoa.transcription.application.dto.TranscriptionContext
import com.heymoa.workspace.application.WorkspaceGuestRepository
import com.heymoa.workspace.application.WorkspaceMemberNameHandler
import com.heymoa.workspace.application.WorkspaceTermRepository
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

/**
 * 전체 길이 상한은 `SonioxRealtimeMessageCodec` 가 뒤에서부터 자르므로 `terms` 는 참석자 이름을 용어 사전보다 앞에 싣습니다.
 * `general` 은 짧아야 크게 반영되므로 안건은 앞의 [MAX_AGENDAS] 개, 하나는 [MAX_AGENDA_CHARS] 자까지만 싣습니다.
 */
@Component
class BuildTranscriptionContextHandler(
    private val noteRepository: NoteRepository,
    private val projectRepository: ProjectRepository,
    private val participantRepository: NoteParticipantRepository,
    private val memberNames: WorkspaceMemberNameHandler,
    private val guestRepository: WorkspaceGuestRepository,
    private val agendaRepository: AgendaRepository,
    private val workspaceTermRepository: WorkspaceTermRepository,
) : TranscriptionContextPort {
    @Transactional(readOnly = true)
    override fun contextOf(noteId: String): TranscriptionContext {
        val note = noteRepository.findById(noteId) ?: return TranscriptionContext.EMPTY
        val project = projectRepository.findById(note.projectId)

        val participants = participantRepository.findAllByNoteId(noteId)
        val userIds = participants.mapNotNull { it.userId }
        val userNames = project?.let { memberNames.namesOf(it.workspaceId, userIds).values.toList() }.orEmpty()
        val guestNames = guestRepository.findAllByIdIn(participants.mapNotNull { it.guestId }).map { it.displayName }
        val names = (userNames + guestNames).distinct()

        val agendas = agendaRepository.findAllByNoteId(noteId)
            .take(MAX_AGENDAS)
            .map { it.title.trim().take(MAX_AGENDA_CHARS) }

        val general = buildList {
            project?.name?.let { add("project" to it) }
            add("meeting_title" to note.title)
            note.contextTopic?.let { add("topic" to it) }
            if (names.isNotEmpty()) add("participants" to names.joinToString(", "))
            if (agendas.isNotEmpty()) add("agenda" to agendas.joinToString("; "))
        }.filter { it.second.isNotBlank() }

        val workspaceTerms = project?.let { workspaceTermRepository.findAllByWorkspaceId(it.workspaceId) }
            .orEmpty().map { it.term }

        return TranscriptionContext(
            general = general,
            terms = names + workspaceTerms,
            text = note.contextBackground,
        ).deduped()
    }

    private companion object {
        const val MAX_AGENDAS = 8
        const val MAX_AGENDA_CHARS = 60
    }
}
