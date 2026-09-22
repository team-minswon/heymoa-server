package com.heymoa.transcription.application

import com.heymoa.transcription.application.dto.TranscriptSegmentProjection

interface TranscriptQueryDao {
    fun findAllByNoteId(noteId: String): List<TranscriptSegmentProjection>

    /**
     * 커서 뒤에 새로 붙은 발화만. 커서는 **`(startedAtMs, sequence)` 복합**이다 —
     * 공개 전사의 정렬이 그 둘이고, `startedAtMs` 단독은 유일하지 않다. `segmentId`(TSID)는
     * 삽입 시각이고 `sequence` 는 도착 순서라 둘 다 이 정렬 축이 아니다.
     *
     * **덧붙기 전용이다.** 이미 내려간 발화의 화자 지정이 나중에 바뀌는 것은 이 경로로 안 보인다.
     * 그쪽의 수렴은 여전히 전체 조회가 맡는다.
     */
    fun findAfter(noteId: String, afterStartedAtMs: Long, afterSequence: Long): List<TranscriptSegmentProjection>

    /**
     * 노트에 속한 세그먼트 id만. 근거(evidence)의 소속 검증용이다 —
     * FK는 그 세그먼트가 존재하는지만 보고 *이 노트의* 것인지는 안 본다.
     * [findAllByNoteId]는 전문 텍스트까지 다 로드해서 검증용으로 과하다.
     */
    fun findSegmentIdsByNoteId(noteId: String): List<String>
}
