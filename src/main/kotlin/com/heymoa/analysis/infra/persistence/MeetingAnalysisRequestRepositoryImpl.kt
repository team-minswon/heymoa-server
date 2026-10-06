package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.MeetingAnalysisRequestRepository
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingAnalysisRequest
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
    override fun findIdsByNoteId(noteId: String): List<String> = jpa.findIdsByNoteId(noteId)
    override fun findByIdForUpdate(id: String): MeetingAnalysisRequest? = jpa.findByIdForUpdate(id)
    override fun matchesCallback(id: String, body: String): Boolean = jpa.matchesCallback(id, body)
    override fun save(request: MeetingAnalysisRequest): MeetingAnalysisRequest = jpa.save(request)
    override fun findExpiryCandidateIds(deadline: Instant): List<String> = jpa.findExpiryCandidateIds(deadline)
    override fun markExpired(id: String, now: Instant): Int = jpa.markExpired(id, now)
}
