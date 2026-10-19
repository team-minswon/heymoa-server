package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.shared.domain.MeetingAnalysisRegion
import java.time.Instant

interface MeetingAnalysisRequestRepository {
    fun findById(id: String): MeetingAnalysisRequest?

    /** 삭제와 같은 프로젝트 → 회의 순서로 잠근 뒤 콜백 요청을 잠급니다. 원본이 없으면 false입니다. */
    fun lockSourceForUpdate(requestId: String): Boolean

    /** 그 노트의 가장 최근 요청. 종결 전이어도 돌려준다. */
    fun findLatestByNoteId(noteId: String): MeetingAnalysisRequest?

    /** 그 노트에서 [region] 을 요청한 가장 최근 요청입니다. 영역별 결과를 읽는 곳은 이것을 씁니다. */
    fun findLatestByNoteIdRequesting(noteId: String, region: MeetingAnalysisRegion): MeetingAnalysisRequest?

    /**
     * 흐름 상태를 정하는 요청입니다. RELATIONS 를 요청한 가장 최근 요청 중 RELATIONS 만 다시 요청한 것은 뺍니다 — 옛 요청과 판 2
     * 요청 A 가 여기에 해당합니다.
     */
    fun findLatestPrimaryByNoteId(noteId: String): MeetingAnalysisRequest?

    /** 그 노트에서 RELATIONS 만 다시 요청한 횟수입니다. */
    fun countRelationsRetries(noteId: String): Int
    fun findIdsByNoteId(noteId: String): List<String>
    fun findByIdForUpdate(id: String): MeetingAnalysisRequest?
    fun save(request: MeetingAnalysisRequest): MeetingAnalysisRequest

    fun findReconnections(projectId: String): List<MeetingAnalysisRequest>

    /** [deadline] 전에 만들어졌는데 종결 콜백도 거절도 만료 기록도 없는 요청. 중간 콜백만 받은 요청도 들어갑니다. */
    fun findExpiryCandidateIds(deadline: Instant): List<String>

    /**
     * `expired_at` 이 비어 있고 **아직 종결 콜백도 거절도 없을 때만** 적는다. 후보를 읽은 뒤 종결 콜백이 먼저 커밋되면 UPDATE 가
     * 그 행을 다시 보고 0 을 돌려준다. 바뀐 행 수(0 또는 1)라 server 가 여러 대여도 한쪽만 1 을 받는다.
     */
    fun markExpired(id: String, now: Instant): Int
}
