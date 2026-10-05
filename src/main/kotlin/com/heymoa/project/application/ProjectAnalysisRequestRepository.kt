package com.heymoa.project.application

import com.heymoa.project.domain.ProjectAnalysisPurpose
import com.heymoa.project.domain.ProjectAnalysisRequest
import java.time.Instant

interface ProjectAnalysisRequestRepository {
    fun findProjectIdById(id: String): String?
    fun findById(id: String): ProjectAnalysisRequest?
    fun findLatestByProjectIdAndPurpose(projectId: String, purpose: ProjectAnalysisPurpose): ProjectAnalysisRequest?
    fun findByIdForUpdate(id: String): ProjectAnalysisRequest?
    fun matchesCallback(id: String, body: String): Boolean
    fun save(request: ProjectAnalysisRequest): ProjectAnalysisRequest

    /** [deadline] 전에 만들어졌는데 콜백도 만료 기록도 없는 요청. */
    fun findExpiryCandidateIds(deadline: Instant): List<String>

    /**
     * `expired_at` 이 비어 있고 **아직 콜백이 없을 때만** 적는다. 후보를 읽은 뒤 콜백이 먼저 커밋되면 UPDATE 가 그 행을
     * 다시 보고 0 을 돌려준다. 바뀐 행 수(0 또는 1)라 server 가 여러 대여도 한쪽만 1 을 받는다.
     */
    fun markExpired(id: String, now: Instant): Int
}
