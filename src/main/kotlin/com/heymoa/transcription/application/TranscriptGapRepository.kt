package com.heymoa.transcription.application

import com.heymoa.transcription.domain.TranscriptGap

interface TranscriptGapRepository {
    /** 처음이면 넣고, 이미 넣은 행이면 늘어난 끝을 쓴다. */
    fun save(gap: TranscriptGap): TranscriptGap

    /** 세션 순서 → 회의 축 순서로. */
    fun findAllByNoteId(noteId: String): List<TranscriptGap>
}
