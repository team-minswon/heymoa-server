package com.heymoa.diarization.application

import com.heymoa.diarization.application.dto.DiarizationJobStatusProjection
import com.heymoa.diarization.application.dto.SpeakerSegmentProjection
import com.heymoa.diarization.application.dto.SpeakerTurnProjection

interface DiarizationViewQueryDao {
    fun labeledSegments(noteId: String): List<SpeakerSegmentProjection>

    fun jobStatus(noteId: String): DiarizationJobStatusProjection?

    fun turns(diarizationJobId: String): List<SpeakerTurnProjection>
}
