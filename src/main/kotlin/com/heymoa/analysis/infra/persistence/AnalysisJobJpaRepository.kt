package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.analysis.domain.AnalysisJobStatus
import jakarta.persistence.LockModeType
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface AnalysisJobJpaRepository : JpaRepository<AnalysisJob, String> {
    fun existsByNoteIdAndStatusIn(noteId: String, statuses: Collection<AnalysisJobStatus>): Boolean

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select j from AnalysisJob j where j.id = :id")
    fun findByIdForUpdate(id: String): AnalysisJob?

    @Query(
        "select j.id from AnalysisJob j where j.status in :statuses and j.updatedAt < :threshold order by j.updatedAt asc",
    )
    fun findStaleJobIds(statuses: Collection<AnalysisJobStatus>, threshold: Instant, pageable: Pageable): List<String>
}
