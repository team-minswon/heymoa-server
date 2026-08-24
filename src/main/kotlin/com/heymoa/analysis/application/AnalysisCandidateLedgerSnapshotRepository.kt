package com.heymoa.analysis.application

import com.heymoa.contextclassification.application.dto.AnalysisCandidateLedger

interface AnalysisCandidateLedgerSnapshotRepository {
    fun findByAnalysisId(analysisId: String): AnalysisCandidateLedger?

    fun saveFirstAndGet(analysisId: String, ledger: AnalysisCandidateLedger): AnalysisCandidateLedger
}
