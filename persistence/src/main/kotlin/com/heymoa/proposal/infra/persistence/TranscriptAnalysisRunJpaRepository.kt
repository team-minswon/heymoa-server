package com.heymoa.proposal.infra.persistence

import jakarta.persistence.LockModeType
import jakarta.persistence.QueryHint
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.jpa.repository.QueryHints
import java.time.Instant

interface TranscriptAnalysisRunJpaRepository : JpaRepository<TranscriptAnalysisRunEntity, String> {
    @Query("select r.noteId from TranscriptAnalysisRunEntity r where r.id = :id")
    fun findNoteIdById(id: String): String?

    @Query("select coalesce(max(r.completionOrder), 0) + 1 from TranscriptAnalysisRunEntity r where r.noteId = :noteId")
    fun nextCompletionOrder(noteId: String): Long

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from TranscriptAnalysisRunEntity r where r.id = :id")
    fun findByIdForUpdate(id: String): TranscriptAnalysisRunEntity?

    /** 종결되지 않은 채 [startedBefore] 전에 접수한 run. 부분 색인 `idx_transcript_analysis_runs_in_progress` 를 탄다. */
    @Query(
        """
        select r.id from TranscriptAnalysisRunEntity r
        where r.completedAt is null and r.createdAt < :startedBefore
        order by r.createdAt, r.id
        """,
    )
    fun findAbandonedIds(startedBefore: java.time.Instant, pageable: Pageable): List<String>

    /** 발행 대기 run 을 끝난 순으로. lock.timeout -2 는 Hibernate 의 SKIP LOCKED 라 인스턴스끼리 나눠 집는다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    @Query(
        """
        select r from TranscriptAnalysisRunEntity r
        where r.completedAt is not null and r.rejectionReason is null and r.publishedAt is null
        order by r.completedAt, r.id
        """,
    )
    fun findUnpublished(pageable: Pageable): List<TranscriptAnalysisRunEntity>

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
