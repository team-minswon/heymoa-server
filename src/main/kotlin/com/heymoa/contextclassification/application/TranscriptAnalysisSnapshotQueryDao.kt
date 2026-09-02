package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.NoteTranscriptStateProjection
import com.heymoa.contextclassification.application.dto.TranscriptSnapshotSegment

interface TranscriptAnalysisSnapshotQueryDao {
    fun findNoteState(noteId: String): NoteTranscriptStateProjection?

    fun findSegments(noteId: String, fromSequence: Long, toSequence: Long): List<TranscriptSnapshotSegment>
}
