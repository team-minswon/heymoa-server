package com.heymoa.transcription.application

import com.heymoa.transcription.domain.TranscriptGap

interface TranscriptGapRepository {
    /**
     * 처음이면 넣고, 이미 넣은 행이면 늘어난 끝을 쓴다. 세션 행을 `FOR KEY SHARE` 로 잠근 뒤 쓴다 — 세션(노트)이 지워졌으면 쓰지 않고
     * `null` 이다. 잠그지 않으면 삭제와 겹친 쓰기가 FK 위반으로 끝난다(APP-1396).
     */
    fun save(gap: TranscriptGap): TranscriptGap?

    /** 세션 순서 → 회의 축 순서로. */
    fun findAllByNoteId(noteId: String): List<TranscriptGap>
}
