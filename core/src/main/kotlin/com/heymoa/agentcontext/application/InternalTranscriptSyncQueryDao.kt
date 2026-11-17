package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.InternalTranscriptSegmentProjection
import com.heymoa.agentcontext.application.dto.InternalTranscriptUpdateProjection
import java.time.Duration

interface InternalTranscriptSyncQueryDao {
    fun findActiveAndRecentlyEnded(
        endedWithin: Duration,
        followedNoteIds: Collection<String>,
    ): List<InternalTranscriptUpdateProjection>

    fun findSegmentsAfter(
        noteId: String,
        after: Long,
        limit: Int,
        throughSequence: Long? = null,
    ): List<InternalTranscriptSegmentProjection>

    fun findSegmentsByIds(noteId: String, segmentIds: Collection<String>): List<InternalTranscriptSegmentProjection>

    fun findUpdate(noteId: String): InternalTranscriptUpdateProjection?
}
