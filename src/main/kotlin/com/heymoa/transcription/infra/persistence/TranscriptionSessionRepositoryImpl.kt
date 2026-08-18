package com.heymoa.transcription.infra.persistence

import com.heymoa.transcription.application.TranscriptionSessionRepository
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

    override fun findAllOpen(): List<TranscriptionSession> =
        transcriptionSessionJpaRepository.findAllByStatusIn(OPEN_STATUSES)

    override fun findActiveStale(deadline: java.time.Instant): List<TranscriptionSession> =
        transcriptionSessionJpaRepository.findActiveStale(deadline)

    override fun findAllByNoteIdOrderByStartedAt(noteId: String): List<TranscriptionSession> =
        transcriptionSessionJpaRepository.findAllByNoteIdOrderByStartedAtAsc(noteId)

    override fun sumEndedDurationMs(noteId: String): Long = transcriptionSessionJpaRepository.sumEndedDurationMs(noteId)

    override fun flush() = transcriptionSessionJpaRepository.flush()

    private companion object {
        val OPEN_STATUSES = listOf(TranscriptionSessionStatus.READY, TranscriptionSessionStatus.ACTIVE)
    }
}
