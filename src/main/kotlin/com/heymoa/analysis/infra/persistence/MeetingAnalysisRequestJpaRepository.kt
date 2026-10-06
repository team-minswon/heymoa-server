package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.domain.MeetingAnalysisRequest
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface MeetingAnalysisRequestJpaRepository : JpaRepository<MeetingAnalysisRequest, String> {
    @Query(
        value = "SELECT EXISTS(SELECT 1 FROM meeting_analysis_requests WHERE id = :id " +
            "AND CAST(callback_body AS jsonb) = CAST(:body AS jsonb))",
        nativeQuery = true,
    )
    fun matchesCallback(id: String, body: String): Boolean

    fun findFirstByNoteIdOrderByCreatedAtDescIdDesc(noteId: String): MeetingAnalysisRequest?

    /** 정렬은 [findFirstByNoteIdOrderByCreatedAtDescIdDesc] 와 같다. 영역 목록은 쉼표로 이은 enum 이름이다. */
    @Query(
        value = "SELECT * FROM meeting_analysis_requests WHERE note_id = :noteId " +
            "AND :region = ANY(string_to_array(requested_regions, ',')) " +
            "ORDER BY created_at DESC, id DESC LIMIT 1",
        nativeQuery = true,
    )
    fun findLatestByNoteIdRequesting(noteId: String, region: String): MeetingAnalysisRequest?

    @Query("select r.id from MeetingAnalysisRequest r where r.noteId = :noteId")
    fun findIdsByNoteId(noteId: String): List<String>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from MeetingAnalysisRequest r where r.id = :id")
    fun findByIdForUpdate(id: String): MeetingAnalysisRequest?

    @Query(
        "select r.id from MeetingAnalysisRequest r where r.callbackBody is null and r.rejectedAt is null " +
            "and r.expiredAt is null and r.createdAt < :deadline",
    )
    fun findExpiryCandidateIds(deadline: Instant): List<String>

    @Modifying(clearAutomatically = true)
    @Query(
        "update MeetingAnalysisRequest r set r.expiredAt = :now where r.id = :id and r.expiredAt is null " +
            "and r.callbackBody is null and r.rejectedAt is null",
    )
    fun markExpired(id: String, now: Instant): Int
}
