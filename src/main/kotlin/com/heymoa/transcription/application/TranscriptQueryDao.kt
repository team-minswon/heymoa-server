package com.heymoa.transcription.application

import com.heymoa.transcription.application.dto.TranscriptSegmentProjection

interface TranscriptQueryDao {
    fun findAllByNoteId(noteId: String): List<TranscriptSegmentProjection>

    /**
     * 노트에 속한 세그먼트 id만. 근거(evidence)의 소속 검증용이다 —
     * FK는 그 세그먼트가 존재하는지만 보고 *이 노트의* 것인지는 안 본다.
     * [findAllByNoteId]는 전문 텍스트까지 다 로드해서 검증용으로 과하다.
     */
    fun findSegmentIdsByNoteId(noteId: String): List<String>
}
