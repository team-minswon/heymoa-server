package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteResult
import com.heymoa.note.domain.Note
import com.heymoa.shared.domain.ProjectView
import org.springframework.stereotype.Component

/**
 * 노트 상세를 조립합니다. 시작한 사람·녹음 시각·참여자·자동 종료를 모읍니다. 접근 확인은 하지 않습니다 — 화면은 노트 멤버인지,
 * 외부 에이전트는 위임 워크스페이스 안인지를 부르는 쪽이 먼저 봅니다.
 */
@Component
class NoteDetailHandler(
    private val meetingStarterHandler: MeetingStarterHandler,
    private val noteParticipantHandler: NoteParticipantHandler,
    private val noteQueryDao: NoteQueryDao,
    private val followups: PausedMeetingFollowupHandler,
) {
    fun read(note: Note, project: ProjectView): NoteResult {
        val noteId = requireNotNull(note.id) { "저장된 노트 ID가 없습니다." }
        return NoteResult.from(
            note,
            project,
            meetingStarterHandler.resolve(note, project.workspaceId),
            noteQueryDao.findTimingSnapshotByNoteId(noteId),
            noteParticipantHandler.resolve(noteId),
            // 후속 행 조회 하나가 는다(PRO-67 I19)
            followups.noteAutoEnd(note, project.workspaceId),
        )
    }
}
