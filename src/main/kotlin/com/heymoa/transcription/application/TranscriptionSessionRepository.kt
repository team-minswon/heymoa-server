package com.heymoa.transcription.application

import com.heymoa.transcription.domain.TranscriptionSession

interface TranscriptionSessionRepository {
    fun findById(id: String): TranscriptionSession?
}
