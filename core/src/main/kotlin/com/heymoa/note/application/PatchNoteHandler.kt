package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteResult
import com.heymoa.note.application.dto.PatchNoteCommand
import com.heymoa.note.domain.Note
import com.heymoa.shared.application.Patched
import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.domain.ProjectView
import com.heymoa.shared.domain.UserEventHint
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

/** 노트 수정의 공유 자리입니다. 사람의 수정([UpdateNoteService])과 에이전트의 수정([invoke])이 같은 잠금과 저장을 지납니다. */
@Component
class PatchNoteHandler(
    private val noteAccessHandler: NoteAccessHandler,
    private val meetingStarterHandler: MeetingStarterHandler,
    private val noteParticipantHandler: NoteParticipantHandler,
    private val noteQueryDao: NoteQueryDao,
    private val noteRepository: NoteRepository,
    private val hints: UserEventHints,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 노트를 잠근 채 지금 제목을 카드에 보인 제목과 비교하고 바꿉니다. 그사이 사람이 바꿨으면 `title` 이 `overwritten` 에 실립니다. */
    @Transactional
    operator fun invoke(command: PatchNoteCommand): Patched<NoteResult> {
        val locked = noteAccessHandler.requireNoteWithProjectForUpdate(command.userId, command.noteId)
        val overwritten = listOfNotNull(command.title.overwritten(locked.note.title))
        return Patched(rename(command.userId, locked, command.title.value), overwritten)
    }

    /** 잠근 노트의 제목을 바꾸고 저장합니다. */
    fun rename(userId: String, locked: NoteAccessHandler.NoteWithProject, title: String): NoteResult {
        val (note, project) = locked
        note.updateTitle(title)
        // 노트 모델은 변경 감지로 저장되지 않는다
        val result = saveAndResult(noteRepository.save(note), project)
        hints.publishAfterCommit(UserEventHint.NotesChanged(project.workspaceId, project.id))
        log.info("노트 수정 완료: userId={}, noteId={}", userId, result.noteId)
        return result
    }

    /** 저장한 노트로 응답 값을 조립한다. 제목·맥락 수정이 함께 쓴다. */
    fun saveAndResult(saved: Note, project: ProjectView): NoteResult {
        val noteId = requireNotNull(saved.id)
        return NoteResult.from(
            saved,
            project,
            meetingStarterHandler.resolve(saved, project.workspaceId),
            noteQueryDao.findTimingSnapshotByNoteId(noteId),
            noteParticipantHandler.resolve(noteId),
        )
    }
}
