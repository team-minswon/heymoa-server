package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.AnalysisResultView
import com.heymoa.analysis.application.exception.AnalysisJobNotFoundException
import com.heymoa.note.application.NoteAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetLatestAnalysisService(
    private val noteAccessHandler: NoteAccessHandler,
    private val analysisJobRepository: AnalysisJobRepository,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, noteId: String): AnalysisResultView {
        noteAccessHandler.requireNoteMember(userId, noteId)
        val job = analysisJobRepository.findLatestByNoteId(noteId) ?: throw AnalysisJobNotFoundException()
        return AnalysisResultView.from(job)
    }
}
