package com.heymoa.transcription.application

import com.heymoa.transcription.application.dto.TranscriptSegmentProjection

interface TranscriptQueryDao {
    fun findAllByNoteId(noteId: String): List<TranscriptSegmentProjection>

    /**
     * 커서 뒤에 새로 붙은 발화만. 커서는 `(startedAtMs, sequence)` 복합이다 —
     * 공개 전사의 정렬이 그 둘이고, `startedAtMs` 단독은 유일하지 않다. `segmentId`(TSID)는
     * 삽입 시각이고 `sequence` 는 도착 순서라 둘 다 이 정렬 축이 아니다.
     */
    fun findAfter(
        noteId: String,
        afterStartedAtMs: Long,
        afterSequence: Long,
        /** `null` 이면 끝까지. 외부 에이전트의 전사 읽기(APP-843)는 한 쪽씩 끊는다. */
        limit: Long? = null,
    ): List<TranscriptSegmentProjection>

    /**
     * 노트에 속한 세그먼트 id만. 근거(evidence)의 소속 검증용이다 —
     * FK는 그 세그먼트가 존재하는지만 보고 *이 노트의* 것인지는 안 본다.
     * [findAllByNoteId]는 전문 텍스트까지 다 로드해서 검증용으로 과하다.
     */
    fun findSegmentIdsByNoteId(noteId: String): List<String>
}
