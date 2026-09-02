package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.CitedSegmentDisplayProjection

interface CitedSegmentQueryDao {
    /** 노트 안의 세그먼트만 돌려준다. 남의 회의 발화를 인용하는 것을 여기서 막는다. */
    fun findSequences(noteId: String, segmentIds: Collection<String>): Map<String, Long>

    fun findDisplay(noteId: String, segmentIds: Collection<String>): List<CitedSegmentDisplayProjection>

    fun countInRange(noteId: String, fromSequence: Long, toSequence: Long): Long
}
