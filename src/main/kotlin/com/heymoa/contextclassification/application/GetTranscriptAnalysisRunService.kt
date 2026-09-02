package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.TranscriptAnalysisRunResult
import com.heymoa.contextclassification.application.exception.ContextApplyInvalidException
import com.heymoa.contextclassification.application.exception.TranscriptAnalysisRunNotFoundException
import com.heymoa.contextclassification.application.exception.TranscriptAnalysisRunNoteMismatchException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetTranscriptAnalysisRunService(
    private val runRepository: TranscriptAnalysisRunRepository,
    private val runQueryDao: TranscriptAnalysisRunQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(noteId: String, runId: String): TranscriptAnalysisRunResult {
        val run = runRepository.findById(runId) ?: throw TranscriptAnalysisRunNotFoundException()
        if (run.noteId != noteId) throw TranscriptAnalysisRunNoteMismatchException()
        run.rejectionReason?.let { throw ContextApplyInvalidException(it) }
        return runQueryDao.findResult(run)
    }
}
