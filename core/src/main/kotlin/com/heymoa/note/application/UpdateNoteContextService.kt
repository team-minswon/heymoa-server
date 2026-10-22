package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteResult
import com.heymoa.note.application.dto.UpdateNoteContextCommand
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.application.exception.MeetingAlreadyEndedException
import com.heymoa.shared.domain.UserEventHint
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 회의 맥락(주제·배경)을 통째로 바꾼다. 종료된 회의는 인식에 더 쓰일 일이 없어 거절한다. 회의 중에 바꾸면 이미 열린 연결의 맥락은
 * 그대로고 **다음 연결(재연결·재개)부터** 반영된다.
 */
@Service
class UpdateNoteContextService(
    private val noteAccessHandler: NoteAccessHandler,
    private val patchNoteHandler: PatchNoteHandler,
    private val noteRepository: NoteRepository,
    private val hints: UserEventHints,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: UpdateNoteContextCommand): NoteResult {
        val (note, project) = noteAccessHandler.requireNoteWithProjectForUpdate(command.userId, command.noteId)
        if (note.meetingStatus == MeetingStatus.ENDED) throw MeetingAlreadyEndedException()
        note.updateContext(command.topic, command.background)
        val result = patchNoteHandler.saveAndResult(noteRepository.save(note), project)
        hints.publishAfterCommit(UserEventHint.NotesChanged(project.workspaceId, project.id))
        log.info(
            "노트 맥락 수정 완료: userId={}, noteId={}, topicLength={}, backgroundLength={}",
            command.userId,
            command.noteId,
            note.contextTopic?.length ?: 0,
            note.contextBackground?.length ?: 0,
        )
        return result
    }
}
