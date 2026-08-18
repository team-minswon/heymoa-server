package com.heymoa.transcription.application

import com.heymoa.transcription.domain.TranscriptSegment

interface TranscriptSegmentRepository {
    fun save(segment: TranscriptSegment): TranscriptSegment

    /** 노트 안에서 다음 순서. 세션이 바뀌어도 이어진다. */
    fun nextSequence(noteId: String): Long

    /** 회의 축 순서로. 화자 매핑이 이 순서로 훑는다 (APP-420). */
    fun findAllByNoteIdOrderByStartedAtMs(noteId: String): List<TranscriptSegment>
}
