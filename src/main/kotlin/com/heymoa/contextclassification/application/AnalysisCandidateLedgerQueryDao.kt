package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.AnalysisCandidateLedgerEntry

interface AnalysisCandidateLedgerQueryDao {
    fun findCurrentByNoteId(noteId: String): List<AnalysisCandidateLedgerEntry>
}
