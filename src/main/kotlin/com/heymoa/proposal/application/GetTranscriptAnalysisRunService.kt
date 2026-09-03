package com.heymoa.proposal.application

import com.heymoa.proposal.application.dto.TranscriptAnalysisRunResult
import com.heymoa.proposal.application.exception.TranscriptAnalysisRunNotFoundException
import com.heymoa.proposal.application.exception.TranscriptAnalysisRunNoteMismatchException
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
        return runQueryDao.findResult(run)
    }
}
