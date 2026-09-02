package com.heymoa.contextclassification.infra.persistence

import com.heymoa.contextclassification.domain.TranscriptAnalysisRun
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface TranscriptAnalysisRunJpaRepository : JpaRepository<TranscriptAnalysisRun, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from TranscriptAnalysisRun r where r.id = :id")
    fun findByIdForUpdate(id: String): TranscriptAnalysisRun?

    /** 같은 runId 가 동시에 오면 한쪽이 PK 에 막힌다. 예외 대신 0 을 돌려주게 DB 에 맡긴다. */
    @Modifying
    @Query(
        value = """
            INSERT INTO transcript_analysis_runs
              (id, note_id, start_sequence, end_sequence, drop_reasons, created_at, updated_at)
            VALUES (:id, :noteId, :startSequence, :endSequence, CAST(:dropReasons AS text[]), :now, :now)
            ON CONFLICT (id) DO NOTHING
        """,
        nativeQuery = true,
    )
    fun insertIfAbsent(
        id: String,
        noteId: String,
        startSequence: Long,
        endSequence: Long,
        dropReasons: String,
        now: Instant,
    ): Int
}
