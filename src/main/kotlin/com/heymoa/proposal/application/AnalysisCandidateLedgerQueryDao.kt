package com.heymoa.proposal.application

import com.heymoa.proposal.application.dto.AnalysisCandidateLedgerEntry

interface AnalysisCandidateLedgerQueryDao {
    fun findCurrentByNoteId(noteId: String): List<AnalysisCandidateLedgerEntry>
}
