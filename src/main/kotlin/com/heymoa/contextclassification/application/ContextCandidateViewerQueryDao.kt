package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ContextCandidateRevisionHistoryProjection
import com.heymoa.contextclassification.application.dto.ContextCandidateViewerProjection
import com.heymoa.contextclassification.application.dto.ContextTranscriptDisplayMetadata

interface ContextCandidateViewerQueryDao {
    fun findAllByNoteId(noteId: String): ContextCandidateViewerProjection

    fun findRevisionsByNoteIdAndCandidateId(
        noteId: String,
        candidateId: String,
    ): ContextCandidateRevisionHistoryProjection?

    fun findTranscriptDisplayMetadata(
        noteId: String,
        segmentIds: Collection<String>,
    ): List<ContextTranscriptDisplayMetadata>
}
