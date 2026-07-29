package com.heymoa.note.application

import com.heymoa.note.application.dto.CreateNoteCommand
import com.heymoa.note.application.dto.NoteResult
import com.heymoa.note.application.dto.NoteTimingSnapshot
import com.heymoa.note.domain.Note
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CreateNoteService(private val noteAccessHandler: NoteAccessHandler, private val noteRepository: NoteRepository) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: CreateNoteCommand): NoteResult {
        noteAccessHandler.requireProjectMember(command.userId, command.projectId)
        // 신규 노트는 회의 시작자가 없다(meetingStartedById == null) — 조회 없이 즉시 null로 채운다.
        val result = NoteResult.from(
            noteRepository.save(Note.create(command.projectId, command.title)),
            meetingStartedBy = null,
            timingSnapshot = NoteTimingSnapshot.EMPTY,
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
