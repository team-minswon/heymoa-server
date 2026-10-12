package com.heymoa.analysis.infra.persistence

import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface MeetingAnalysisRequestJpaRepository : JpaRepository<MeetingAnalysisRequestEntity, String> {
    fun findFirstByNoteIdOrderByCreatedAtDescIdDesc(noteId: String): MeetingAnalysisRequestEntity?

    /** 정렬은 [findFirstByNoteIdOrderByCreatedAtDescIdDesc] 와 같습니다. 영역 목록은 enum 이름을 쉼표로 이은 값입니다. */
    @Query(
        value = "SELECT * FROM meeting_analysis_requests WHERE note_id = :noteId " +
            "AND :region = ANY(string_to_array(requested_regions, ',')) " +
            "ORDER BY created_at DESC, id DESC LIMIT 1",
        nativeQuery = true,
    )
    fun findLatestByNoteIdRequesting(noteId: String, region: String): MeetingAnalysisRequestEntity?

    /** [findLatestByNoteIdRequesting] 를 노트 여럿에 한 번에. 노트마다 한 행입니다. */
    @Query(
        value = "SELECT DISTINCT ON (note_id) * FROM meeting_analysis_requests WHERE note_id IN (:noteIds) " +
            "AND :region = ANY(string_to_array(requested_regions, ',')) " +
            "ORDER BY note_id, created_at DESC, id DESC",
        nativeQuery = true,
    )
    fun findLatestByNoteIdInRequesting(noteIds: Collection<String>, region: String): List<MeetingAnalysisRequestEntity>

    /** [findLatestByNoteIdRequesting] 의 RELATIONS 에서 영역 칼럼이 [relationsOnly] 인 행을 뺀 것입니다. */
    @Query(
        value = "SELECT * FROM meeting_analysis_requests WHERE note_id = :noteId " +
            "AND 'RELATIONS' = ANY(string_to_array(requested_regions, ',')) AND requested_regions <> :relationsOnly " +
            "ORDER BY created_at DESC, id DESC LIMIT 1",
        nativeQuery = true,
    )
    fun findLatestPrimaryByNoteId(noteId: String, relationsOnly: String): MeetingAnalysisRequestEntity?

    @Query(
        "select count(r) from MeetingAnalysisRequestEntity r " +
            "where r.noteId = :noteId and r.requestedRegionNames = :regions",
    )
    fun countByNoteIdAndRequestedRegionNames(noteId: String, regions: String): Int

    @Query("select r.id from MeetingAnalysisRequestEntity r where r.noteId = :noteId")
    fun findIdsByNoteId(noteId: String): List<String>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from MeetingAnalysisRequestEntity r where r.id = :id")
    fun findByIdForUpdate(id: String): MeetingAnalysisRequestEntity?

    @Query(
        "select r.id from MeetingAnalysisRequestEntity r where r.settledAt is null and r.rejectedAt is null " +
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
