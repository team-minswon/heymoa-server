package com.heymoa.transcription.application

import com.heymoa.transcription.domain.TranscriptionSession

interface TranscriptionSessionRepository {
    fun save(session: TranscriptionSession): TranscriptionSession

    fun findById(id: String): TranscriptionSession?

    fun findByIdForUpdate(id: String): TranscriptionSession?

    fun findOpenByNoteId(noteId: String): TranscriptionSession?

    fun findOpenByNoteIdForUpdate(noteId: String): TranscriptionSession?

    fun findAllOpen(): List<TranscriptionSession>

    /** 조각이 [deadline] 이후로 안 온 ACTIVE 세션. 워치독이 읽는다. */
    fun findActiveStale(deadline: java.time.Instant): List<TranscriptionSession>

    /** 회의 축 순서로. 세션 사이가 `PAUSE` 공백이고, 세션 안이 나머지 둘이다. */
    fun findAllByNoteIdOrderByStartedAt(noteId: String): List<TranscriptionSession>

    /** 이 노트에서 이미 끝난 세션들의 길이 합. 다음 세션의 회의 축 원점이다. */
    fun sumEndedDurationMs(noteId: String): Long

    fun flush()
}
