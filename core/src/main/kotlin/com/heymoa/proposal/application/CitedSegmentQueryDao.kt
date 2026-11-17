package com.heymoa.proposal.application

interface CitedSegmentQueryDao {
    fun findSequences(noteId: String, segmentIds: Collection<String>): Map<String, Long>

    fun countInRange(noteId: String, fromSequence: Long, toSequence: Long): Long
}
