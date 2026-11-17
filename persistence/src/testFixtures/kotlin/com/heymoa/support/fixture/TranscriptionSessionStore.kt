package com.heymoa.support.fixture

import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import org.springframework.stereotype.Component
import java.util.Optional

@Component
class TranscriptionSessionStore(
    private val sessionRepository: TranscriptionSessionRepository,
    private val sessionJpaRepository: TranscriptionSessionJpaRepository,
) {
    fun save(session: TranscriptionSession): TranscriptionSession = sessionRepository.save(session)

    fun saveAndFlush(session: TranscriptionSession): TranscriptionSession =
        sessionRepository.save(session).also { sessionRepository.flush() }

    fun findById(id: String): Optional<TranscriptionSession> = Optional.ofNullable(sessionRepository.findById(id))

    fun findByIdForUpdate(id: String): TranscriptionSession? = sessionRepository.findByIdForUpdate(id)

    fun findAll(): List<TranscriptionSession> = sessionJpaRepository.findAll().map { it.toDomain() }

    fun findStale(deadline: java.time.Instant, now: java.time.Instant) = sessionRepository.findStale(deadline, now)
}
