package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.analysis.domain.AnalysisJobStatus
import org.springframework.data.jpa.repository.JpaRepository

interface AnalysisJobJpaRepository : JpaRepository<AnalysisJob, String> {
    fun existsByNoteIdAndStatusIn(noteId: String, statuses: Collection<AnalysisJobStatus>): Boolean
}
