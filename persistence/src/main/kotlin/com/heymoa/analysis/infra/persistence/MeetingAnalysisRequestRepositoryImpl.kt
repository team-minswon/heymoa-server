package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.MeetingAnalysisRequestRepository
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.domain.MeetingAnalysisStage
import com.heymoa.shared.domain.MeetingAnalysisRegion
import jakarta.persistence.EntityManager
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class MeetingAnalysisRequestRepositoryImpl(
    private val jpa: MeetingAnalysisRequestJpaRepository,
    private val entityManager: EntityManager,
) : MeetingAnalysisRequestRepository {
    override fun lockSourceForUpdate(requestId: String): Boolean {
        val project = entityManager.createNativeQuery(
            "SELECT p.id FROM meeting_analysis_requests r JOIN notes n ON n.id = r.note_id " +
                "JOIN projects p ON p.id = n.project_id WHERE r.id = :id FOR UPDATE OF p",
        ).setParameter("id", requestId).resultList
        if (project.isEmpty()) return false
        return entityManager.createNativeQuery(
            "SELECT n.id FROM meeting_analysis_requests r JOIN notes n ON n.id = r.note_id " +
                "WHERE r.id = :id FOR UPDATE OF n",
        ).setParameter("id", requestId).resultList.isNotEmpty()
    }

    override fun findById(id: String): MeetingAnalysisRequest? = jpa.findByIdOrNull(id)?.toDomain()
    override fun findReconnections(projectId: String): List<MeetingAnalysisRequest> =
        jpa.findReconnections(projectId).map { it.toDomain() }
    override fun findLatestByNoteId(noteId: String): MeetingAnalysisRequest? =
        jpa.findFirstByNoteIdOrderByCreatedAtDescIdDesc(noteId)?.toDomain()
    override fun findLatestByNoteIdRequesting(noteId: String, region: MeetingAnalysisRegion): MeetingAnalysisRequest? =
        jpa.findLatestByNoteIdRequesting(noteId, region.name)?.toDomain()
    override fun findLatestPrimaryByNoteId(noteId: String): MeetingAnalysisRequest? =
        jpa.findLatestPrimaryByNoteId(noteId)?.toDomain()
    override fun countRelationsRetries(noteId: String): Int =
        jpa.countByNoteIdAndRequestedRegionNames(noteId, RELATIONS_ONLY)
    override fun findIdsByNoteId(noteId: String): List<String> = jpa.findIdsByNoteId(noteId)
    override fun findByIdForUpdate(id: String): MeetingAnalysisRequest? = jpa.findByIdForUpdate(id)?.toDomain()

    override fun save(request: MeetingAnalysisRequest): MeetingAnalysisRequest {
        val entity = jpa.findByIdOrNull(request.id)?.also { it.reflect(request) }
            ?: MeetingAnalysisRequestEntity.from(request)
        return jpa.save(entity).toDomain()
    }
    override fun findExpiryCandidateIds(deadline: Instant): List<String> = jpa.findExpiryCandidateIds(deadline)
    override fun markExpired(id: String, now: Instant): Int = jpa.markExpired(id, now)

    private companion object {
        val RELATIONS_ONLY = MeetingAnalysisStage.RELATIONS_RETRY.regions.joinToString(",") { it.name }
    }
}
