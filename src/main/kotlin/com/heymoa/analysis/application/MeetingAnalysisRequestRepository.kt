package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingAnalysisRequest

interface MeetingAnalysisRequestRepository {
    fun findById(id: String): MeetingAnalysisRequest?
    fun findByRunId(runId: String): MeetingAnalysisRequest?
    fun findByIdForUpdate(id: String): MeetingAnalysisRequest?
    fun matchesCallback(id: String, body: String): Boolean
    fun save(request: MeetingAnalysisRequest): MeetingAnalysisRequest
}
