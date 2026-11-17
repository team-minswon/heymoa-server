package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.AnalysisResultView

interface AnalysisJobQueryDao {
    fun findLatestResultByNoteId(noteId: String): AnalysisResultView?

    fun findLatestSucceededResultByNoteId(noteId: String): AnalysisResultView?
}
