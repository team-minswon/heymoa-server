package com.heymoa.project.application

import com.heymoa.note.application.NoteAgendaRepository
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
 * 연결을 열 때 노트가 이미 아는 것으로 받아쓰기 맥락을 만든다. 사용자가 따로 적지 않아도 프로젝트 이름·회의 제목·참석자 이름·사전
 * 안건 제목이 들어간다. 참석자 이름은 `terms` 에도 넣어 표기를 맞춘다. 계정 참석자는 그 워크스페이스에서 보이는 이름이다(APP-1204).
 *
 * `terms` 는 참석자 이름 → 프로젝트 용어 사전 → 워크스페이스 용어 사전 순으로 싣는다. 같은 용어(대소문자 무시)는 앞의 것 하나만 남고,
 * 전체 길이 상한은 업체에 보내는 자리(`SonioxRealtimeMessageCodec`)가 전역 힌트와 합쳐 적용한다([TranscriptionContext.capped]) — 뒤에서부터 잘리므로
 * 사전이 가득 차도 이름이 먼저 살아남는다.
 *
 * 사용자가 회의 정보 탭에 적은 주제는 `general` 의 `topic`, 배경은 `text` 로 싣는다(회의 중에 바꾸면 다음 연결부터 반영된다).
 *
 * 값이 없는 항목은 키째 뺀다. 안건은 앞의 [MAX_AGENDAS] 개만, 하나는 [MAX_AGENDA_CHARS] 자까지 — `general` 은 짧아야 크게 반영된다.
 */
@Component
class BuildTranscriptionContextHandler(
    private val noteRepository: NoteRepository,
    private val projectRepository: ProjectRepository,
    private val participantRepository: NoteParticipantRepository,
    private val memberNames: WorkspaceMemberNameHandler,
    private val guestRepository: WorkspaceGuestRepository,
    private val agendaRepository: NoteAgendaRepository,
    private val projectTermRepository: ProjectTermRepository,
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
            .map { it.content.trim().take(MAX_AGENDA_CHARS) }

        val general = buildList {
            project?.name?.let { add("project" to it) }
            add("meeting_title" to note.title)
            note.contextTopic?.let { add("topic" to it) }
            if (names.isNotEmpty()) add("participants" to names.joinToString(", "))
            if (agendas.isNotEmpty()) add("agenda" to agendas.joinToString("; "))
        }.filter { it.second.isNotBlank() }

        val projectTerms = projectTermRepository.findAllByProjectId(note.projectId).map { it.term }
        val workspaceTerms = project?.let { workspaceTermRepository.findAllByWorkspaceId(it.workspaceId) }
            .orEmpty().map { it.term }

        return TranscriptionContext(
            general = general,
            terms = names + projectTerms + workspaceTerms,
            text = note.contextBackground,
        ).deduped()
    }

    private companion object {
        const val MAX_AGENDAS = 8
        const val MAX_AGENDA_CHARS = 60
    }
}
