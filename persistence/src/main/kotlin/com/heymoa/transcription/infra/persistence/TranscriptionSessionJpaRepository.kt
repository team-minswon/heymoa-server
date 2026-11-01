package com.heymoa.transcription.infra.persistence

import com.heymoa.shared.domain.TranscriptionSessionStatus
import com.heymoa.transcription.application.dto.TranscriptionSessionRef
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface TranscriptionSessionJpaRepository : JpaRepository<TranscriptionSessionEntity, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from TranscriptionSessionEntity s where s.id = :id")
    fun findByIdForUpdate(id: String): TranscriptionSessionEntity?

    @Query("select s.noteId from TranscriptionSessionEntity s where s.id = :id")
    fun findNoteIdById(id: String): String?

    @Modifying(clearAutomatically = true)
    @Query(
        "update TranscriptionSessionEntity s set s.leaseUntil = :until, s.lastChunkAt = :now " +
            "where s.id = :id and s.ownerEpoch = :epoch " +
            "and s.status = com.heymoa.shared.domain.TranscriptionSessionStatus.ACTIVE",
    )
    fun renewLease(id: String, epoch: Int, now: Instant, until: Instant): Int

    @Query(
        "select count(s) > 0 from TranscriptionSessionEntity s " +
            "where s.id = :id and s.status = com.heymoa.shared.domain.TranscriptionSessionStatus.ACTIVE",
    )
    fun isActive(id: String): Boolean

    // 엔티티 매핑이 updatable = false 라 SQL 로 쓴다. 영속성 컨텍스트를 비우지 않는다 — 부착이 같은 트랜잭션에서 고친 세션을 잃는다
    @Modifying
    @Query(
        value = "update transcription_sessions set capture_origin_samples = :origin " +
            "where id = :id and capture_origin_samples is null",
        nativeQuery = true,
    )
    fun recordCaptureOriginIfAbsent(id: String, origin: Long): Int

    @Modifying
    @Query(
        value = "update transcription_sessions set handover_from_epoch = :epoch, handover_cut_ms = null, " +
            "handover_tail = null, handover_cut_at_end = null, handover_heard_ms = null, handover_to_epoch = null " +
            "where id = :id and owner_epoch = :epoch and status = 'ACTIVE'",
        nativeQuery = true,
    )
    fun openHandover(id: String, epoch: Int): Int

    @Modifying
    @Query(
        value = "update transcription_sessions set handover_cut_ms = :cutMs, handover_tail = :tail, " +
            "handover_cut_at_end = :atEnd where id = :id and handover_from_epoch = :fromEpoch",
        nativeQuery = true,
    )
    fun closeHandover(id: String, fromEpoch: Int, cutMs: Long, tail: String, atEnd: Boolean): Int

    @Modifying
    @Query(
        value = "update transcription_sessions set handover_heard_ms = :heardMs where id = :id " +
            "and handover_from_epoch = :fromEpoch and handover_cut_ms is null and owner_epoch = :epoch",
        nativeQuery = true,
    )
    fun recordHandoverHeard(id: String, fromEpoch: Int, epoch: Int, heardMs: Long): Int

    @Modifying
    @Query(
        value =
        "update transcription_sessions set handover_from_epoch = null, handover_heard_ms = null where id = :id " +
            "and handover_from_epoch = :fromEpoch and handover_cut_ms is null",
        nativeQuery = true,
    )
    fun abandonHandover(id: String, fromEpoch: Int): Int

    @Modifying
    @Query(
        value = "insert into transcription_handover_alive (session_id, from_epoch, alive_at) " +
            "values (:id, :fromEpoch, now()) " +
            "on conflict (session_id) do update set from_epoch = excluded.from_epoch, alive_at = excluded.alive_at",
        nativeQuery = true,
    )
    fun markHandoverAlive(id: String, fromEpoch: Int): Int

    @Query(
        value = "select (extract(epoch from (now() - a.alive_at)) * 1000)::bigint " +
            "from transcription_sessions s join transcription_handover_alive a " +
            "on a.session_id = s.id and a.from_epoch = s.handover_from_epoch " +
            "where s.id = :id and s.handover_from_epoch = :fromEpoch and s.handover_cut_ms is null",
        nativeQuery = true,
    )
    fun findHandoverFromStalledMs(id: String, fromEpoch: Int): Long?

    @Modifying
    @Query(
        value = "update transcription_sessions set handover_to_epoch = :epoch, handover_heard_ms = null " +
            "where id = :id and handover_cut_ms is null",
        nativeQuery = true,
    )
    fun acceptHandover(id: String, epoch: Int): Int

    @Query("select s.captureOriginSamples from TranscriptionSessionEntity s where s.id = :id")
    fun findCaptureOriginSamples(id: String): Long?

    fun findFirstByNoteIdAndStatusIn(
        noteId: String,
        statuses: Collection<TranscriptionSessionStatus>,
    ): TranscriptionSessionEntity?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from TranscriptionSessionEntity s where s.noteId = :noteId and s.status in :statuses")
    fun findFirstByNoteIdAndStatusInForUpdate(
        noteId: String,
        statuses: Collection<TranscriptionSessionStatus>,
    ): TranscriptionSessionEntity?

    fun findAllByNoteIdOrderByStartedAtAsc(noteId: String): List<TranscriptionSessionEntity>

    /**
     * 마지막으로 살아 있던 시각이 [deadline] 전인 ACTIVE 세션과, 부착 없이 [now] 에 만료된 READY 세션의 id. ACTIVE 는 리스·
     * `last_chunk_at`·시작 시각 중 늦은 것을 본다 — `last_chunk_at` 은 롤링 배포 중 옛 서버가 리스 없이 미는 값이다.
     * READY 는 만료 시각 정각부터다. `TranscriptionSession.staleReason` 과 같은 판정.
     *
     * 엔티티가 아니라 id 다. 엔티티로 실으면 잠근 뒤의 `findByIdForUpdate` 가 영속성 컨텍스트의
     * 그 스냅샷을 그대로 돌려줘, 잠금 아래의 재판정이 잠그기 전 상태를 본다.
     */
    @Query(
        "select new com.heymoa.transcription.application.dto.TranscriptionSessionRef(s.id, s.noteId) " +
            "from TranscriptionSessionEntity s " +
            "where (s.status = com.heymoa.shared.domain.TranscriptionSessionStatus.ACTIVE " +
            "and greatest(s.leaseUntil, s.lastChunkAt, s.startedAt) < :deadline) " +
            "or (s.status = com.heymoa.shared.domain.TranscriptionSessionStatus.READY and s.readyExpiresAt <= :now)",
    )
    fun findStale(deadline: Instant, now: Instant): List<TranscriptionSessionRef>

    @Query(
        "select count(s) > 0 from TranscriptionSessionEntity s " +
            "where s.noteId = :noteId " +
            "and s.endReason = com.heymoa.shared.domain.TranscriptionSessionEndReason.MEETING_ENDED " +
            "and s.startedAt is not null " +
            "and s.audioSamples is null",
    )
    fun hasUnsealedMeetingEndedSession(noteId: String): Boolean

    @Query(
        "select new com.heymoa.transcription.application.dto.TranscriptionSessionRef(s.id, s.noteId) " +
            "from TranscriptionSessionEntity s " +
            "where s.endReason = com.heymoa.shared.domain.TranscriptionSessionEndReason.MEETING_ENDED " +
            "and s.startedAt is not null and s.audioSamples is null and s.endedAt < :deadline",
    )
    fun findUnsealedMeetingEndedBefore(deadline: Instant): List<TranscriptionSessionRef>

    @Query("select min(s.startedAt) from TranscriptionSessionEntity s where s.noteId = :noteId")
    fun findEarliestStartedAt(noteId: String): Instant?
}
