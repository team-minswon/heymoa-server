package com.heymoa.analysis.application

import com.heymoa.analysis.domain.AnalysisJob
import java.time.Instant

interface AnalysisJobRepository {
    fun save(job: AnalysisJob): AnalysisJob

    fun findById(id: String): AnalysisJob?

    fun findByIdForUpdate(id: String): AnalysisJob?

    fun existsActiveByNoteId(noteId: String): Boolean

    /** PENDING/RUNNING 이면서 updatedAt이 threshold보다 오래된(정체된) 잡 id 목록. */
    fun findStaleJobIds(threshold: Instant): List<String>
}
