package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.shared.domain.MeetingAnalysisRegion
import java.time.Instant

interface MeetingAnalysisRequestRepository {
    fun findById(id: String): MeetingAnalysisRequest?

    fun lockSourceForUpdate(requestId: String): Boolean

    fun findLatestByNoteId(noteId: String): MeetingAnalysisRequest?

    fun findLatestByNoteIdRequesting(noteId: String, region: MeetingAnalysisRegion): MeetingAnalysisRequest?

    /** 흐름 상태를 정하는 요청입니다. RELATIONS 를 요청한 가장 최근 요청 중 RELATIONS 만 다시 요청한 것은 뺍니다. */
    fun findLatestPrimaryByNoteId(noteId: String): MeetingAnalysisRequest?

    fun countRelationsRetries(noteId: String): Int
    fun findIdsByNoteId(noteId: String): List<String>
    fun findByIdForUpdate(id: String): MeetingAnalysisRequest?
    fun save(request: MeetingAnalysisRequest): MeetingAnalysisRequest

    fun findReconnections(projectId: String): List<MeetingAnalysisRequest>

    fun findExpiryCandidateIds(deadline: Instant): List<String>

    /** `expired_at` 이 비어 있고 종결 콜백도 거절도 없을 때만 적고, 바뀐 행 수(0 또는 1)를 돌려줍니다. */
    fun markExpired(id: String, now: Instant): Int
}
