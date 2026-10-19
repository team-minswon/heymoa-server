package com.heymoa.analysis.infra.persistence

import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface MeetingAnalysisRequestJpaRepository : JpaRepository<MeetingAnalysisRequestEntity, String> {
    @Query(
        value = "SELECT * FROM meeting_analysis_requests WHERE note_id = :noteId AND kind = 'ANALYSIS' " +
            "ORDER BY created_at DESC, id DESC LIMIT 1",
        nativeQuery = true,
    )
    fun findFirstByNoteIdOrderByCreatedAtDescIdDesc(noteId: String): MeetingAnalysisRequestEntity?

    @Query(
        value = "SELECT r.* FROM meeting_analysis_requests r JOIN notes n ON n.id = r.note_id " +
            "WHERE n.project_id = :projectId AND r.kind = 'NOTE_DELETION_RECONNECTION' " +
            "ORDER BY r.created_at, r.id",
        nativeQuery = true,
    )
    fun findReconnections(projectId: String): List<MeetingAnalysisRequestEntity>

    /** 정렬은 [findFirstByNoteIdOrderByCreatedAtDescIdDesc] 와 같습니다. 영역 목록은 enum 이름을 쉼표로 이은 값입니다. */
    @Query(
        value = "SELECT * FROM meeting_analysis_requests WHERE note_id = :noteId AND kind = 'ANALYSIS' " +
            "AND :region = ANY(string_to_array(requested_regions, ',')) " +
            "ORDER BY created_at DESC, id DESC LIMIT 1",
        nativeQuery = true,
    )
    fun findLatestByNoteIdRequesting(noteId: String, region: String): MeetingAnalysisRequestEntity?

    /**
     * 노트마다 [region] 을 요청했고 callback 이 도착한 요청의 세 열을 최근 순으로 냅니다. 요청 본문(전사 전체)을 읽지 않으려고 엔티티가
     * 아니라 투영으로 받습니다. 재분석은 드물어 노트당 몇 행이고, 어느 것을 쓸지는 부르는 쪽이 영역 상태를 보고 고릅니다.
     */
    @Query(
        value = "SELECT note_id AS \"noteId\", id AS \"id\", callback_body AS \"callbackBody\" " +
            "FROM meeting_analysis_requests WHERE note_id IN (:noteIds) AND kind = 'ANALYSIS' " +
            "AND :region = ANY(string_to_array(requested_regions, ',')) AND callback_body IS NOT NULL " +
            "AND (:includeInvalidated OR invalidated_by_note_id IS NULL) " +
            "ORDER BY note_id, created_at DESC, id DESC",
        nativeQuery = true,
    )
    fun findCallbacksByNoteIdIn(
        noteIds: Collection<String>,
        region: String,
        includeInvalidated: Boolean = false,
    ): List<LatestCallbackRow>

    interface LatestCallbackRow {
        val noteId: String
        val id: String
        val callbackBody: String
    }

    /** SUMMARY 또는 옛 EVALUATION을 요청한 주 요청입니다. 정렬은 [findLatestByNoteIdRequesting]과 같습니다. */
    @Query(
        value = "SELECT * FROM meeting_analysis_requests WHERE note_id = :noteId AND kind = 'ANALYSIS' " +
            "AND ('SUMMARY' = ANY(string_to_array(requested_regions, ',')) " +
            "OR 'EVALUATION' = ANY(string_to_array(requested_regions, ','))) " +
            "ORDER BY created_at DESC, id DESC LIMIT 1",
        nativeQuery = true,
    )
    fun findLatestPrimaryByNoteId(noteId: String): MeetingAnalysisRequestEntity?

    @Query(
        "select count(r) from MeetingAnalysisRequestEntity r " +
            "where r.noteId = :noteId and r.kind = com.heymoa.analysis.domain.MeetingAnalysisRequestKind.ANALYSIS " +
            "and r.requestedRegionNames = :regions",
    )
    fun countByNoteIdAndRequestedRegionNames(noteId: String, regions: String): Int

    @Query("select r.id from MeetingAnalysisRequestEntity r where r.noteId = :noteId")
    fun findIdsByNoteId(noteId: String): List<String>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from MeetingAnalysisRequestEntity r where r.id = :id")
    fun findByIdForUpdate(id: String): MeetingAnalysisRequestEntity?

    @Query(
        "select r.id from MeetingAnalysisRequestEntity r " +
            "where r.kind = com.heymoa.analysis.domain.MeetingAnalysisRequestKind.ANALYSIS " +
            "and r.settledAt is null and r.rejectedAt is null " +
            "and r.expiredAt is null and r.createdAt < :deadline",
    )
    fun findExpiryCandidateIds(deadline: Instant): List<String>

    @Modifying(clearAutomatically = true)
    @Query(
        "update MeetingAnalysisRequestEntity r set r.expiredAt = :now where r.id = :id and r.expiredAt is null " +
            "and r.settledAt is null and r.rejectedAt is null",
    )
    fun markExpired(id: String, now: Instant): Int
}
