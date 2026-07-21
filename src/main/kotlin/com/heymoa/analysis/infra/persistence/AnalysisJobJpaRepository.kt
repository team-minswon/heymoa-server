package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.analysis.domain.AnalysisJobStatus
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query

interface AnalysisJobJpaRepository : JpaRepository<AnalysisJob, String> {
    fun existsByNoteIdAndStatusIn(noteId: String, statuses: Collection<AnalysisJobStatus>): Boolean

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select j from AnalysisJob j where j.id = :id")
    fun findByIdForUpdate(id: String): AnalysisJob?

    fun findTopByNoteIdOrderByCreatedAtDescIdDesc(noteId: String): AnalysisJob?
}
