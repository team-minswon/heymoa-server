package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.AnalysisResultView

interface AnalysisJobQueryDao {
    fun findLatestResultByNoteId(noteId: String): AnalysisResultView?

    /** 최신 잡이 진행 중/실패여도 이전 성공 요약을 놓치지 않도록 SUCCEEDED만 대상으로 최신 1건. */
    fun findLatestSucceededResultByNoteId(noteId: String): AnalysisResultView?
}
