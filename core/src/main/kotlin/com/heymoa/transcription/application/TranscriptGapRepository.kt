package com.heymoa.transcription.application

import com.heymoa.transcription.domain.TranscriptGap

interface TranscriptGapRepository {
    /** 세션(노트)이 지워졌으면 쓰지 않고 `null` 입니다. */
    fun save(gap: TranscriptGap): TranscriptGap?

    fun findAllByNoteId(noteId: String): List<TranscriptGap>
}
