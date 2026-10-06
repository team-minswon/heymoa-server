package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import java.time.Instant

interface MeetingAnalysisRequestRepository {
    fun findById(id: String): MeetingAnalysisRequest?

    /** 그 노트의 가장 최근 요청. 종결 전이어도 돌려준다. */
    fun findLatestByNoteId(noteId: String): MeetingAnalysisRequest?

    /** 그 노트에서 [region] 을 요청한 가장 최근 요청. 영역마다 결과를 읽는 곳은 이것을 쓴다. */
    fun findLatestByNoteIdRequesting(noteId: String, region: MeetingAnalysisRegion): MeetingAnalysisRequest?
    fun findIdsByNoteId(noteId: String): List<String>
    fun findByIdForUpdate(id: String): MeetingAnalysisRequest?
    fun matchesCallback(id: String, body: String): Boolean
    fun save(request: MeetingAnalysisRequest): MeetingAnalysisRequest

    /** [deadline] 전에 만들어졌는데 콜백도 거절도 만료 기록도 없는 요청. */
    fun findExpiryCandidateIds(deadline: Instant): List<String>

    /**
     * `expired_at` 이 비어 있고 **아직 콜백도 거절도 없을 때만** 적는다. 후보를 읽은 뒤 콜백이 먼저 커밋되면 UPDATE 가
     * 그 행을 다시 보고 0 을 돌려준다. 바뀐 행 수(0 또는 1)라 server 가 여러 대여도 한쪽만 1 을 받는다.
     */
    fun markExpired(id: String, now: Instant): Int
}
