package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.MeetingAnalysisRequestRepository
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class MeetingAnalysisRequestRepositoryImpl(private val jpa: MeetingAnalysisRequestJpaRepository) :
    MeetingAnalysisRequestRepository {
    override fun findById(id: String): MeetingAnalysisRequest? = jpa.findByIdOrNull(id)
    override fun findByRunId(runId: String): MeetingAnalysisRequest? = jpa.findByRunId(runId)
    override fun findLatestByNoteId(noteId: String): MeetingAnalysisRequest? =
        jpa.findFirstByNoteIdOrderByCreatedAtDescIdDesc(noteId)
    override fun findByIdForUpdate(id: String): MeetingAnalysisRequest? = jpa.findByIdForUpdate(id)
    override fun matchesCallback(id: String, body: String): Boolean = jpa.matchesCallback(id, body)
    override fun save(request: MeetingAnalysisRequest): MeetingAnalysisRequest = jpa.save(request)
}
