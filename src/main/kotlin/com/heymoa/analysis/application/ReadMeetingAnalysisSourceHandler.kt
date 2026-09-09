package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisSource
import com.heymoa.note.application.NoteAccessHandler
import org.springframework.stereotype.Component

/** 호출자가 원본 전체를 읽는 REPEATABLE_READ 트랜잭션을 제공합니다. */
@Component
class ReadMeetingAnalysisSourceHandler(
    private val access: NoteAccessHandler,
    private val sourceDao: MeetingAnalysisSourceQueryDao,
) {
    operator fun invoke(userId: String, noteId: String): MeetingAnalysisSource {
        val note = access.requireNoteMember(userId, noteId)
        return MeetingAnalysisSource(
            noteId,
            note.projectId,
            note.meetingStatus,
            note.meetingEndedAt,
            sourceDao.findByNoteId(noteId),
        )
    }
}
