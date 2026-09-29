package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.domain.MeetingAnalysisRequest
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query

interface MeetingAnalysisRequestJpaRepository : JpaRepository<MeetingAnalysisRequest, String> {
    @Query(
        value = "SELECT EXISTS(SELECT 1 FROM meeting_analysis_requests WHERE id = :id " +
            "AND CAST(callback_body AS jsonb) = CAST(:body AS jsonb))",
        nativeQuery = true,
    )
    fun matchesCallback(id: String, body: String): Boolean

    fun findFirstByNoteIdOrderByCreatedAtDescIdDesc(noteId: String): MeetingAnalysisRequest?

    @Query("select r.id from MeetingAnalysisRequest r where r.noteId = :noteId")
    fun findIdsByNoteId(noteId: String): List<String>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from MeetingAnalysisRequest r where r.id = :id")
    fun findByIdForUpdate(id: String): MeetingAnalysisRequest?
}
