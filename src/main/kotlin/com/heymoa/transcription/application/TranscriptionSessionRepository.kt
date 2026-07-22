package com.heymoa.transcription.application

import com.heymoa.transcription.domain.TranscriptionSession

interface TranscriptionSessionRepository {
    fun save(session: TranscriptionSession): TranscriptionSession

    fun findById(id: String): TranscriptionSession?

    fun findByIdForUpdate(id: String): TranscriptionSession?

    fun findOpenByNoteId(noteId: String): TranscriptionSession?

    fun findOpenByNoteIdForUpdate(noteId: String): TranscriptionSession?

    fun findAllOpenForUpdate(): List<TranscriptionSession>

    fun flush()
}
