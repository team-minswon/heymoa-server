package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisSource
import com.heymoa.note.application.NoteAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

@Service
class ReadMeetingAnalysisSourceService(
    private val access: NoteAccessHandler,
    private val sourceDao: MeetingAnalysisSourceQueryDao,
) {
    @Transactional(
        readOnly = true,
        isolation = Isolation.REPEATABLE_READ,
        propagation = Propagation.REQUIRES_NEW,
    )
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
