package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingAnalysisFlowStatus
import com.heymoa.note.application.NoteAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetMeetingAnalysisFlowService(
    private val access: NoteAccessHandler,
    private val flow: ReadMeetingAnalysisFlowHandler,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, noteId: String): MeetingAnalysisFlowStatus {
        access.requireNoteMember(userId, noteId)
        return flow(noteId)
    }
}
