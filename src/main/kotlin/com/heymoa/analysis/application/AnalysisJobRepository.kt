package com.heymoa.analysis.application

import com.heymoa.analysis.domain.AnalysisJob

interface AnalysisJobRepository {
    fun save(job: AnalysisJob): AnalysisJob

    fun findById(id: String): AnalysisJob?

    fun findByIdForUpdate(id: String): AnalysisJob?

    fun existsActiveByNoteId(noteId: String): Boolean
}
