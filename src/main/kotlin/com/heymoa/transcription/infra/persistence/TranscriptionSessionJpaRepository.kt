package com.heymoa.transcription.infra.persistence

import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface TranscriptionSessionJpaRepository : JpaRepository<TranscriptionSession, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from TranscriptionSession s where s.id = :id")
    fun findByIdForUpdate(id: String): TranscriptionSession?

    fun findFirstByNoteIdAndStatusIn(
        noteId: String,
        statuses: Collection<TranscriptionSessionStatus>,
    ): TranscriptionSession?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from TranscriptionSession s where s.noteId = :noteId and s.status in :statuses")
    fun findFirstByNoteIdAndStatusInForUpdate(
        noteId: String,
        statuses: Collection<TranscriptionSessionStatus>,
    ): TranscriptionSession?

    fun findAllByStatusIn(statuses: Collection<TranscriptionSessionStatus>): List<TranscriptionSession>

    fun findAllByNoteIdOrderByStartedAtAsc(noteId: String): List<TranscriptionSession>

    /**
     * 조각이 끊긴 ACTIVE 세션.
     *
     * `last_chunk_at` 이 **`null` 인 것도 잡는다** — 연결만 하고 조각을 하나도 안 보낸 세션이다.
     * 그때는 시작 시각으로 판정한다.
     */
    @Query(
        "select s from TranscriptionSession s " +
            "where s.status = com.heymoa.transcription.domain.TranscriptionSessionStatus.ACTIVE " +
            "and coalesce(s.lastChunkAt, s.startedAt) < :deadline",
    )
    fun findActiveStale(deadline: Instant): List<TranscriptionSession>

    /**
     * 이 노트에서 이미 끝난 세션들의 **길이 합**. 다음 세션의 회의 축 원점이다.
     *
     * 세션 길이만 더하고 사이는 안 더한다 — 중지는 회의 축에서 제외다.
     */
    @Query(
        """
        select coalesce(sum(
            cast(function('date_part', 'epoch', s.endedAt) as long) * 1000
          - cast(function('date_part', 'epoch', s.startedAt) as long) * 1000
        ), 0)
        from TranscriptionSession s
        where s.noteId = :noteId and s.startedAt is not null and s.endedAt is not null
        """,
    )
    fun sumEndedDurationMs(noteId: String): Long
}
