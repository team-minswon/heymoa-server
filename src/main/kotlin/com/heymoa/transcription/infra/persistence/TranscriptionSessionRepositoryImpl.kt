package com.heymoa.transcription.infra.persistence

import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptionSession
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class TranscriptionSessionRepositoryImpl(
    private val transcriptionSessionJpaRepository: TranscriptionSessionJpaRepository,
) : TranscriptionSessionRepository {
    override fun findById(id: String): TranscriptionSession? = transcriptionSessionJpaRepository.findByIdOrNull(id)
}
