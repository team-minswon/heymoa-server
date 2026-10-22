package com.heymoa.note.application

import com.heymoa.note.application.dto.CreateNoteCommand
import com.heymoa.note.application.dto.NoteResult
import com.heymoa.note.application.dto.NoteTimingSnapshot
import com.heymoa.note.domain.Note
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.domain.UserEventHint
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CreateNoteService(
    private val noteAccessHandler: NoteAccessHandler,
    private val noteParticipantHandler: NoteParticipantHandler,
    private val noteRepository: NoteRepository,
    private val noteParticipantRepository: NoteParticipantRepository,
    private val hints: UserEventHints,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: CreateNoteCommand): NoteResult {
        val project = noteAccessHandler.requireProjectMemberForNoteCreation(command.userId, command.projectId)
        val note = noteRepository.save(Note.create(command.projectId, command.title))
        val noteId = requireNotNull(note.id) { "저장된 노트 ID가 없습니다." }
        // 만든 사람은 참여자다. 빈 목록으로 시작하면 매번 자기부터 체크해야 한다.
        noteParticipantRepository.saveAll(listOf(NoteParticipant.member(noteId, command.userId)))
        hints.publishAfterCommit(UserEventHint.NotesChanged(project.workspaceId, project.id))

        // 신규 노트는 회의 시작자가 없다(meetingStartedById == null) — 조회 없이 즉시 null로 채운다.
        val result = NoteResult.from(
            note,
            project,
            meetingStartedBy = null,
            timingSnapshot = NoteTimingSnapshot.EMPTY,
            participants = noteParticipantHandler.resolve(noteId),
        )
        log.info(
            "노트 생성 완료: userId={}, projectId={}, noteId={}",
            command.userId,
            command.projectId,
            result.noteId,
        )
        return result
    }
}
