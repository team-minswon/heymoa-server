package com.heymoa.transcription.infra.persistence

import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.application.dto.TranscriptionSessionRef
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class TranscriptionSessionRepositoryImpl(
    private val transcriptionSessionJpaRepository: TranscriptionSessionJpaRepository,
) : TranscriptionSessionRepository {
    override fun save(session: TranscriptionSession): TranscriptionSession =
        transcriptionSessionJpaRepository.save(session)

    override fun findById(id: String): TranscriptionSession? = transcriptionSessionJpaRepository.findByIdOrNull(id)

    override fun findByIdForUpdate(id: String): TranscriptionSession? =
        transcriptionSessionJpaRepository.findByIdForUpdate(id)

    override fun findNoteIdById(id: String): String? = transcriptionSessionJpaRepository.findNoteIdById(id)

    override fun renewLease(id: String, epoch: Int, now: java.time.Instant, until: java.time.Instant): Boolean =
        transcriptionSessionJpaRepository.renewLease(id, epoch, now, until) > 0

    override fun isActive(id: String): Boolean = transcriptionSessionJpaRepository.isActive(id)

    override fun fixCaptureOrigin(id: String, captureOriginSamples: Long): Long? {
        transcriptionSessionJpaRepository.recordCaptureOriginIfAbsent(id, captureOriginSamples)
        return transcriptionSessionJpaRepository.findCaptureOriginSamples(id)
    }

    override fun openHandover(id: String, epoch: Int): Boolean =
        transcriptionSessionJpaRepository.openHandover(id, epoch) > 0

    override fun closeHandover(id: String, fromEpoch: Int, cutMs: Long, tail: String, atEnd: Boolean): Boolean =
        transcriptionSessionJpaRepository.closeHandover(id, fromEpoch, cutMs, tail, atEnd) > 0

    override fun recordHandoverHeard(id: String, fromEpoch: Int, epoch: Int, heardMs: Long) {
        transcriptionSessionJpaRepository.recordHandoverHeard(id, fromEpoch, epoch, heardMs)
    }

    override fun markHandoverAlive(id: String, fromEpoch: Int) {
        transcriptionSessionJpaRepository.markHandoverAlive(id, fromEpoch)
    }

    override fun findHandoverFromStalledMs(id: String, fromEpoch: Int): Long? =
        transcriptionSessionJpaRepository.findHandoverFromStalledMs(id, fromEpoch)

    override fun clearHandoverAlive(id: String) {
        transcriptionSessionJpaRepository.clearHandoverAlive(id)
    }

    override fun deleteHandoverAlive(id: String) {
        transcriptionSessionJpaRepository.deleteHandoverAlive(id)
    }

    override fun abandonHandover(id: String, fromEpoch: Int) {
        transcriptionSessionJpaRepository.abandonHandover(id, fromEpoch)
        transcriptionSessionJpaRepository.clearHandoverAlive(id)
    }

    override fun acceptHandover(id: String, epoch: Int) {
        transcriptionSessionJpaRepository.acceptHandover(id, epoch)
    }

    override fun findOpenByNoteId(noteId: String): TranscriptionSession? =
        transcriptionSessionJpaRepository.findFirstByNoteIdAndStatusIn(
            noteId,
            OPEN_STATUSES,
        )

    override fun findOpenByNoteIdForUpdate(noteId: String): TranscriptionSession? =
        transcriptionSessionJpaRepository.findFirstByNoteIdAndStatusInForUpdate(
            noteId,
            OPEN_STATUSES,
        )

    override fun findActiveAbandoned(deadline: java.time.Instant): List<TranscriptionSessionRef> =
        transcriptionSessionJpaRepository.findActiveAbandoned(deadline)

    override fun hasUnsealedMeetingEndedSession(noteId: String): Boolean =
        transcriptionSessionJpaRepository.hasUnsealedMeetingEndedSession(noteId)

    override fun findUnsealedMeetingEndedBefore(deadline: java.time.Instant): List<TranscriptionSessionRef> =
        transcriptionSessionJpaRepository.findUnsealedMeetingEndedBefore(deadline)

    override fun findAllByNoteIdOrderByStartedAt(noteId: String): List<TranscriptionSession> =
        transcriptionSessionJpaRepository.findAllByNoteIdOrderByStartedAtAsc(noteId)

    override fun sumEndedDurationMs(noteId: String): Long = transcriptionSessionJpaRepository.sumEndedDurationMs(noteId)

    override fun findEarliestStartedAt(noteId: String): java.time.Instant? =
        transcriptionSessionJpaRepository.findEarliestStartedAt(noteId)

    override fun flush() = transcriptionSessionJpaRepository.flush()

    private companion object {
        val OPEN_STATUSES = listOf(TranscriptionSessionStatus.READY, TranscriptionSessionStatus.ACTIVE)
    }
}
