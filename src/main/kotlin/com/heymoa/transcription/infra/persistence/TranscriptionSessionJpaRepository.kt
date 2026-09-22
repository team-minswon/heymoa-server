package com.heymoa.transcription.infra.persistence

import com.heymoa.transcription.application.dto.TranscriptionSessionRef
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface TranscriptionSessionJpaRepository : JpaRepository<TranscriptionSession, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from TranscriptionSession s where s.id = :id")
    fun findByIdForUpdate(id: String): TranscriptionSession?

    @Query("select s.noteId from TranscriptionSession s where s.id = :id")
    fun findNoteIdById(id: String): String?

    @Modifying(clearAutomatically = true)
    @Query(
        "update TranscriptionSession s set s.lastChunkAt = :now, s.updatedAt = :now " +
            "where s.id = :id and s.status = com.heymoa.transcription.domain.TranscriptionSessionStatus.ACTIVE",
    )
    fun touchChunk(id: String, now: Instant): Int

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

    fun findAllByNoteIdOrderByStartedAtAsc(noteId: String): List<TranscriptionSession>

    /**
     * 조각이 끊긴 ACTIVE 세션의 id.
     *
     * `last_chunk_at` 이 **`null` 인 것도 잡는다** — 연결만 하고 조각을 하나도 안 보낸 세션이다.
     * 그때는 시작 시각으로 판정한다.
     *
     * 엔티티가 아니라 id 다. 엔티티로 실으면 잠근 뒤의 `findByIdForUpdate` 가 영속성 컨텍스트의
     * 그 스냅샷을 그대로 돌려줘, 잠금 아래의 재판정이 잠그기 전 상태를 본다.
     */
    @Query(
        "select new com.heymoa.transcription.application.dto.TranscriptionSessionRef(s.id, s.noteId) " +
            "from TranscriptionSession s " +
            "where s.status = com.heymoa.transcription.domain.TranscriptionSessionStatus.ACTIVE " +
            "and coalesce(s.lastChunkAt, s.startedAt) < :deadline",
    )
    fun findActiveStale(deadline: Instant): List<TranscriptionSessionRef>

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
