package com.heymoa.transcription.application

import com.heymoa.transcription.application.dto.TranscriptionSessionRef
import com.heymoa.transcription.domain.TranscriptionSession

interface TranscriptionSessionRepository {
    fun save(session: TranscriptionSession): TranscriptionSession

    fun findById(id: String): TranscriptionSession?

    fun findByIdForUpdate(id: String): TranscriptionSession?

    /** 잠그기 전에 노트 id 만 얻습니다. 엔티티를 실으면 잠근 뒤 재조회가 영속성 컨텍스트의 옛 스냅샷을 돌려줍니다. */
    fun findNoteIdById(id: String): String?

    /** 갱신된 행이 있으면 true 입니다. */
    fun renewLease(id: String, epoch: Int, now: java.time.Instant, until: java.time.Instant): Boolean

    fun isActive(id: String): Boolean

    /** 비어 있을 때만 적고 적힌 값을 돌려줍니다. 세션이 없으면 null 입니다. */
    fun fixCaptureOrigin(id: String, captureOriginSamples: Long): Long?

    fun openHandover(id: String, epoch: Int): Boolean

    fun closeHandover(id: String, fromEpoch: Int, cutMs: Long, tail: String, atEnd: Boolean): Boolean

    fun recordHandoverHeard(id: String, fromEpoch: Int, epoch: Int, heardMs: Long)

    fun markHandoverAlive(id: String, fromEpoch: Int)

    fun findHandoverFromStalledMs(id: String, fromEpoch: Int): Long?

    fun abandonHandover(id: String, fromEpoch: Int)

    fun acceptHandover(id: String, epoch: Int)

    fun findOpenByNoteId(noteId: String): TranscriptionSession?

    fun findOpenByNoteIdForUpdate(noteId: String): TranscriptionSession?

    fun findStale(deadline: java.time.Instant, now: java.time.Instant): List<TranscriptionSessionRef>

    fun hasUnsealedMeetingEndedSession(noteId: String): Boolean

    fun findUnsealedMeetingEndedBefore(deadline: java.time.Instant): List<TranscriptionSessionRef>

    fun findAllByNoteIdOrderByStartedAt(noteId: String): List<TranscriptionSession>

    fun findEarliestStartedAt(noteId: String): java.time.Instant?

    fun flush()
}
