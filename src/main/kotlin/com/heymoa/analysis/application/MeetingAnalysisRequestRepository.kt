package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingAnalysisRequest

interface MeetingAnalysisRequestRepository {
    fun findById(id: String): MeetingAnalysisRequest?
    fun findByRunId(runId: String): MeetingAnalysisRequest?

    /** 그 노트의 가장 최근 요청. 종결 전이어도 돌려준다. */
    fun findLatestByNoteId(noteId: String): MeetingAnalysisRequest?
    fun findByIdForUpdate(id: String): MeetingAnalysisRequest?
    fun matchesCallback(id: String, body: String): Boolean
    fun save(request: MeetingAnalysisRequest): MeetingAnalysisRequest
}
