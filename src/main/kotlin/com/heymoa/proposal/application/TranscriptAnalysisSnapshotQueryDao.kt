package com.heymoa.proposal.application

import com.heymoa.proposal.application.dto.NoteTranscriptStateProjection
import com.heymoa.proposal.application.dto.TranscriptSnapshotSegment

interface TranscriptAnalysisSnapshotQueryDao {
    fun findNoteState(noteId: String): NoteTranscriptStateProjection?

    fun findSegments(noteId: String, fromSequence: Long, toSequence: Long): List<TranscriptSnapshotSegment>
}
