package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.domain.MeetingAnalysisRequest
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query

interface MeetingAnalysisRequestJpaRepository : JpaRepository<MeetingAnalysisRequest, String> {
    fun findByRunId(runId: String): MeetingAnalysisRequest?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from MeetingAnalysisRequest r where r.id = :id")
    fun findByIdForUpdate(id: String): MeetingAnalysisRequest?
}
