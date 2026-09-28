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
        "update TranscriptionSession s set s.leaseUntil = :until, s.lastChunkAt = :now " +
            "where s.id = :id and s.ownerEpoch = :epoch " +
            "and s.status = com.heymoa.transcription.domain.TranscriptionSessionStatus.ACTIVE",
    )
    fun renewLease(id: String, epoch: Int, now: Instant, until: Instant): Int

    @Query(
        "select count(s) > 0 from TranscriptionSession s " +
            "where s.id = :id and s.status = com.heymoa.transcription.domain.TranscriptionSessionStatus.ACTIVE",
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

    // 세션 행을 잠그지 않는다. 읽는 쪽(findHandoverFromStalledMs)이 보는 행만 남긴다
    @Modifying
    @Query(
        value = "delete from transcription_handover_alive a where a.session_id = :id and not exists (" +
            "select 1 from transcription_sessions s where s.id = a.session_id and s.status = 'ACTIVE' " +
            "and s.handover_from_epoch = a.from_epoch and s.handover_cut_ms is null)",
        nativeQuery = true,
    )
    fun clearHandoverAlive(id: String): Int

    @Modifying
    @Query(value = "delete from transcription_handover_alive where session_id = :id", nativeQuery = true)
    fun deleteHandoverAlive(id: String): Int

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

    @Query("select s.captureOriginSamples from TranscriptionSession s where s.id = :id")
    fun findCaptureOriginSamples(id: String): Long?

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
     * 마지막으로 살아 있던 시각이 [deadline] 전인 ACTIVE 세션의 id. 리스·`last_chunk_at`·시작 시각 중 늦은 것이다 —
     * `last_chunk_at` 은 롤링 배포 중 옛 서버가 리스 없이 미는 값이다. `TranscriptionSession.isAbandoned` 와 같은 판정.
     *
     * 엔티티가 아니라 id 다. 엔티티로 실으면 잠근 뒤의 `findByIdForUpdate` 가 영속성 컨텍스트의
     * 그 스냅샷을 그대로 돌려줘, 잠금 아래의 재판정이 잠그기 전 상태를 본다.
     */
    @Query(
        "select new com.heymoa.transcription.application.dto.TranscriptionSessionRef(s.id, s.noteId) " +
            "from TranscriptionSession s " +
            "where s.status = com.heymoa.transcription.domain.TranscriptionSessionStatus.ACTIVE " +
            "and greatest(s.leaseUntil, s.lastChunkAt, s.startedAt) < :deadline",
    )
    fun findActiveAbandoned(deadline: Instant): List<TranscriptionSessionRef>

    @Query(
        "select count(s) > 0 from TranscriptionSession s " +
            "where s.noteId = :noteId " +
            "and s.endReason = com.heymoa.transcription.domain.TranscriptionSessionEndReason.MEETING_ENDED " +
            "and s.startedAt is not null " +
            "and s.audioSamples is null",
    )
    fun hasUnsealedMeetingEndedSession(noteId: String): Boolean

    @Query(
        "select new com.heymoa.transcription.application.dto.TranscriptionSessionRef(s.id, s.noteId) " +
            "from TranscriptionSession s " +
            "where s.endReason = com.heymoa.transcription.domain.TranscriptionSessionEndReason.MEETING_ENDED " +
            "and s.startedAt is not null and s.audioSamples is null and s.endedAt < :deadline",
    )
    fun findUnsealedMeetingEndedBefore(deadline: Instant): List<TranscriptionSessionRef>

    /**
     * 이 노트에서 이미 끝난 세션들의 **길이 합**. 다음 세션의 회의 축 원점이다.
     *
     * 세션 길이만 더하고 사이는 안 더한다 — 중지는 회의 축에서 제외다.
     *
     * **세션별로 밀리초로 자르고 음수는 0으로 보정한다.** 전에는 양 끝을 각각 `cast(... as long)` 으로 **초 단위로
     * 버린 뒤** 1000 을 곱해서, 세션마다 최대 ~2초가 어긋났다. 같은 노트의 길이를
     * `NoteQueryDaoImpl` 은 `Duration.between` 으로 ms 까지 재므로 두 값이 서로 달랐다 —
     * 그 위에 이벤트를 세우면 **새로고침할 때마다 녹음 시계가 튄다.**
     */
    @Query(
        // **네이티브다.** HQL 로는 `date_part` 의 반환 타입을 Hibernate 가 몰라 뺄셈이
        // 타입 검사에서 막힌다. 두 열의 차를 ms 로 재는 것이 요점이라 DB 에 맡긴다.
        // `MeetingAxis.sessionLengthMs` 와 같은 규칙이다. 봉인된 캡처 길이가 정본이고, 없거나 0 이면 벽시계.
        // 끊겨 버려진 세션은 리스가 식은 자리(종료보다 늦으면 종료)까지와 비교해 긴 쪽이다 (D-25)
        value = """
        select coalesce(sum(
            greatest(
                case when s.capture_span_samples > 0
                    then s.capture_span_samples * 1000 / coalesce(s.sample_rate, 16000)
                    else greatest(trunc(extract(epoch from (s.ended_at - s.started_at)) * 1000), 0)
                end,
                case when s.end_reason = 'HEARTBEAT_TIMEOUT'
                    then trunc(extract(epoch from (least(s.ended_at, coalesce(s.lease_until, s.ended_at)) - s.started_at)) * 1000)
                    else 0
                end
            )
        ), 0)::bigint
        from transcription_sessions s
        where s.note_id = :noteId and s.started_at is not null and s.ended_at is not null
        """,
        nativeQuery = true,
    )
    fun sumEndedDurationMs(noteId: String): Long

    @Query("select min(s.startedAt) from TranscriptionSession s where s.noteId = :noteId")
    fun findEarliestStartedAt(noteId: String): Instant?
}
