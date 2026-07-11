package com.heymoa.transcription.application

import com.heymoa.transcription.domain.TranscriptionSession
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetTranscriptionSessionService(private val transcriptionSessionRepository: TranscriptionSessionRepository) {
    @Transactional(readOnly = true)
    operator fun invoke(id: String): TranscriptionSession? = transcriptionSessionRepository.findById(id)
}
