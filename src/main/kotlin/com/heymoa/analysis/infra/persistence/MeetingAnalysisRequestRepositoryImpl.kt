package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.MeetingAnalysisRequestRepository
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.domain.MeetingAnalysisStage
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class MeetingAnalysisRequestRepositoryImpl(private val jpa: MeetingAnalysisRequestJpaRepository) :
    MeetingAnalysisRequestRepository {
    override fun findById(id: String): MeetingAnalysisRequest? = jpa.findByIdOrNull(id)
    override fun findLatestByNoteId(noteId: String): MeetingAnalysisRequest? =
        jpa.findFirstByNoteIdOrderByCreatedAtDescIdDesc(noteId)
    override fun findLatestByNoteIdRequesting(noteId: String, region: MeetingAnalysisRegion): MeetingAnalysisRequest? =
        jpa.findLatestByNoteIdRequesting(noteId, region.name)
    override fun findLatestPrimaryByNoteId(noteId: String): MeetingAnalysisRequest? =
        jpa.findLatestPrimaryByNoteId(noteId, RELATIONS_ONLY)
    override fun countRelationsRetries(noteId: String): Int =
        jpa.countByNoteIdAndRequestedRegionNames(noteId, RELATIONS_ONLY)
    override fun findIdsByNoteId(noteId: String): List<String> = jpa.findIdsByNoteId(noteId)
    override fun findByIdForUpdate(id: String): MeetingAnalysisRequest? = jpa.findByIdForUpdate(id)
    override fun save(request: MeetingAnalysisRequest): MeetingAnalysisRequest = jpa.save(request)
    override fun findExpiryCandidateIds(deadline: Instant): List<String> = jpa.findExpiryCandidateIds(deadline)
    override fun markExpired(id: String, now: Instant): Int = jpa.markExpired(id, now)

    private companion object {
        /** RELATIONS 만 다시 요청한 행의 영역 칼럼 값입니다. 칼럼은 쉼표로 이은 enum 이름입니다. */
        val RELATIONS_ONLY = MeetingAnalysisStage.RELATIONS_RETRY.regions.joinToString(",") { it.name }
    }
}
