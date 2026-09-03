package com.heymoa.analysis.application

import com.heymoa.proposal.application.AnalysisCandidateLedgerQueryDao
import com.heymoa.proposal.application.dto.AnalysisCandidateLedger
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

@Component
class GetOrCaptureAnalysisCandidateLedgerHandler(
    private val repository: AnalysisCandidateLedgerSnapshotRepository,
    private val queryDao: AnalysisCandidateLedgerQueryDao,
    private val snapshotFactory: AnalysisCandidateLedgerSnapshotFactory,
) {
    @Transactional
    operator fun invoke(analysisId: String, noteId: String): AnalysisCandidateLedger {
        repository.findByAnalysisId(analysisId)?.let { return it }
        val captured = snapshotFactory(noteId, queryDao.findCurrentByNoteId(noteId))
        return repository.saveFirstAndGet(analysisId, captured)
    }
}
