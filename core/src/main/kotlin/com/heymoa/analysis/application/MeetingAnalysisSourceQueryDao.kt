package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisSource

interface MeetingAnalysisSourceQueryDao {
    fun findByNoteId(noteId: String): MeetingAnalysisSource.Contents
}
