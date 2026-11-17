package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.AnalysisResultView
import com.heymoa.analysis.application.exception.AnalysisJobNotFoundException
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.note.application.NoteAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetLatestAnalysisService(
    private val noteAccessHandler: NoteAccessHandler,
    private val analysisJobQueryDao: AnalysisJobQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, noteId: String): AnalysisResultView {
        noteAccessHandler.requireNoteMember(userId, noteId)
        val latest = analysisJobQueryDao.findLatestResultByNoteId(noteId) ?: throw AnalysisJobNotFoundException()
        if (latest.status == AnalysisJobStatus.SUCCEEDED) return latest
        val shown = analysisJobQueryDao.findLatestSucceededResultByNoteId(noteId) ?: return latest
        if (shown.analysisId == latest.analysisId) return shown
        return shown.copy(
            retry = AnalysisResultView.Retry(
                analysisId = latest.analysisId,
                status = latest.status,
                errorCode = latest.errorCode,
                errorMessage = latest.errorMessage,
            ),
        )
    }
}
