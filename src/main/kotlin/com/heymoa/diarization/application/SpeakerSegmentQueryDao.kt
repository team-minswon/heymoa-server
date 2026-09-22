package com.heymoa.diarization.application

import com.heymoa.diarization.application.dto.SpeakerSegmentProjection

interface SpeakerSegmentQueryDao {
    /** 화자가 붙은 발화만. 안 붙은 것은 패널이 안 세므로 DB 에서 거른다. */
    fun labeledByNoteId(noteId: String): List<SpeakerSegmentProjection>
}
